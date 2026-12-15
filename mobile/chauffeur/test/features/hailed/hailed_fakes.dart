import 'dart:async';

import 'package:chauffeur/features/alert/alert_gateway.dart';
import 'package:chauffeur/features/hailed/hailed_controller.dart';
import 'package:chauffeur/features/hailed/hailed_gateway.dart';
import 'package:chauffeur/features/hailed/hailed_models.dart';
import 'package:chauffeur/features/hailed/hailed_screen.dart';
import 'package:chauffeur/features/offer/offer_gateway.dart';
import 'package:chauffeur/features/offer/offer_models.dart';
import 'package:chauffeur/features/payment/cash_gateway.dart';
import 'package:chauffeur/features/ride/ride_gateway.dart';
import 'package:chauffeur/features/ride/ride_models.dart';
import 'package:chauffeur/features/service/close_gateway.dart';
import 'package:chauffeur/features/service/service_screen.dart';
import 'package:chauffeur/features/service/shift_gateway.dart';
import 'package:chauffeur/features/service/shift_models.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';

import '../offer/offer_fakes.dart' show FakeOfferGateway;
import '../payment/cash_fakes.dart' show FakeCashGateway, FakeNetworkStatus;
import '../ride/ride_fakes.dart';
import '../service/service_fakes.dart' as svc;

export '../ride/ride_fakes.dart' show demoNow, demoRideId, frTexts, usePhonePortrait;

/// Position fictive du départ (Ziguinchor), jamais affichée.
const LocationFix demoFix = LocationFix(latitude: 12.5681, longitude: -16.2733);

/// Repères fictifs rendus par le cœur.
const List<Landmark> demoLandmarks = <Landmark>[
  Landmark(
    id: '0b1d7c5e-1111-4a2b-8c3d-000000000001',
    name: 'Marché Saint-Maur',
    neighborhood: 'Saint-Maur',
    latitude: 12.5602,
    longitude: -16.2791,
  ),
  Landmark(
    id: '0b1d7c5e-1111-4a2b-8c3d-000000000002',
    name: 'Gare routière',
    neighborhood: 'Kandé',
    latitude: 12.5511,
    longitude: -16.2650,
  ),
  Landmark(
    id: '0b1d7c5e-1111-4a2b-8c3d-000000000003',
    name: 'Hôpital régional',
    latitude: 12.5744,
    longitude: -16.2705,
  ),
];

/// Course hélée rendue par le cœur : `EN_COURSE`, 500 FCFA en espèces, sans
/// passager ni lieu de prise en charge nommé (valeurs servies par le cœur).
DriverRide hailedRide({
  int revision = 1,
  String? dropoffLabel,
  int? amountDueXof = 500,
  OfferPaymentMethod? paymentMethod = OfferPaymentMethod.cash,
  RideStatus status = RideStatus.inProgress,
}) => DriverRide(
  id: demoRideId,
  status: status,
  dropoffLabel: dropoffLabel,
  amountDueXof: amountDueXof,
  paymentMethod: paymentMethod,
  revision: revision,
  origin: RideOrigin.hailed,
);

/// Faux accès au cœur : le test décide de chaque réponse.
class FakeHailedGateway implements HailedGateway {
  /// Réponse de [create] ; par défaut, le cœur crée la course.
  HailedResult Function()? createAnswer;

  /// Exception levée par [create] (erreur interne).
  Object? createError;

  /// Si posé, [create] attend ce signal : l'état « envoi en cours » est visible.
  Completer<void>? createGate;

  /// Réponse de [setDropoff] ; par défaut, le cœur enregistre la destination.
  HailedResult Function(Landmark landmark)? dropoffAnswer;
  Object? dropoffError;
  Completer<void>? dropoffGate;

  /// Rendus par [landmarks] ; ignoré si [landmarksError] est posé.
  List<Landmark> landmarkList = demoLandmarks;
  Object? landmarksError;
  Completer<void>? landmarksGate;

  /// Clé de la création restée dans la file ; `null` : aucune.
  String? pendingKey;
  Object? pendingError;

  /// Clé de la destination restée dans la file ; `null` : aucune.
  String? pendingDropoff;
  Object? pendingDropoffError;

  /// Si posé, [pendingDropoffKey] attend ce signal : la lecture de la file est retenue.
  Completer<void>? pendingDropoffGate;

