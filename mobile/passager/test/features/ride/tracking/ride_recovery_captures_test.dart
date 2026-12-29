import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';
import 'package:passager/app.dart';
import 'package:passager/features/ride/order/order_controller.dart' show rideApiProvider;
import 'package:passager/features/ride/order/ride_api.dart';
import 'package:passager/l10n/generated/app_localizations.dart';

import '../../../support/auth_fakes.dart' show MemoryTokenStore;
import '../../../support/capture_fonts.dart';
import '../destination/support.dart' show captureFrameKey, usePhoneSurface;
import '../order/support.dart';
import '../price/support.dart' show problem;

/// Captures de la reprise de la course en cours (L1-RID-01, L1-RID-04), golden tests.
///
/// Sans option, chaque test vérifie seulement que l'état s'affiche sans
/// erreur. Pour produire les PNG de `docs/design/captures/` (vraies polices,
/// vraies icônes) :
///
///     flutter test --dart-define=FIDJU_CAPTURE=true --update-goldens \
///       test/features/ride/tracking/ride_recovery_captures_test.dart
const bool _capture = bool.fromEnvironment('FIDJU_CAPTURE');
const double _tallHeight = 980;
const String _folder = '../../../../../../docs/design/captures/2026-12-01-mobile-course-en-cours';

final AppLocalizations fr = lookupAppLocalizations(const Locale('fr'));

Future<void> _shoot(WidgetTester tester, String name) async {
  expect(tester.takeException(), isNull);
  if (!_capture) return;
  await tester.runAsync(() async {
    final BuildContext context = tester.element(find.byType(Navigator).first);
    // Le logo est une image du paquet partagé : décodé avant la capture.
    await precacheImage(
      const AssetImage('assets/logo/logo-fidju-complet.png', package: 'fidju_shared'),
      context,
    );
    await precacheImage(
      const AssetImage('assets/logo/logo-fidju-sans-slogan.png', package: 'fidju_shared'),
      context,
    );
  });
  await tester.pump(const Duration(milliseconds: 300));
  await expectLater(find.byKey(captureFrameKey), matchesGoldenFile('$_folder/$name.png'));
}

/// Lance l'app complète (vrai routeur, vrais accueil et suivi) sur un faux cœur
/// et une session ouverte, dans un cadre de capture 390 × 844. Le suivi tourne
/// sans fin (cercle de chargement) : pas de `pumpAndSettle`.
Future<void> _launch(WidgetTester tester, {required OrderBackend backend}) async {
  usePhoneSurface(tester);
  final FakeSession fakeSession = FakeSession(signedInSession());
  final ProviderContainer container = ProviderContainer(
    overrides: <Override>[
      rideApiProvider.overrideWithValue(
        RideApi(backend.client, runner: SessionRequestRunner(fakeSession)),
      ),
      sessionControllerProvider.overrideWith(() => fakeSession),
      tokenStoreProvider.overrideWithValue(MemoryTokenStore()),
    ],
  );
  addTearDown(container.dispose);
  await tester.pumpWidget(
    UncontrolledProviderScope(
      container: container,
      child: RepaintBoundary(key: captureFrameKey, child: const PassagerApp()),
    ),
  );
  await pumpFrames(tester);
}

