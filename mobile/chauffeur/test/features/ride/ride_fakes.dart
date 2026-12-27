import 'dart:async';

import 'package:chauffeur/features/offer/offer_models.dart';
import 'package:chauffeur/features/payment/wave_qr_availability.dart';
import 'package:chauffeur/features/ride/ride_controller.dart';
import 'package:chauffeur/features/ride/ride_gateway.dart';
import 'package:chauffeur/features/ride/ride_models.dart';
import 'package:chauffeur/features/ride/ride_screen.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';

/// Identifiant de la course fictive.
const String demoRideId = '7c9e6679-7425-40de-944b-e07fc1f90ae7';

/// Instant fixe de l'action sur le téléphone : 10:25 à Dakar (UTC+0 en hiver).
final DateTime demoNow = DateTime.utc(2026, 12, 5, 10, 25);

/// Course fictive : passagère « Awa », départ « Boucotte, près de la pharmacie »,
/// arrivée estimée dans 4 minutes (240 s), arrivée « Marché Saint-Maur », montant dû
/// 500 FCFA en Wave (valeurs servies par le cœur, jamais calculées par l'app).
DriverRide demoRide({
  String id = demoRideId,
  RideStatus status = RideStatus.accepted,
  String? name = 'Awa',
  String? label = 'Boucotte, près de la pharmacie',
  int? etaSeconds = 240,
  String? dropoffLabel = 'Marché Saint-Maur',
  int? amountDueXof = 500,
  OfferPaymentMethod? paymentMethod = OfferPaymentMethod.wave,
  int revision = 3,
  RideOrigin? origin = RideOrigin.app,
  RideCancelAuthor? cancelledBy,
  DateTime? completedAt,
  RidePoint? point,
}) => DriverRide(
  id: id,
  status: status,
  passengerName: name,
  pickupLabel: label,
  pickupPoint: point,
  pickupEtaSeconds: etaSeconds,
  dropoffLabel: dropoffLabel,
  amountDueXof: amountDueXof,
  paymentMethod: paymentMethod,
  revision: revision,
  origin: origin,
  cancelledBy: cancelledBy,
  completedAt: completedAt,
);

/// Course `ANNULEE` telle que le cœur la sert au chauffeur (`Ride` du contrat) : [role] est
/// `cancellation.cancelledBy.role` (`null` : pas de `cancellation`), [reason] le motif saisi à
/// l'annulation, que l'app ne doit jamais lire. Lue par `DriverRide.tryParse`, comme en production.
DriverRide cancelledRide({
  String id = demoRideId,
  String? role = 'PASSENGER',
  String? reason = 'MOTIF-SECRET-A-NE-JAMAIS-LIRE',
  int revision = 9,
}) => DriverRide.tryParse(<String, Object?>{
  'id': id,
  'status': 'ANNULEE',
  'revision': revision,
  'origin': 'APP',
  'passenger': <String, Object?>{'displayName': 'Awa'},
  'pickup': <String, Object?>{'label': 'Boucotte, près de la pharmacie'},
  if (role != null)
    'cancellation': <String, Object?>{
      'cancelledBy': <String, Object?>{'role': role},
      'reason': ?reason,
      'fromStatus': 'ACCEPTEE',
      'cancelledAt': '2026-12-05T10:30:00Z',
    },
})!;

/// Échéance fixe du délai d'attente Wave des tests : 10:35, soit 10 minutes après
/// [demoNow]. Valeur de test seulement, fixée par le cœur dans l'app réelle.
final DateTime demoDeadline = DateTime.utc(2026, 12, 5, 10, 35);