  final List<({double latitude, double longitude, DateTime occurredAt})> created =
      <({double latitude, double longitude, DateTime occurredAt})>[];
  final List<(String, Landmark, DateTime)> dropoffs = <(String, Landmark, DateTime)>[];
  int landmarkReads = 0;
  final StreamController<(String, HailedResult)> queued =
      StreamController<(String, HailedResult)>.broadcast();

  /// Résultat tardif de l'action de clé [key] (retour du réseau).
  void emit(String key, HailedResult result) {
    if (result is! HailedQueued && pendingKey == key) pendingKey = null;
    if (result is! HailedQueued && pendingDropoff == key) pendingDropoff = null;
    queued.add((key, result));
  }

  @override
  Future<HailedResult> create({
    required double latitude,
    required double longitude,
    required DateTime occurredAt,
  }) async {
    created.add((latitude: latitude, longitude: longitude, occurredAt: occurredAt));
    if (createGate != null) await createGate!.future;
    if (createError != null) throw createError!;
    final HailedResult result = createAnswer == null ? HailedDone(hailedRide()) : createAnswer!();
    if (result is HailedQueued && result.idempotencyKey != null) pendingKey = result.idempotencyKey;
    return result;
  }

  @override
  Future<HailedResult> setDropoff(
    String rideId,
    Landmark landmark, {
    required DateTime occurredAt,
  }) async {
    dropoffs.add((rideId, landmark, occurredAt));
    if (dropoffGate != null) await dropoffGate!.future;
    if (dropoffError != null) throw dropoffError!;
    final HailedResult result = dropoffAnswer != null
        ? dropoffAnswer!(landmark)
        : HailedDone(hailedRide(revision: 2, dropoffLabel: landmark.name));
    if (result is HailedQueued && result.idempotencyKey != null) {
      pendingDropoff = result.idempotencyKey;
    }
    return result;
  }

  @override
  Future<List<Landmark>> landmarks() async {
    landmarkReads++;
    if (landmarksGate != null) await landmarksGate!.future;
    if (landmarksError != null) throw landmarksError!;
    return landmarkList;
  }

  @override
  Future<String?> pendingCreateKey() async {
    if (pendingError != null) throw pendingError!;
    return pendingKey;
  }

  @override
  Future<String?> pendingDropoffKey(String rideId) async {
    if (pendingDropoffGate != null) await pendingDropoffGate!.future;
    if (pendingDropoffError != null) throw pendingDropoffError!;
    return pendingDropoff;
  }

  @override
  Stream<HailedResult> queuedOutcomes(String idempotencyKey) => queued.stream
      .where(((String, HailedResult) e) => e.$1 == idempotencyKey)
      .map(((String, HailedResult) e) => e.$2);
}

/// Faux lecteur de position : le test décide de l'autorisation et de la lecture.
class FakeLocationReader implements LocationReader {
  FakeLocationReader({
    this.access = LocationAccess.granted,
    this.afterRequest = LocationAccess.granted,
  });

  LocationAccess access;

  /// Autorisation obtenue après le dialogue système.
  LocationAccess afterRequest;

  /// Exception levée par [read].
  Object? readError;

  /// Si posé, [read] attend ce signal.
  Completer<void>? readGate;

  int reads = 0;
  int requests = 0;
  Duration? lastTimeLimit;

  @override
  Future<LocationAccess> checkAccess() async => access;

  @override
  Future<LocationAccess> requestAccess() async {
    requests++;
    access = afterRequest;
    return access;
  }

  @override
  Future<LocationFix> read({required Duration timeLimit}) async {
    reads++;
    lastTimeLimit = timeLimit;
    if (readGate != null) await readGate!.future;
    if (readError != null) throw readError!;
    return demoFix;
  }

  @override
  Future<bool> openAppSettings() async => true;

  @override
  Future<bool> openLocationSettings() async => true;
}

/// Conteneur de test : faux accès au cœur, faux lecteur de position, horloge fixe.
/// Sans [reader], aucun lecteur n'est fourni (comme l'app tant que la position du
/// chauffeur n'est pas livrée).
ProviderContainer hailedContainer(
  FakeHailedGateway gateway, {
  FakeLocationReader? reader,
  FakeRideGateway? rides,
  FakeNetworkStatus? network,
  AlertGateway? alerts,
}) {
  final ProviderContainer container = ProviderContainer(
    overrides: <Override>[
      if (alerts != null) alertGatewayProvider.overrideWithValue(alerts),
      networkStatusProvider.overrideWithValue(network ?? FakeNetworkStatus()),
      hailedGatewayProvider.overrideWithValue(gateway),
      if (reader != null) hailedLocationReaderProvider.overrideWithValue(reader),
      hailedClockProvider.overrideWithValue(() => demoNow),
      rideGatewayProvider.overrideWithValue(rides ?? FakeRideGateway(ride: hailedRide())),
      rideClockProvider.overrideWithValue(() => demoNow),
    ],
  );
  addTearDown(container.dispose);
  return container;
}

