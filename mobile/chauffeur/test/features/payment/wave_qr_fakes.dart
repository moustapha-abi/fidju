import 'dart:async';

import 'package:chauffeur/features/offer/offer_models.dart';
import 'package:chauffeur/features/payment/cash_gateway.dart';
import 'package:chauffeur/features/payment/cash_models.dart';
import 'package:chauffeur/features/payment/wave_qr_availability.dart';
import 'package:chauffeur/features/payment/wave_qr_gateway.dart';
import 'package:chauffeur/features/payment/wave_qr_screen.dart';
import 'package:chauffeur/features/ride/ride_gateway.dart';
import 'package:chauffeur/features/ride/ride_models.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';

import '../ride/ride_fakes.dart';
import 'cash_fakes.dart';

/// Paiement réussi fictif rendu par `declareWaveQrPayment` : Wave, 500 FCFA.
CashPayment demoWavePayment({int amount = 500}) =>
    CashPayment(id: 'pay-wqr-1', rideId: demoRideId, method: OfferPaymentMethod.wave, amountXof: amount);

/// Faux accès au cœur de la déclaration : le test décide de chaque réponse.
class FakeWaveQrGateway implements WaveQrGateway {
  /// Réponse de [declare] ; par défaut, le cœur enregistre le montant demandé.
  WaveQrResult Function(String rideId, int amountXof)? answer;

  /// Exception levée par [declare] (erreur interne).
  Object? declareError;

  /// Si posé, [declare] attend ce signal : l'état « envoi en cours » est visible.
  Completer<void>? gate;

  final List<(String, int, DateTime)> declared = <(String, int, DateTime)>[];
  final StreamController<(String, WaveQrResult)> queued =
      StreamController<(String, WaveQrResult)>.broadcast();

  /// Déclaration de la course restée dans la file du téléphone.
  String? pending;

  /// Exception levée par [pendingKey] (file illisible).
  Object? pendingError;

  /// Réponses successives de [pendingKey], consommées avant [pending].
  final List<String?> pendingReads = <String?>[];

  /// Résultat tardif de la demande de clé [key] (retour du réseau).
  void emit(String key, WaveQrResult result) {
    // Un résultat définitif sort l'action de la file du téléphone.
    if (pending == key) pending = null;
    queued.add((key, result));
  }

  @override
  Future<WaveQrResult> declare(String rideId, {required int amountXof, required DateTime occurredAt}) async {
    declared.add((rideId, amountXof, occurredAt));
    if (gate != null) await gate!.future;
    if (declareError != null) throw declareError!;
    final WaveQrResult result = answer != null
        ? answer!(rideId, amountXof)
        : WaveQrDone(demoWavePayment(amount: amountXof));
    if (result is WaveQrQueued && result.idempotencyKey != null) pending = result.idempotencyKey;
    return result;
  }

  @override
  Future<String?> pendingKey(String rideId) async {
    if (pendingError != null) throw pendingError!;
    if (pendingReads.isNotEmpty) return pendingReads.removeAt(0);
    return pending;
  }

  @override
  Stream<WaveQrResult> queuedOutcomes(String idempotencyKey, {required String rideId}) => queued.stream
      .where(((String, WaveQrResult) e) => e.$1 == idempotencyKey)
      .map(((String, WaveQrResult) e) => e.$2);
}

/// Conteneur de test : faux accès au cœur (déclaration, encaissement et lecture de la
/// course), faux état du réseau, horloge fixe. [waveQrOffered] : réglage du cœur « paiement
/// Wave par QR fixe » actif (ADR 0089), comme l'exigent les tests de ce parcours ; `false`
/// pour le réglage inactif ; `null` quand [extraOverrides] fournit lui-même le réglage.
ProviderContainer waveQrContainer(
  FakeWaveQrGateway waveQr,
  FakeRideGateway rides, {
  FakeNetworkStatus? network,
  FakeCashGateway? cash,
  bool? waveQrOffered = true,
  List<Override> extraOverrides = const <Override>[],
}) {
  final ProviderContainer container = ProviderContainer(
    overrides: <Override>[
      if (waveQrOffered != null) waveQrOfferedProvider.overrideWithValue(waveQrOffered),
      waveQrGatewayProvider.overrideWithValue(waveQr),
      cashGatewayProvider.overrideWithValue(cash ?? FakeCashGateway()),
      rideGatewayProvider.overrideWithValue(rides),
      networkStatusProvider.overrideWithValue(network ?? FakeNetworkStatus()),
      rideClockProvider.overrideWithValue(() => demoNow),
      ...extraOverrides,
    ],
  );
  addTearDown(container.dispose);
  return container;
}

/// Écran « Paiement par Wave » seul, au gabarit de l'app chauffeur (360 × 800 dp).
Future<ProviderContainer> pumpWaveQr(
  WidgetTester tester,
  FakeWaveQrGateway waveQr, {
  FakeRideGateway? rides,
  FakeNetworkStatus? network,
  FakeCashGateway? cash,
  DriverRide? ride,
  VoidCallback? onAvailable,
  VoidCallback? onCash,
  double textScale = 1.0,
  Key? boundaryKey,
  bool? waveQrOffered = true,
  List<Override> extra = const <Override>[],
}) async {
  usePhonePortrait(tester);
  final DriverRide shown = ride ?? completedRide();
  final ProviderContainer container = waveQrContainer(
    waveQr,
    rides ?? FakeRideGateway(ride: shown),
    network: network,
    cash: cash,
    waveQrOffered: waveQrOffered,
    extraOverrides: extra,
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
    home: WaveQrScreen(ride: shown, onAvailable: onAvailable ?? () {}, onCash: onCash ?? () {}),
  );
  if (boundaryKey != null) app = RepaintBoundary(key: boundaryKey, child: app);
  await tester.pumpWidget(
    UncontrolledProviderScope(key: ObjectKey(container), container: container, child: app),
  );
  await tester.pump();
  await tester.pumpAndSettle();
  return container;
}
