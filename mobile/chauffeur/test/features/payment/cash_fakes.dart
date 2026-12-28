import 'dart:async';

import 'package:chauffeur/features/offer/offer_models.dart';
import 'package:chauffeur/features/payment/cash_gateway.dart';
import 'package:chauffeur/features/payment/cash_models.dart';
import 'package:chauffeur/features/payment/cash_payment_screen.dart';
import 'package:chauffeur/features/payment/wave_qr_gateway.dart';
import 'package:chauffeur/features/ride/ride_gateway.dart';
import 'package:chauffeur/features/ride/ride_models.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';

import '../ride/ride_fakes.dart';

/// Course `TERMINEE` fictive : montant dû 500 FCFA servi par le cœur, révision 5.
DriverRide completedRide({
  int? amount = 500,
  int revision = 5,
  RideStatus status = RideStatus.completed,
  RideOrigin? origin = RideOrigin.app,
  DateTime? completedAt,
}) =>
    demoRide(
      status: status,
      origin: origin,
      revision: revision,
      amountDueXof: amount,
      completedAt: completedAt,
      // Mode espèces : l'attente du paiement Wave (L1-PAY-02) est testée à part.
      paymentMethod: OfferPaymentMethod.cash,
    );

/// Paiement réussi fictif rendu par `recordCashPayment`.
CashPayment demoPayment({
  int amount = 500,
  OfferPaymentMethod? method = OfferPaymentMethod.cash,
}) => CashPayment(id: 'pay-1', rideId: demoRideId, method: method, amountXof: amount);

/// Faux accès au cœur : le test décide de chaque réponse.
class FakeCashGateway implements CashGateway {
  /// Réponse de [record] ; par défaut, le cœur enregistre le montant demandé.
  CashResult Function(String rideId, int amountXof)? answer;

  /// Exception levée par [record] (erreur interne).
  Object? recordError;

  /// Si posé, [record] attend ce signal : l'état « envoi en cours » est visible.
  Completer<void>? gate;

  final List<(String, int, DateTime)> recorded = <(String, int, DateTime)>[];
  final StreamController<(String, CashResult)> queued =
      StreamController<(String, CashResult)>.broadcast();

  /// Encaissement de la course resté dans la file du téléphone.
  String? pending;

  /// Exception levée par [pendingKey] (file illisible).
  Object? pendingError;

  /// Réponses successives de [pendingKey], consommées avant [pending] : l'état de la
  /// file change entre deux lectures.
  final List<String?> pendingReads = <String?>[];

  /// Résultat tardif de la demande de clé [key] (retour du réseau).
  void emit(String key, CashResult result) {
    // Un résultat définitif sort l'action de la file du téléphone.
    if (pending == key) pending = null;
    queued.add((key, result));
  }

  @override
  Future<CashResult> record(
    String rideId, {
    required int amountXof,
    required DateTime occurredAt,
  }) async {
    recorded.add((rideId, amountXof, occurredAt));
    if (gate != null) await gate!.future;
    if (recordError != null) throw recordError!;
    final CashResult result = answer != null
        ? answer!(rideId, amountXof)
        : CashDone(demoPayment(amount: amountXof));
    // Une demande mise en file reste dans la file du téléphone jusqu'à son résultat.
    if (result is CashQueued && result.idempotencyKey != null) pending = result.idempotencyKey;
    return result;
  }

  @override
  Future<String?> pendingKey(String rideId) async {
    if (pendingError != null) throw pendingError!;
    if (pendingReads.isNotEmpty) return pendingReads.removeAt(0);
    return pending;
  }

  @override
  Stream<CashResult> queuedOutcomes(String idempotencyKey, {required String rideId}) => queued.stream
      .where(((String, CashResult) e) => e.$1 == idempotencyKey)
      .map(((String, CashResult) e) => e.$2);
}

/// Accès Wave sans déclaration en file : l'encaissement s'ouvre comme avant. Un test qui
/// veut une déclaration Wave en file passe le `FakeWaveQrGateway` de `wave_qr_fakes.dart`.
class IdleWaveQrGateway implements WaveQrGateway {
  @override
  Future<WaveQrResult> declare(String rideId, {required int amountXof, required DateTime occurredAt}) =>
      throw UnimplementedError();

  @override
  Future<String?> pendingKey(String rideId) async => null;

  @override
  Stream<WaveQrResult> queuedOutcomes(String idempotencyKey, {required String rideId}) =>
      const Stream<WaveQrResult>.empty();
}

/// Faux état du réseau : le test fait revenir ou partir le réseau.
class FakeNetworkStatus implements NetworkStatus {
  final StreamController<bool> changes = StreamController<bool>.broadcast();

  /// Réseau présent ; le test le met à faux pour un téléphone sans réseau.
  bool online = true;

  /// Si posé, la lecture de l'état du réseau échoue.
  Object? error;

  @override
  Future<bool> get isOnline async {
    if (error != null) throw error!;
    return online;
  }

  @override
  Stream<bool> get onlineChanges => changes.stream;
}

/// Conteneur de test : faux accès au cœur (encaissement et lecture de la course),
/// faux état du réseau, horloge fixe.
ProviderContainer cashContainer(
  FakeCashGateway cash,
  FakeRideGateway rides, {
  FakeNetworkStatus? network,
  WaveQrGateway? waveQr,
  List<Override> extra = const <Override>[],
}) {
  final ProviderContainer container = ProviderContainer(
    overrides: <Override>[
      cashGatewayProvider.overrideWithValue(cash),
      waveQrGatewayProvider.overrideWithValue(waveQr ?? IdleWaveQrGateway()),
      rideGatewayProvider.overrideWithValue(rides),
      networkStatusProvider.overrideWithValue(network ?? FakeNetworkStatus()),
      rideClockProvider.overrideWithValue(() => demoNow),
      ...extra,
    ],
  );
  addTearDown(container.dispose);
  return container;
}

/// Écran d'encaissement seul, sans bandeau de débogage, avec le thème « grandes
/// tailles » de l'app chauffeur. Rend un état stable : l'ouverture est terminée.
Future<ProviderContainer> pumpCash(
  WidgetTester tester,
  FakeCashGateway cash, {
  FakeRideGateway? rides,
  FakeNetworkStatus? network,
  WaveQrGateway? waveQr,
  DriverRide? ride,
  VoidCallback? onAvailable,
  double textScale = 1.0,
  Key? boundaryKey,
  List<Override> extra = const <Override>[],
}) async {
  usePhonePortrait(tester);
  final DriverRide shown = ride ?? completedRide();
  final ProviderContainer container = cashContainer(
    cash,
    rides ?? FakeRideGateway(ride: shown),
    network: network,
    waveQr: waveQr,
    extra: extra,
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
    home: CashPaymentScreen(ride: shown, onAvailable: onAvailable ?? () {}),
  );
  if (boundaryKey != null) app = RepaintBoundary(key: boundaryKey, child: app);
  // Clé propre au conteneur : un second appel du même test recrée tout l'écran, qui
  // s'ouvre alors sur le nouveau conteneur.
  await tester.pumpWidget(
    UncontrolledProviderScope(key: ObjectKey(container), container: container, child: app),
  );
  // L'ouverture est lancée après la première construction.
  await tester.pump();
  await tester.pumpAndSettle();
  return container;
}