/// Course `TERMINEE` dont le mode prévu est Wave, 500 FCFA dus (révision 5) : le
/// paiement attendu est [paymentStatus] (`null` : aucun paiement lancé), l'échéance
/// [deadline] (`null` : sans échéance).
DriverRide waveCompleted({
  RidePaymentStatus? paymentStatus,
  DateTime? deadline,
  int? amountDueXof = 500,
  int revision = 5,
  RideOrigin? origin = RideOrigin.app,
}) => DriverRide(
  id: demoRideId,
  status: RideStatus.completed,
  passengerName: 'Awa',
  pickupLabel: 'Boucotte, près de la pharmacie',
  dropoffLabel: 'Marché Saint-Maur',
  amountDueXof: amountDueXof,
  paymentMethod: OfferPaymentMethod.wave,
  paymentStatus: paymentStatus,
  mobilePaymentDeadlineAt: deadline,
  revision: revision,
  origin: origin,
);

/// Course `PAYEE` après un paiement Wave réussi (révision 6).
DriverRide wavePaid({int revision = 6, RideOrigin? origin = RideOrigin.app}) => DriverRide(
  id: demoRideId,
  status: RideStatus.paid,
  amountDueXof: 500,
  paymentMethod: OfferPaymentMethod.wave,
  paymentStatus: RidePaymentStatus.succeeded,
  revision: revision,
  origin: origin,
);

/// Faux accès au cœur : le test décide de chaque réponse.
class FakeRideGateway implements RideGateway {
  FakeRideGateway({DriverRide? ride}) : ride = ride ?? demoRide();

  /// Rendue par [loadRide] ; ignorée si [loadError] est posé.
  DriverRide ride;

  /// Exception levée par [loadRide] (coupure, refus du cœur).
  Object? loadError;

  /// Si posé, [loadRide] attend ce signal : la lecture est « en cours ».
  Completer<void>? loadGate;

  /// Si posé, [perform] attend ce signal : l'état « envoi en cours » est visible.
  Completer<void>? gate;

  /// Réponse de [perform] ; par défaut, le cœur accepte et rend la course au
  /// statut suivant.
  RideActionResult Function(RideAction action)? answer;

  /// Exception levée par [perform] (erreur interne).
  Object? performError;

  final List<String> loaded = <String>[];
  final List<(String, RideAction, DateTime)> performed = <(String, RideAction, DateTime)>[];
  final StreamController<(String, RideActionResult)> queued =
      StreamController<(String, RideActionResult)>.broadcast();

  /// Résultat tardif de l'action de clé [key] (retour du réseau).
  void emit(String key, RideActionResult result) {
    // Un résultat définitif sort l'action de la file du téléphone.
    if (pending?.idempotencyKey == key) pending = null;
    queued.add((key, result));
  }

  @override
  Future<DriverRide> loadRide(String rideId) async {
    loaded.add(rideId);
    if (loadGate != null) await loadGate!.future;
    if (loadError != null) throw loadError!;
    return ride;
  }

  @override
  Future<RideActionResult> perform(
    String rideId,
    RideAction action, {
    required DateTime occurredAt,
  }) async {
    performed.add((rideId, action, occurredAt));
    if (gate != null) await gate!.future;
    if (performError != null) throw performError!;
    if (answer != null) {
      final RideActionResult result = answer!(action);
      // Une action mise en file reste dans la file du téléphone jusqu'à son résultat.
      if (result is RideActionQueued && result.idempotencyKey != null) {
        pending = PendingRideAction(action: action, idempotencyKey: result.idempotencyKey!);
      }
      return result;
    }
    return RideActionDone(
      demoRide(
        status: switch (action) {
          RideAction.arrive => RideStatus.onSite,
          RideAction.start => RideStatus.inProgress,
          RideAction.complete => RideStatus.completed,
        },
        // La course « En course » des tests de fin de course est à la révision 4.
        revision: action == RideAction.complete ? 5 : 4,
        // Course terminée sans attente Wave (L1-PAY-02 : écrans testés à part, avec
        // `waveCompleted`), pour que l'écran « Course terminée » reste immobile.
        paymentMethod: action == RideAction.complete
            ? OfferPaymentMethod.cash
            : OfferPaymentMethod.wave,
      ),
    );
  }