void main() {
  setUpAll(() async {
    if (_capture) await loadCaptureFonts();
  });

  // L'app complète montre le ruban « DEBUG » en mode test : masqué pour les captures.
  setUp(() => WidgetsApp.debugAllowBannerOverride = false);
  tearDown(() => WidgetsApp.debugAllowBannerOverride = true);

  testWidgets('capture : suivi retrouvé au lancement', (WidgetTester tester) async {
    final OrderBackend backend = OrderBackend()
      ..listScript.add(ridePage(<Map<String, Object?>>[listedRide(status: 'RECHERCHE')]));
    await _launch(tester, backend: backend);
    expect(find.text(fr.trackingSearchingTitle), findsOneWidget);
    expect(find.text('Gare routière'), findsOneWidget);
    await _shoot(tester, '01-suivi-retrouve-au-lancement');
  });

  testWidgets('le titre du suivi est une région vivante annoncée par la lecture d\'écran', (
    WidgetTester tester,
  ) async {
    final OrderBackend backend = OrderBackend()
      ..listScript.add(ridePage(<Map<String, Object?>>[listedRide(status: 'RECHERCHE')]));
    await _launch(tester, backend: backend);
    final Finder liveRegion = find.byWidgetPredicate(
      (Widget w) => w is Semantics && w.properties.liveRegion == true,
    );
    expect(liveRegion, findsWidgets);
    expect(
      find.descendant(of: liveRegion, matching: find.text(fr.trackingSearchingTitle)),
      findsOneWidget,
    );
  });

  testWidgets('capture : prix puis suivi après un 409', (WidgetTester tester) async {
    final OrderBackend backend = OrderBackend();
    backend.rideScript.add(problem(409, code: 'PASSENGER_RIDE_ALREADY_OPEN'));
    backend.listScript.add(ridePage(<Map<String, Object?>>[listedRide(status: 'RECHERCHE')]));
    await pumpOrderApp(tester, backend: backend, height: _tallHeight);
    await _shoot(tester, '02a-prix-avant-commande');

    // Le suivi se capture à la hauteur d'un téléphone.
    tester.view.physicalSize = const Size(390, 844);
    await tester.pump();
    await tapOrder(tester);
    await pumpFrames(tester);
    expect(find.text(fr.trackingSearchingTitle), findsOneWidget);
    expect(find.text(fr.orderErrorAlreadyOpen), findsNothing);
    await _shoot(tester, '02b-suivi-apres-409');
  });

  testWidgets('capture : suivi sans libellé d\'arrivée', (WidgetTester tester) async {
    final OrderBackend backend = OrderBackend()
      ..listScript.add(ridePage(<Map<String, Object?>>[listedRide(method: 'CASH', label: null)]));
    await _launch(tester, backend: backend);
    expect(find.byIcon(Icons.flag_outlined), findsNothing);
    expect(find.byIcon(Icons.payments_outlined), findsOneWidget);
    await _shoot(tester, '03-suivi-sans-arrivee');
  });

  testWidgets('capture : suivi, texte à 200 %', (WidgetTester tester) async {
    await pumpOrderApp(tester, backend: OrderBackend(), textScale: 2, height: 1600);
    await tapOrder(tester);
    await pumpFrames(tester);
    tester.view.physicalSize = const Size(390, 844);
    await tester.pump();
    expect(find.text(fr.trackingSearchingTitle), findsOneWidget);
    await _shoot(tester, '04-texte-200');
  });

  testWidgets('capture : lancement, lecture en cours puis suivi', (WidgetTester tester) async {
    final Completer<ApiResponse> reading = Completer<ApiResponse>();
    final OrderBackend backend = OrderBackend()..listScript.add(reading);
    await _launch(tester, backend: backend);
    expect(backend.listCalls, hasLength(1));
    expect(find.text(fr.trackingSearchingTitle), findsNothing);
    await _shoot(tester, '05a-lancement-lecture-en-cours');

    reading.complete(ridePage(<Map<String, Object?>>[listedRide(status: 'RECHERCHE')]));
    await pumpFrames(tester);
    expect(find.text(fr.trackingSearchingTitle), findsOneWidget);
    await _shoot(tester, '05b-lancement-suivi');
  });

  testWidgets('capture : sans réseau, accueil intact', (WidgetTester tester) async {
    final OrderBackend backend = OrderBackend()
      ..listScript.add(const NetworkUnavailable(NetworkFailure.unreachable));
    await _launch(tester, backend: backend);
    expect(find.text(fr.homeStatus), findsOneWidget);
    await _shoot(tester, '06a-sans-reseau-accueil');
  });

  testWidgets('capture : aucune course à reprendre, accueil', (WidgetTester tester) async {
    final OrderBackend backend = OrderBackend()..listScript.add(ridePage(<Map<String, Object?>>[]));
    await _launch(tester, backend: backend);
    expect(find.text(fr.homeStatus), findsOneWidget);
    await _shoot(tester, '06b-aucune-course-accueil');
  });
}
