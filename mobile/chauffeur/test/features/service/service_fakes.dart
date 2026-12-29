import 'dart:async';

import 'package:chauffeur/features/offer/offer_gateway.dart';
import 'package:chauffeur/features/queue/queue_gateway.dart';
import 'package:chauffeur/features/service/close_gateway.dart';
import 'package:chauffeur/features/service/closed_recap_screen.dart';
import 'package:chauffeur/features/service/identity/connected_driver_gateway.dart';
import 'package:chauffeur/features/service/identity/connected_driver_store.dart';
import 'package:chauffeur/features/service/service_screen.dart';
import 'package:chauffeur/features/service/planning/planning_gateway.dart';
import 'package:chauffeur/features/service/planning/planning_models.dart';
import 'package:chauffeur/features/service/service_to_settle_store.dart';
import 'package:chauffeur/features/service/shift_gateway.dart';
import 'package:chauffeur/features/service/shift_models.dart';
import 'package:chauffeur/features/service/shift_summary.dart';
import 'package:chauffeur/features/tracking/tracking_providers.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';

import '../commissioning/commissioning_fakes.dart' show MemorySecureStore;
import '../offer/offer_fakes.dart' show FakeNetwork, FakeOfferGateway;
import '../queue/queue_fakes.dart' show FakeQueueGateway;

/// Données fictives : véhicule « Tricycle 02 », dernier relevé 12 480 km.
const VehicleInfo demoVehicle = VehicleInfo(plateNumber: 'DEMO-ZG-02', fleetNumber: '02');
const int demoLastKm = 12480;

/// Instant fixe de l'action sur le téléphone : 07:04 à Dakar (UTC+0 en hiver).
final DateTime demoNow = DateTime.utc(2026, 12, 5, 7, 4);

/// Service ouvert fictif. [waveQrPaymentEnabled] : réglage du cœur « paiement Wave par QR
/// fixe » lu avec le service (ADR 0089) ; inactif par défaut, comme le cœur.
Shift demoShift({int km = 12486, bool waveQrPaymentEnabled = false, String id = demoShiftId}) => Shift(
  id: id,
  startedAt: demoNow,
  vehicle: demoVehicle,
  startOdometerKm: km,
  waveQrPaymentEnabled: waveQrPaymentEnabled,
);

/// Identifiant du service fictif.
const String demoShiftId = '11111111-2222-4333-8444-555555555555';

/// Faux accès au cœur : le test décide de chaque réponse.
class FakeShiftGateway implements ShiftGateway {
  FakeShiftGateway({
    this.context = const ServiceContext(
      tablet: TabletInfo(vehicle: demoVehicle, lastOdometerKm: demoLastKm),
    ),
  });

  /// Rendu par [loadContext] ; ignoré si [loadError] est posé.
  ServiceContext context;

  /// Exception levée par [loadContext] (coupure, refus du cœur).
  Object? loadError;

  /// Si posé, [openShift] attend ce signal : l'état « envoi en cours » est visible.
  Completer<void>? gate;

  /// Si posé, [loadContext] attend ce signal : la relecture est « en cours ».
  Completer<void>? loadGate;

  /// Appelé pendant chaque lecture de [loadContext], avec son rang (1 pour la
  /// première) : permet de faire évoluer la file ou le cœur « pendant la lecture ».
  Future<void> Function(int call)? onLoad;

  /// Réponse de [openShift] ; par défaut, le service est ouvert.
  OpenShiftResult Function(int km)? answer;

  /// Exception levée par [openShift] (erreur interne).
  Object? openError;

  /// Clé de l'ouverture restée en file avant un redémarrage ; `null` : aucune.
  String? pendingKey;

  /// Exception levée par [pendingOpeningKey] (file illisible).
  Object? pendingError;

  final List<int> openedWith = <int>[];
  final List<DateTime> openedAt = <DateTime>[];
  int loadCount = 0;
  final StreamController<(String, OpenShiftResult)> queued =
      StreamController<(String, OpenShiftResult)>.broadcast();

  /// Vrai : un service ouvert accepté est rendu par les lectures suivantes du service, comme le cœur
  /// (les écrans d'ouverture le posent ; les tests de session ne le veulent pas).
  bool reflectsOpened = false;

  /// Résultat tardif de l'action de clé [key] (retour du réseau).
  void emit(String key, OpenShiftResult result) {
    _reflectOpened(result);
    queued.add((key, result));
  }

