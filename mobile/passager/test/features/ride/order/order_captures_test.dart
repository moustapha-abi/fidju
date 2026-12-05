import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/widgets.dart';
import 'package:flutter_test/flutter_test.dart';

import '../../../support/capture_fonts.dart';
import '../destination/support.dart';
import '../price/support.dart';
import 'support.dart';

/// Captures de l'envoi de la commande et du premier état du suivi (golden tests, PNG).
///
/// Sans option, le test vérifie seulement que chaque état s'affiche sans
/// erreur. Pour produire les PNG de `docs/design/captures/` (vraies polices,
/// vraies icônes) :
///
///     flutter test --dart-define=FIDJU_CAPTURE=true --update-goldens \
///       test/features/ride/order/order_captures_test.dart
const bool _capture = bool.fromEnvironment('FIDJU_CAPTURE');
const double _tallHeight = 980;
const String _folder = '../../../../../../docs/design/captures/2026-12-01-mobile-commande-passager';

Future<void> _shoot(WidgetTester tester, String name) async {
  expect(tester.takeException(), isNull);
  if (!_capture) return;
  await tester.runAsync(() async {
    final BuildContext context = tester.element(find.byType(Navigator));
    // Le logo est une image du paquet partagé : décodé avant la capture.
    await precacheImage(
      const AssetImage('assets/logo/logo-fidju-sans-slogan.png', package: 'fidju_shared'),
      context,
    );
  });
  await tester.pump(const Duration(milliseconds: 300));
  await expectLater(find.byKey(captureFrameKey), matchesGoldenFile('$_folder/$name.png'));
}

void main() {
  setUpAll(() async {
    if (_capture) await loadCaptureFonts();
  });

  testWidgets('capture : prêt à commander, Wave choisi', (WidgetTester tester) async {
    await pumpOrderApp(tester, backend: OrderBackend(), height: _tallHeight);
    await _shoot(tester, '01-pret-a-commander');
  });

  testWidgets('capture : envoi en cours, bouton occupé', (WidgetTester tester) async {
    final OrderBackend backend = OrderBackend();
    backend.rideScript.add(Completer<ApiResponse>());
    await pumpOrderApp(tester, backend: backend, height: _tallHeight);
    await tapOrder(tester);
    await tester.pump();
    await tester.pump();
    await _shoot(tester, '02-envoi-en-cours');
  });

  testWidgets('capture : sans connexion, réessayer', (WidgetTester tester) async {
    final OrderBackend backend = OrderBackend();
    backend.rideScript.add(const NetworkUnavailable(NetworkFailure.unreachable));
    await pumpOrderApp(tester, backend: backend, height: _tallHeight);
    await tapOrder(tester);
    await pumpFrames(tester);
    await _shoot(tester, '03-sans-connexion');
  });

  testWidgets('capture : course déjà ouverte', (WidgetTester tester) async {
    final OrderBackend backend = OrderBackend();
    backend.rideScript.add(problem(409, code: 'PASSENGER_RIDE_ALREADY_OPEN'));
    await pumpOrderApp(tester, backend: backend, height: _tallHeight);
    await tapOrder(tester);
    await pumpFrames(tester);
    await _shoot(tester, '04-course-deja-ouverte');
  });

  testWidgets('capture : prix expiré, recalculer', (WidgetTester tester) async {
    final OrderBackend backend = OrderBackend();
    backend.rideScript.add(problem(422, code: 'ESTIMATE_EXPIRED'));
    await pumpOrderApp(tester, backend: backend, height: _tallHeight);
    await tapOrder(tester);
    await pumpFrames(tester);
    await _shoot(tester, '05-prix-expire');
  });

  testWidgets('capture : destination hors zone', (WidgetTester tester) async {
    final OrderBackend backend = OrderBackend();
    backend.rideScript.add(problem(422, code: 'OUTSIDE_SERVICE_AREA'));
    await pumpOrderApp(tester, backend: backend, height: _tallHeight);
    await tapOrder(tester);
    await pumpFrames(tester);
    await _shoot(tester, '06-hors-zone');
  });

  testWidgets('capture : session expirée, se connecter', (WidgetTester tester) async {
    final OrderBackend backend = OrderBackend();
    // 401, renouvellement, puis 401 encore : session perdue.
    backend.rideScript
      ..add(problem(401))
      ..add(problem(401));
    await pumpOrderApp(tester, backend: backend, height: _tallHeight);
    await tapOrder(tester);
    await pumpFrames(tester);
    await _shoot(tester, '07-session-expiree');
  });

  testWidgets('capture : suivi, recherche d\'un chauffeur', (WidgetTester tester) async {
    await pumpOrderApp(tester, backend: OrderBackend(), height: 844);
    await tapOrder(tester);
    await pumpFrames(tester);
    await _shoot(tester, '08-recherche-chauffeur');
  });
}
