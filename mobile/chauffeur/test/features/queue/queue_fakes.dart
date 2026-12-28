import 'dart:async';

import 'package:chauffeur/features/queue/queue_gateway.dart';
import 'package:chauffeur/features/queue/queue_screen.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';

import '../payment/cash_fakes.dart' show FakeNetworkStatus;
import '../ride/ride_fakes.dart' show usePhonePortrait;

export '../payment/cash_fakes.dart' show FakeNetworkStatus;
export '../ride/ride_fakes.dart' show frTexts, usePhonePortrait;

/// Heure de mise en file de la première action de test (UTC ; Dakar est à UTC+0).
final DateTime queuedAt1 = DateTime.utc(2026, 12, 6, 10, 9);
final DateTime queuedAt2 = DateTime.utc(2026, 12, 6, 10, 12);

/// Action « Course terminée » gardée dans la file.
OutboxPendingAction completeAction({String key = 'k-complete', DateTime? at}) => OutboxPendingAction(
  idempotencyKey: key,
  method: 'POST',
  path: '/api/v1/rides/ride-1/complete',
  createdAt: at ?? queuedAt1,
  attempts: 1,
  lastErrorCode: 'NETWORK',
);

/// Action « Encaissement en espèces » de [amountXof] FCFA gardée dans la file.
OutboxPendingAction cashAction({String key = 'k-cash', int amountXof = 500, DateTime? at}) =>
    OutboxPendingAction(
      idempotencyKey: key,
      method: 'POST',
      path: '/api/v1/payments/cash',
      createdAt: at ?? queuedAt2,
      body: <String, Object?>{'rideId': 'ride-1', 'amountXof': amountXof},
      attempts: 1,
      lastErrorCode: 'NETWORK',
    );

/// Action « Alerte de sécurité » (L1-SAF-01) gardée dans la file : la course est dans le corps.
OutboxPendingAction alertAction({String key = 'k-alert', DateTime? at}) => OutboxPendingAction(
  idempotencyKey: key,
  method: 'POST',
  path: '/api/v1/safety/alerts',
  createdAt: at ?? queuedAt1,
  body: <String, Object?>{'rideId': 'ride-1'},
  attempts: 1,
  lastErrorCode: 'NETWORK',
);

OutboxOutcome sentOutcome(String key) => OutboxOutcome(
  key,
  const Sent(ApiResponse(status: 201, headers: <String, String>{}, json: <String, Object?>{})),
);

OutboxOutcome refusedOutcome(String key) =>
    OutboxOutcome(key, const Rejected(ApiProblem(status: 422, code: 'VALIDATION_FAILED')));

/// Fausse file locale : le test décide de ce qui part au renvoi.
class FakeQueueGateway implements QueueGateway {
  FakeQueueGateway([List<OutboxPendingAction> initial = const <OutboxPendingAction>[]]) {
    items.addAll(initial);
  }

  /// Actions gardées.
  final List<OutboxPendingAction> items = <OutboxPendingAction>[];

  final StreamController<List<OutboxPendingAction>> _pending =
      StreamController<List<OutboxPendingAction>>.broadcast();
  final StreamController<OutboxOutcome> _outcomes = StreamController<OutboxOutcome>.broadcast();

  /// Nombre de renvois demandés.
  int retries = 0;

  /// Ce que fait un renvoi ; par défaut rien ne part (pas de réseau).
  Future<List<OutboxOutcome>> Function()? onRetry;

  /// Exception levée par le renvoi.
  Object? retryError;

  /// Si posé, la première liste n'est rendue qu'une fois ce verrou levé (la file réelle
  /// attend le compte courant avant de rendre sa liste).
  Completer<void>? firstListGate;

  @override
  Stream<List<OutboxPendingAction>> watchPending() async* {
    if (firstListGate != null) await firstListGate!.future;
    yield List<OutboxPendingAction>.of(items);
    yield* _pending.stream;
  }

  @override
  Stream<OutboxOutcome> get outcomes => _outcomes.stream;

  @override
  Future<List<OutboxOutcome>> retry() async {
    retries++;
    if (retryError != null) throw retryError!;
    return onRetry == null ? <OutboxOutcome>[] : onRetry!();
  }

  /// Publie la liste actuelle (la file a changé).
  void publish() => _pending.add(List<OutboxPendingAction>.of(items));

  /// Publie un résultat définitif.
  void emit(OutboxOutcome outcome) => _outcomes.add(outcome);

  /// L'action [key] part : acceptée ([refused] faux) ou refusée. Elle sort de la file,
  /// puis son résultat est publié (même ordre que la file réelle).
  OutboxOutcome deliver(String key, {bool refused = false}) {
    items.removeWhere((OutboxPendingAction a) => a.idempotencyKey == key);
    publish();
    final OutboxOutcome outcome = refused ? refusedOutcome(key) : sentOutcome(key);
    emit(outcome);
    return outcome;
  }

  /// Sort toute la file en succès et rend les résultats, comme un renvoi réussi.
  List<OutboxOutcome> deliverAll() => <OutboxOutcome>[
    for (final String key in items.map((OutboxPendingAction a) => a.idempotencyKey).toList())
      deliver(key),
  ];
}

ProviderContainer queueContainer(FakeQueueGateway gateway, {FakeNetworkStatus? network}) {
  final ProviderContainer container = ProviderContainer(
    overrides: <Override>[
      queueGatewayProvider.overrideWithValue(gateway),
      networkStatusProvider.overrideWithValue(network ?? FakeNetworkStatus()),
    ],
  );
  addTearDown(container.dispose);
  return container;
}

/// Mot posé sous l'écran de la file pour vérifier le retour à l'écran d'origine.
const String launcherText = 'lanceur-de-test';

/// Écran d'origine avec un lanceur, puis l'écran « En attente d'envoi » ouvert par
/// [openQueueScreen]. Téléphone en portrait de 360 × 800 dp.
Future<ProviderContainer> pumpQueue(
  WidgetTester tester,
  FakeQueueGateway gateway, {
  FakeNetworkStatus? network,
  bool fromRide = false,
  double textScale = 1.0,
  Key? boundaryKey,
}) async {
  usePhonePortrait(tester);
  final ProviderContainer container = queueContainer(gateway, network: network);
  Widget app = MaterialApp(
    debugShowCheckedModeBanner: false,
    theme: FidjuTheme.light(tablet: true),
    locale: const Locale('fr'),
    supportedLocales: AppLocalizations.supportedLocales,
    localizationsDelegates: AppLocalizations.localizationsDelegates,
    builder: (BuildContext context, Widget? child) => MediaQuery(
      data: MediaQuery.of(context).copyWith(textScaler: TextScaler.linear(textScale)),
      child: child!,
    ),
    home: Builder(
      builder: (BuildContext context) => Scaffold(
        body: TextButton(
          onPressed: () => unawaited(openQueueScreen(context, fromRide: fromRide)),
          child: const Text(launcherText),
        ),
      ),
    ),
  );
  if (boundaryKey != null) app = RepaintBoundary(key: boundaryKey, child: app);
  await tester.pumpWidget(UncontrolledProviderScope(container: container, child: app));
  await tester.tap(find.text(launcherText));
  await tester.pumpAndSettle();
  return container;
}