  /// Comme le cœur : un service ouvert est rendu par les lectures suivantes du service.
  void _reflectOpened(OpenShiftResult result) {
    if (reflectsOpened && result is ShiftOpened) context = ServiceContext(openShift: result.shift, tablet: context.tablet);
  }

  @override
  Future<ServiceContext> loadContext() async {
    loadCount++;
    // Réponse figée avant [onLoad] : ce qui change pendant la lecture (ouverture
    // acceptée, clé partie de la file) n'est vu qu'à la lecture suivante.
    if (loadGate != null) await loadGate!.future;
    final ServiceContext answered = context;
    if (onLoad != null) await onLoad!(loadCount);
    if (loadError != null) throw loadError!;
    return answered;
  }

  @override
  Future<OpenShiftResult> openShift({required int startOdometerKm, required DateTime occurredAt}) async {
    openedWith.add(startOdometerKm);
    openedAt.add(occurredAt);
    if (gate != null) await gate!.future;
    if (openError != null) throw openError!;
    final OpenShiftResult result =
        answer == null ? ShiftOpened(demoShift(km: startOdometerKm)) : answer!(startOdometerKm);
    // Une ouverture mise en file reste dans la file du téléphone jusqu'à son envoi.
    if (result is ShiftQueued && result.idempotencyKey != null) pendingKey = result.idempotencyKey;
    _reflectOpened(result);
    return result;
  }

  @override
  Future<String?> pendingOpeningKey() async {
    if (pendingError != null) throw pendingError!;
    return pendingKey;
  }

  @override
  Stream<OpenShiftResult> queuedOutcomes(String idempotencyKey) => queued.stream
      .where(((String, OpenShiftResult) e) => e.$1 == idempotencyKey)
      .map(((String, OpenShiftResult) e) => e.$2);
}

/// Créneau fictif du planning (tricycle 02), début et fin en UTC (= heure de Dakar).
PlannedShift demoPlannedShift({
  required DateTime startsAt,
  required DateTime endsAt,
  String id = 'cccccccc-2222-4333-8444-000000000001',
  PlannedShiftStatus status = PlannedShiftStatus.planned,
  VehicleInfo vehicle = demoVehicle,
}) => PlannedShift(id: id, startsAt: startsAt, endsAt: endsAt, vehicle: vehicle, status: status);

/// Planning fictif : aujourd'hui (5 décembre 2026) et demain, 07:00 – 15:00, tricycle 02.
List<PlannedShift> demoPlanning() => <PlannedShift>[
  demoPlannedShift(startsAt: DateTime.utc(2026, 12, 5, 7), endsAt: DateTime.utc(2026, 12, 5, 15)),
  demoPlannedShift(
    id: 'cccccccc-2222-4333-8444-000000000002',
    startsAt: DateTime.utc(2026, 12, 6, 7),
    endsAt: DateTime.utc(2026, 12, 6, 15),
  ),
];

/// Faux planning : le test décide de chaque lecture. Par défaut, aucun créneau.
class FakePlanningGateway implements PlanningGateway {
  FakePlanningGateway({this.shifts = const <PlannedShift>[]});

  /// Rendu par [load] ; ignoré si [loadError] est posé.
  List<PlannedShift> shifts;

  /// Exception levée par [load] (coupure, refus du cœur).
  Object? loadError;

  /// Si posé, [load] attend ce signal.
  Completer<void>? gate;

  int loadCount = 0;

  @override
  Future<List<PlannedShift>> load() async {
    loadCount++;
    if (gate != null) await gate!.future;
    if (loadError != null) throw loadError!;
    return shifts;
  }
}

/// Compte fictif du chauffeur connecté.
const String demoDriverId = 'chauffeur-1';

/// Faux profil : [label] `null` = profil sans prénom. Sans réseau : poser [loadError].
class FakeConnectedDriverGateway implements ConnectedDriverGateway {
  FakeConnectedDriverGateway({this.label, this.userId = demoDriverId});

  String? label;
  String userId;
  Object? loadError;

  /// Si posé, [load] attend ce signal.
  Completer<void>? gate;

  int loadCount = 0;

  @override
  Future<ConnectedDriver> load() async {
    loadCount++;
    final ConnectedDriver answered = ConnectedDriver(userId: userId, label: label);
    if (gate != null) await gate!.future;
    if (loadError != null) throw loadError!;
    return answered;
  }
}

