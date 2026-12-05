import 'dart:async';

import 'package:chauffeur/features/service/service_screen.dart';
import 'package:chauffeur/features/service/shift_gateway.dart';
import 'package:chauffeur/features/service/shift_models.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';

/// Données fictives : véhicule « Tricycle 02 », dernier relevé 12 480 km.
const VehicleInfo demoVehicle = VehicleInfo(plateNumber: 'DEMO-ZG-02', fleetNumber: '02');
const int demoLastKm = 12480;

/// Instant fixe de l'action sur le téléphone : 07:04 à Dakar (UTC+0 en hiver).
final DateTime demoNow = DateTime.utc(2026, 12, 5, 7, 4);

Shift demoShift({int km = 12486}) => Shift(
  id: '11111111-2222-4333-8444-555555555555',
  startedAt: demoNow,
  vehicle: demoVehicle,
  startOdometerKm: km,
);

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

  /// Résultat tardif de l'action de clé [key] (retour du réseau).
  void emit(String key, OpenShiftResult result) => queued.add((key, result));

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

/// Conteneur de test : faux accès au cœur, horloge fixe.
ProviderContainer serviceContainer(FakeShiftGateway gateway) {
  final ProviderContainer container = ProviderContainer(
    overrides: <Override>[
      shiftGatewayProvider.overrideWithValue(gateway),
      serviceClockProvider.overrideWithValue(() => demoNow),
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
  double textScale = 1.0,
  Key? boundaryKey,
  bool settle = true,
}) async {
  usePhonePortrait(tester);
  final ProviderContainer container = serviceContainer(gateway);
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
