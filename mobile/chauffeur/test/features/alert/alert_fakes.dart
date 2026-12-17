import 'dart:async';

import 'package:chauffeur/features/alert/alert_gateway.dart';
import 'package:chauffeur/features/alert/alert_screen.dart';
import 'package:chauffeur/features/ride/ride_gateway.dart';
import 'package:chauffeur/features/ride/ride_models.dart';
import 'package:chauffeur/features/ride/ride_screen.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';

import '../payment/cash_fakes.dart' show FakeNetworkStatus;
import '../ride/ride_fakes.dart';

export '../payment/cash_fakes.dart' show FakeNetworkStatus;
export '../ride/ride_fakes.dart' show demoNow, demoRide, demoRideId, frTexts, usePhonePortrait, FakeRideGateway;

/// Faux accès au cœur par la file : le test décide de chaque réponse et on retient ce qui est
/// demandé. Comme la vraie file, une alerte déjà gardée pour la course est retrouvée au lieu
/// d'être recréée.
class FakeAlertGateway implements AlertGateway {
  /// Réponse de [send] ; par défaut, le cœur répond `201`.
  AlertResult Function()? answer;

  /// Exception levée par [send] (erreur interne).
  Object? error;

  /// Si posé, [send] attend ce signal : l'état « envoi en cours » est visible.
  Completer<void>? gate;

  /// Demandes d'alerte reçues (course), y compris celles qui retrouvent une alerte gardée.
  final List<String> sent = <String>[];

  /// Alertes réellement créées dans la file (course, clé).
  /// Relances immédiates demandées (réouverture de l'écran d'une alerte gardée).
  int retries = 0;

  @override
  Future<void> retryNow() async => retries++;

  final List<(String rideId, String key)> created = <(String, String)>[];

  /// Alertes gardées dans la file.
  final List<PendingAlert> inQueue = <PendingAlert>[];

  final StreamController<List<PendingAlert>> _pending = StreamController<List<PendingAlert>>.broadcast();
  final StreamController<AlertOutcome> _outcomes = StreamController<AlertOutcome>.broadcast();
  int _counter = 0;

  @override
  Future<AlertResult> send(String rideId) async {
    sent.add(rideId);
    if (gate != null) await gate!.future;
    if (error != null) throw error!;
    for (final PendingAlert alert in inQueue) {
      if (alert.rideId == rideId) return AlertQueued(alert.idempotencyKey);
    }
    final AlertResult result = answer?.call() ?? const AlertSent();
    if (result is AlertQueued) {
      final String key = result.idempotencyKey ?? 'cle-${++_counter}';
      created.add((rideId, key));
      keep(rideId, key);
      return AlertQueued(key);
    }
    created.add((rideId, 'cle-direct-${++_counter}'));
    return result;
  }

  /// Une alerte est gardée dans la file (mise en file par l'app, ou restée là avant un redémarrage).
  void keep(String rideId, String key, {DateTime? at}) {
    inQueue.add(PendingAlert(idempotencyKey: key, rideId: rideId, createdAt: at ?? demoNow));
    _pending.add(List<PendingAlert>.of(inQueue));
  }

  /// La file a répondu pour l'alerte [key] : elle quitte la file et son résultat est publié.
  void finish(String key, AlertResult result) {
    inQueue.removeWhere((PendingAlert a) => a.idempotencyKey == key);
    _outcomes.add(AlertOutcome(key, result));
    _pending.add(List<PendingAlert>.of(inQueue));
  }

  /// Publie un résultat de la file sans toucher à la liste (résultat tardif, après la sortie de la file).
  void publish(AlertOutcome outcome) => _outcomes.add(outcome);

  /// Fin de session : la file du compte n'est plus lue (isolée ou purgée), la liste est vidée sans résultat.
  void clearForSessionEnd() => inQueue.clear();

  /// L'alerte [key] quitte la file sans résultat (purge, mise à l'écart).
  void vanish(String key) {
    inQueue.removeWhere((PendingAlert a) => a.idempotencyKey == key);
    _pending.add(List<PendingAlert>.of(inQueue));
  }