/// Vrai magasin ([SecureConnectedDriverStore]) sur un stockage en mémoire, compte réglable.
class DriverLabelTrace {
  DriverLabelTrace({this.userId = demoDriverId});

  String? userId;
  final MemorySecureStore secure = MemorySecureStore();
  late final SecureConnectedDriverStore store = SecureConnectedDriverStore(secure, () async => userId);

  String? get raw => secure.values[SecureConnectedDriverStore.key];
}

/// Heure de fermeture fictive : 15:02 à Dakar (UTC+0).
final DateTime demoClosedAt = DateTime.utc(2026, 12, 5, 15, 2);

/// Récapitulatif fictif d'un service fermé : 12 courses dont 3 hélées, 4 500 FCFA
/// en espèces, 1 000 FCFA en paiement mobile, une course non payée.
ShiftSummary demoSummary({
  int unpaid = 1,
  int cash = 4500,
  int endKm = 12538,
  String? handoverId = 'a1b2c3d4-0000-4000-8000-000000000042',
}) => ShiftSummary(
  shiftId: '11111111-2222-4333-8444-555555555555',
  closed: true,
  startedAt: demoNow,
  endedAt: demoClosedAt,
  startOdometerKm: 12486,
  endOdometerKm: endKm,
  rideCount: 12,
  heleeRideCount: 3,
  cancelledRideCount: 1,
  cashCollectedXof: cash,
  mobileMoneyCollectedXof: 1000,
  unpaidRideCount: unpaid,
  cashHandoverId: handoverId,
);

/// Récapitulatif d'un service encore ouvert (`getShiftSummary` avant la fermeture) :
/// ni heure de fin ni remise de caisse.
ShiftSummary demoOpenSummary() => ShiftSummary(
  shiftId: '11111111-2222-4333-8444-555555555555',
  closed: false,
  startedAt: demoNow,
  startOdometerKm: 12486,
  rideCount: 2,
  heleeRideCount: 0,
  cancelledRideCount: 0,
  cashCollectedXof: 1000,
  mobileMoneyCollectedXof: 0,
  unpaidRideCount: 0,
);

/// Faux accès à la fermeture : le test décide de chaque réponse.
class FakeCloseGateway implements CloseGateway {
  /// Si posé, [closeShift] attend ce signal : l'état « envoi en cours » est visible.
  Completer<void>? gate;

  /// Réponse de [closeShift] ; par défaut, le service est fermé.
  CloseShiftResult Function(int km)? answer;

  /// Exception levée par [closeShift] (erreur interne).
  Object? closeError;

  /// Clé de la fermeture restée en file avant un redémarrage ; `null` : aucune.
  String? pendingKey;

  /// Exception levée par [pendingCloseKey] (file illisible).
  Object? pendingError;

  /// Service dont une fermeture est en file au démarrage ; `null` : aucune.
  /// Rendu par [pendingCloseShiftId].
  String? pendingShiftId;
  Object? pendingShiftIdError;

  /// Rendu par [readSummary] ; ignoré si [summaryError] est posé.
  ShiftSummary? summary;

  /// Exception levée par [readSummary] (coupure, refus du cœur).
  Object? summaryError;

  /// Si posé, [readSummary] attend ce signal : la lecture lente est visible.
  Completer<void>? summaryGate;

  /// Rendu par [readLastOdometerKm] ; `null` : le cœur ne rend aucun relevé.
  int? lastKm;

  /// Exception levée par [readLastOdometerKm] (coupure, refus du cœur).
  Object? lastKmError;

  /// Si posé, [readLastOdometerKm] attend ce signal.
  Completer<void>? lastKmGate;

  int lastKmReads = 0;

  final List<String> closedShiftIds = <String>[];
  final List<int> closedWith = <int>[];
  final List<DateTime> closedAt = <DateTime>[];
  int summaryReads = 0;
  final StreamController<(String, CloseShiftResult)> queued =
      StreamController<(String, CloseShiftResult)>.broadcast();

  /// Résultat tardif de l'action de clé [key] (retour du réseau).
  ///
  /// Comme la vraie file : l'action est supprimée avant que le résultat ne soit
  /// émis, [pendingCloseKey] ne la rend donc plus (sauf si elle reste en file).
  void emit(String key, CloseShiftResult result) {
    if (result is! CloseQueued && pendingKey == key) pendingKey = null;
    queued.add((key, result));
  }