  /// Action de cette course restée dans la file du téléphone (écran recréé).
  PendingRideAction? pending;

  /// Exception levée par [pendingAction] (file illisible).
  Object? pendingError;

  /// Réponses successives de [pendingAction], consommées avant [pending] : l'état de
  /// la file change entre deux lectures.
  final List<PendingRideAction?> pendingReads = <PendingRideAction?>[];

  @override
  Future<PendingRideAction?> pendingAction(String rideId) async {
    if (pendingError != null) throw pendingError!;
    if (pendingReads.isNotEmpty) return pendingReads.removeAt(0);
    return pending;
  }

  @override
  Stream<RideActionResult> queuedOutcomes(String idempotencyKey) => queued.stream
      .where(((String, RideActionResult) e) => e.$1 == idempotencyKey)
      .map(((String, RideActionResult) e) => e.$2);
}

/// Conteneur de test : faux accès au cœur, horloge fixe.
///
/// [waveQrOffered] dit si le réglage du cœur « paiement Wave par QR fixe » est actif (ADR 0089,
/// `Shift.waveQrPaymentEnabled`) : les tests de ce socle qui parcourent le paiement par le QR
/// le gardent actif, les tests du réglage inactif passent `false`.
ProviderContainer rideContainer(
  FakeRideGateway gateway, {
  DateTime Function()? clock,
  Duration? waveInterval,
  bool waveQrOffered = true,
  List<Override> overrides = const <Override>[],
}) {
  final ProviderContainer container = ProviderContainer(
    overrides: <Override>[
      waveQrOfferedProvider.overrideWithValue(waveQrOffered),
      rideGatewayProvider.overrideWithValue(gateway),
      rideClockProvider.overrideWithValue(clock ?? () => demoNow),
      if (waveInterval != null) waveRefreshIntervalProvider.overrideWithValue(waveInterval),
      ...overrides,
    ],
  );
  addTearDown(container.dispose);
  return container;
}

/// Téléphone en portrait au gabarit de référence de la charte (360 × 800 dp).
void usePhonePortrait(WidgetTester tester) {
  tester.view.devicePixelRatio = 1.0;
  tester.view.physicalSize = const Size(360, 800);
  addTearDown(tester.view.reset);
}

/// Barres système réalistes d'un téléphone : état en haut (30 dp), navigation en bas
/// (48 dp). À poser avant [pumpRide], qui remet la vue à zéro après le test.
void useSystemBars(WidgetTester tester) {
  const FakeViewPadding bars = FakeViewPadding(top: 30, bottom: 48);
  tester.view.padding = bars;
  tester.view.viewPadding = bars;
}

/// Écran de course seul, sans bandeau de débogage, avec le thème « grandes
/// tailles » de l'app chauffeur. Rend un état stable : la lecture est terminée.
Future<ProviderContainer> pumpRide(
  WidgetTester tester,
  FakeRideGateway gateway, {
  double textScale = 1.0,
  Key? boundaryKey,
  bool settle = true,
  DateTime Function()? clock,
  Duration? waveInterval,
  VoidCallback? onAvailable,
  bool waveQrOffered = true,
  List<Override> overrides = const <Override>[],
}) async {
  usePhonePortrait(tester);
  final ProviderContainer container = rideContainer(
    gateway,
    clock: clock,
    waveInterval: waveInterval,
    waveQrOffered: waveQrOffered,
    overrides: overrides,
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
    home: RideScreen(rideId: demoRideId, onAvailable: onAvailable),
  );
  if (boundaryKey != null) app = RepaintBoundary(key: boundaryKey, child: app);
  await tester.pumpWidget(UncontrolledProviderScope(container: container, child: app));
  // La lecture est lancée après la première construction.
  await tester.pump();
  if (settle) {
    await tester.pumpAndSettle();
  } else {
    await tester.pump(const Duration(milliseconds: 100));
  }
  return container;
}

AppLocalizations frTexts() => lookupAppLocalizations(const Locale('fr'));