/// Écran de la course hélée seul, sans bandeau de débogage, avec le thème de l'app
/// chauffeur ; la course est démarrée si [start] est vrai. Rend un état stable sauf
/// si [settle] est faux (état d'attente animé).
Future<ProviderContainer> pumpHailed(
  WidgetTester tester,
  FakeHailedGateway gateway, {
  FakeLocationReader? reader,
  FakeRideGateway? rides,
  FakeNetworkStatus? network,
  AlertGateway? alerts,
  bool start = true,
  double textScale = 1.0,
  Key? boundaryKey,
  bool settle = true,
  ProviderContainer? container,
}) async {
  usePhonePortrait(tester);
  final ProviderContainer c =
      container ??
      hailedContainer(
        gateway,
        reader: reader ?? FakeLocationReader(),
        rides: rides,
        network: network,
        alerts: alerts,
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
    home: const HailedView(),
  );
  if (boundaryKey != null) app = RepaintBoundary(key: boundaryKey, child: app);
  await tester.pumpWidget(UncontrolledProviderScope(container: c, child: app));
  if (start) unawaited(c.read(hailedControllerProvider.notifier).start());
  await tester.pump();
  if (settle) {
    await tester.pumpAndSettle();
  } else {
    await tester.pump(const Duration(milliseconds: 100));
  }
  return c;
}

/// Conteneur de l'écran « Disponible » (service ouvert) avec la course hélée : faux accès
/// au cœur pour le service, la fermeture et la course hélée.
ProviderContainer availableContainer(
  FakeHailedGateway gateway, {
  FakeLocationReader? reader,
  FakeRideGateway? rides,
  FakeNetworkStatus? network,
  FakeCashGateway? cash,
  FakeOfferGateway? offers,
}) {
  final ProviderContainer container = ProviderContainer(
    overrides: <Override>[
      // Aucune proposition en attente (`204`) : Disponible reste tel quel.
      offerGatewayProvider.overrideWithValue(offers ?? (FakeOfferGateway()..current = null)),
      networkStatusProvider.overrideWithValue(network ?? FakeNetworkStatus()),
      cashGatewayProvider.overrideWithValue(cash ?? FakeCashGateway()),
      shiftGatewayProvider.overrideWithValue(
        svc.FakeShiftGateway(context: ServiceContext(openShift: svc.demoShift())),
      ),
      closeGatewayProvider.overrideWithValue(svc.FakeCloseGateway()),
      driverSignOutProvider.overrideWithValue(svc.FakeSignOut().call),
      serviceClockProvider.overrideWithValue(() => demoNow),
      hailedGatewayProvider.overrideWithValue(gateway),
      if (reader != null) hailedLocationReaderProvider.overrideWithValue(reader),
      hailedClockProvider.overrideWithValue(() => demoNow),
      rideGatewayProvider.overrideWithValue(rides ?? FakeRideGateway(ride: hailedRide())),
      rideClockProvider.overrideWithValue(() => demoNow),
    ],
  );
  addTearDown(container.dispose);
  return container;
}

/// Écran « Disponible » (service ouvert), sans bandeau de débogage, avec le thème de
/// l'app chauffeur : la course hélée se démarre depuis son bouton.
Future<ProviderContainer> pumpAvailable(
  WidgetTester tester,
  FakeHailedGateway gateway, {
  FakeLocationReader? reader,
  FakeRideGateway? rides,
  FakeNetworkStatus? network,
  FakeCashGateway? cash,
  double textScale = 1.0,
  Key? boundaryKey,
}) async {
  usePhonePortrait(tester);
  final ProviderContainer container = availableContainer(
    gateway,
    reader: reader,
    rides: rides,
    network: network,
    cash: cash,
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
    home: const ServiceScreen(),
  );
  if (boundaryKey != null) app = RepaintBoundary(key: boundaryKey, child: app);
  await tester.pumpWidget(UncontrolledProviderScope(container: container, child: app));
  await tester.pumpAndSettle();
  return container;
}