  @override
  Future<CloseShiftResult> closeShift({
    required String shiftId,
    required int endOdometerKm,
    required DateTime occurredAt,
  }) async {
    closedShiftIds.add(shiftId);
    closedWith.add(endOdometerKm);
    closedAt.add(occurredAt);
    if (gate != null) await gate!.future;
    if (closeError != null) throw closeError!;
    final CloseShiftResult result =
        answer == null ? ShiftClosed(demoSummary(endKm: endOdometerKm)) : answer!(endOdometerKm);
    // Une fermeture mise en file reste dans la file du téléphone jusqu'à son envoi.
    if (result is CloseQueued && result.idempotencyKey != null) pendingKey = result.idempotencyKey;
    return result;
  }

  @override
  Future<String?> pendingCloseKey(String shiftId) async {
    if (pendingError != null) throw pendingError!;
    return pendingKey;
  }

  @override
  Future<String?> pendingCloseShiftId() async {
    if (pendingShiftIdError != null) throw pendingShiftIdError!;
    return pendingShiftId;
  }

  @override
  Stream<CloseShiftResult> queuedOutcomes(String idempotencyKey, String shiftId) => queued.stream
      .where(((String, CloseShiftResult) e) => e.$1 == idempotencyKey)
      .map(((String, CloseShiftResult) e) => e.$2);

  @override
  Future<ShiftSummary?> readSummary(String shiftId) async {
    summaryReads++;
    if (summaryGate != null) await summaryGate!.future;
    if (summaryError != null) throw summaryError!;
    return summary;
  }

  @override
  Future<int?> readLastOdometerKm() async {
    lastKmReads++;
    if (lastKmGate != null) await lastKmGate!.future;
    if (lastKmError != null) throw lastKmError!;
    return lastKm;
  }
}

/// Fin de session factice : compte les appels, échoue si [fail] est posé.
class FakeSignOut {
  int calls = 0;
  bool fail = false;
  Completer<void>? gate;

  Future<void> call() async {
    calls++;
    if (gate != null) await gate!.future;
    if (fail) throw StateError('effacement impossible');
  }
}

/// Trace du service à solder sur le téléphone : vrai magasin ([SecureServiceToSettleStore]) sur un
/// stockage en mémoire, avec un compte connecté réglable. Un redémarrage de l'app se simule en gardant
/// la même trace pour un nouveau conteneur ; un autre chauffeur, en changeant [userId].
class SettleTrace {
  SettleTrace({this.userId = 'chauffeur-1'});

  /// Compte connecté ; `null` : session pas connue.
  String? userId;
  final MemorySecureStore secure = MemorySecureStore();
  late final SecureServiceToSettleStore store = SecureServiceToSettleStore(secure, () async => userId);

  /// Contenu brut gardé ; `null` : rien.
  String? get raw => secure.values[SecureServiceToSettleStore.key];
}