  @override
  Stream<List<PendingAlert>> watchPending() => Stream<List<PendingAlert>>.multi((
    MultiStreamController<List<PendingAlert>> controller,
  ) {
    controller.add(List<PendingAlert>.of(inQueue));
    final StreamSubscription<List<PendingAlert>> subscription = _pending.stream.listen(controller.add);
    controller.onCancel = subscription.cancel;
  });

  @override
  Stream<AlertOutcome> get outcomes => _outcomes.stream;
}

/// Conteneur de test : faux accès au cœur de l'alerte et de la course, faux état du réseau.
ProviderContainer alertContainer(
  FakeAlertGateway gateway, {
  FakeNetworkStatus? network,
  FakeRideGateway? rides,
}) {
  final ProviderContainer container = ProviderContainer(
    overrides: <Override>[
      alertGatewayProvider.overrideWithValue(gateway),
      networkStatusProvider.overrideWithValue(network ?? FakeNetworkStatus()),
      rideGatewayProvider.overrideWithValue(rides ?? FakeRideGateway()),
      rideClockProvider.overrideWithValue(() => demoNow),
    ],
  );
  addTearDown(container.dispose);
  return container;
}

/// Course « En course » avec le bouton « Alerte », puis, si [open] est vrai, l'écran
/// d'alerte ouvert par ce bouton. Téléphone en portrait de 360 × 800 dp.
Future<ProviderContainer> pumpAlert(
  WidgetTester tester,
  FakeAlertGateway gateway, {
  FakeNetworkStatus? network,
  FakeRideGateway? rides,
  bool open = true,
  double textScale = 1.0,
  Key? boundaryKey,
  bool hailed = false,
  DriverRide? initialRide,
}) async {
  usePhonePortrait(tester);
  final ProviderContainer container = alertContainer(
    gateway,
    network: network,
    rides: rides ?? FakeRideGateway(ride: demoRide(status: RideStatus.inProgress, revision: 4)),
  );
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
    home: RideScreen(rideId: demoRideId, hailed: hailed, initialRide: initialRide),
  );
  if (boundaryKey != null) app = RepaintBoundary(key: boundaryKey, child: app);
  await tester.pumpWidget(UncontrolledProviderScope(container: container, child: app));
  await tester.pump();
  await tester.pumpAndSettle();
  if (open) {
    await tester.tap(find.widgetWithText(TextButton, frTexts().alertButton));
    await tester.pumpAndSettle();
  }
  return container;
}

/// Confirmation de l'alerte ouverte depuis la course hélée (`hailed: true`), par un
/// lanceur de test posé sous l'écran ; téléphone en portrait de 360 × 800 dp.
Future<ProviderContainer> pumpHailedAlert(
  WidgetTester tester,
  FakeAlertGateway gateway, {
  Key? boundaryKey,
}) async {
  usePhonePortrait(tester);
  final ProviderContainer container = alertContainer(gateway);
  Widget app = MaterialApp(
    debugShowCheckedModeBanner: false,
    theme: FidjuTheme.light(tablet: true),
    locale: const Locale('fr'),
    supportedLocales: AppLocalizations.supportedLocales,
    localizationsDelegates: AppLocalizations.localizationsDelegates,
    home: Builder(
      builder: (BuildContext context) => Scaffold(
        body: TextButton(
          onPressed: () => unawaited(openAlertScreen(context, demoRideId, hailed: true)),
          child: const Text('lanceur-de-test'),
        ),
      ),
    ),
  );
  if (boundaryKey != null) app = RepaintBoundary(key: boundaryKey, child: app);
  await tester.pumpWidget(UncontrolledProviderScope(container: container, child: app));
  await tester.tap(find.text('lanceur-de-test'));
  await tester.pumpAndSettle();
  return container;
}

/// Écran d'alerte sorti de la pile : la course est de retour.
void expectOnRide(AppLocalizations fr) {
  expect(find.byType(AlertScreen), findsNothing);
  expect(find.text(fr.rideComplete), findsOneWidget);
}