/// Conteneur de test : faux accès au cœur, horloge fixe (ou [clock]). Sans [offers], aucune
/// proposition n'est en attente (`204`) : l'écran « Disponible » reste tel quel.
ProviderContainer serviceContainer(
  FakeShiftGateway gateway, {
  FakePlanningGateway? planning,
  FakeCloseGateway? close,
  FakeSignOut? signOut,
  Stream<PositionProblem?>? positionProblems,
  Future<void> Function()? positionRetry,
  LocationReader? locationReader,
  FakeOfferGateway? offers,
  NetworkStatus? network,
  QueueGateway? queue,
  SettleTrace? trace,
  ServiceToSettleStore? settleStore,
  DateTime Function()? clock,
  FakeConnectedDriverGateway? driver,
  DriverLabelTrace? driverTrace,
  List<Override> extra = const <Override>[],
}) {
  final ProviderContainer container = ProviderContainer(
    overrides: <Override>[
      // Trace du service à solder en mémoire : jamais le stockage sécurisé du téléphone.
      serviceToSettleStoreProvider.overrideWithValue(settleStore ?? (trace ?? SettleTrace()).store),
      // Chauffeur connecté : sans [driver], profil sans prénom, aucune ligne à l'écran.
      connectedDriverGatewayProvider.overrideWithValue(driver ?? FakeConnectedDriverGateway()),
      connectedDriverStoreProvider.overrideWithValue((driverTrace ?? DriverLabelTrace()).store),
      offerGatewayProvider.overrideWithValue(offers ?? (FakeOfferGateway()..current = null)),
      // « Disponible » lit la file locale (rappel d'encaissement) : file vide par défaut,
      // la base chiffrée n'étant pas fournie aux tests de l'écran.
      queueGatewayProvider.overrideWithValue(queue ?? FakeQueueGateway()),
      networkStatusProvider.overrideWithValue(network ?? FakeNetwork()),
      shiftGatewayProvider.overrideWithValue(gateway),
      planningGatewayProvider.overrideWithValue(planning ?? FakePlanningGateway()),
      closeGatewayProvider.overrideWithValue(close ?? FakeCloseGateway()),
      driverSignOutProvider.overrideWithValue((signOut ?? FakeSignOut()).call),
      serviceClockProvider.overrideWithValue(clock ?? () => demoNow),
      // Le suivi n'est pas fourni aux tests de l'écran : aucun problème de position par défaut.
      positionProblemProvider.overrideWith((Ref ref) => positionProblems ?? Stream<PositionProblem?>.value(null)),
      if (positionRetry != null) positionRetryProvider.overrideWithValue(positionRetry),
      if (locationReader != null) trackingLocationReaderProvider.overrideWithValue(locationReader),
      ...extra,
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

/// Écran de service seul, sans bandeau de débogage, avec le thème « grandes
/// tailles » de l'app chauffeur.
Future<ProviderContainer> pumpService(
  WidgetTester tester,
  FakeShiftGateway gateway, {
  FakePlanningGateway? planning,
  double textScale = 1.0,
  Key? boundaryKey,
  bool settle = true,
  FakeCloseGateway? close,
  FakeSignOut? signOut,
  Stream<PositionProblem?>? positionProblems,
  Future<void> Function()? positionRetry,
  LocationReader? locationReader,
  FakeOfferGateway? offers,
  NetworkStatus? network,
  DateTime Function()? clock,
  QueueGateway? queue,
  SettleTrace? trace,
  FakeConnectedDriverGateway? driver,
  DriverLabelTrace? driverTrace,
  List<Override> extra = const <Override>[],
}) async {
  usePhonePortrait(tester);
  gateway.reflectsOpened = true;
  final ProviderContainer container = serviceContainer(
    gateway,
    planning: planning,
    close: close,
    signOut: signOut,
    positionProblems: positionProblems,
    positionRetry: positionRetry,
    locationReader: locationReader,
    offers: offers,
    network: network,
    clock: clock,
    queue: queue,
    trace: trace,
    driver: driver,
    driverTrace: driverTrace,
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
      // Comme l'app : le récapitulatif du service fermé passe au-dessus de l'écran.
      child: ClosedRecapOverlay(child: child!),
    ),
    home: const ServiceScreen(),
  );
  if (boundaryKey != null) app = RepaintBoundary(key: boundaryKey, child: app);
  await tester.pumpWidget(UncontrolledProviderScope(container: container, child: app));
  if (settle) {
    await tester.pumpAndSettle();
  } else {
    await tester.pump();
  }
  return container;
}

/// Touche les chiffres de [digits] au pavé.
Future<void> typeKm(WidgetTester tester, String digits) async {
  for (final String d in digits.split('')) {
    final Finder key = find.byKey(ValueKey<String>('touche-$d'));
    await tester.ensureVisible(key);
    await tester.tap(key);
    await tester.pump();
  }
}

/// Fait défiler jusqu'au point [label] du contrôle (le corps défile au-dessus du
/// bloc d'actions) puis le touche.
Future<void> tapPoint(WidgetTester tester, String label) async {
  final Finder tile = find.text(label);
  await tester.ensureVisible(tile);
  await tester.tap(tile);
  await tester.pump();
}

/// Touche chacun des quatre points du contrôle.
Future<void> tapAllChecklistPoints(WidgetTester tester, AppLocalizations l10n) async {
  for (final String label in <String>[
    l10n.serviceCheckTiresAndBrakes,
    l10n.serviceCheckLightsAndHorn,
    l10n.serviceCheckCleanCabin,
    l10n.serviceCheckPhoneMounted,
  ]) {
    final Finder tile = find.text(label);
    await tester.ensureVisible(tile);
    await tester.tap(tile);
    await tester.pump();
  }
}

AppLocalizations frTexts() => lookupAppLocalizations(const Locale('fr'));
