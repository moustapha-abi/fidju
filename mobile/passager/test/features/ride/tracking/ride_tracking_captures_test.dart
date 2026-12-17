import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';
import 'package:passager/l10n/generated/app_localizations.dart';

import '../../../support/capture_fonts.dart';
import '../../alert/alert_fakes.dart' show FakeNetworkStatus;
import '../destination/support.dart' show captureFrameKey;
import '../order/support.dart' show pumpFrames;
import '../price/support.dart' show problem;
import 'support.dart';

/// Captures du suivi de la course (L1-RID-04, partie mobile passager 1), golden tests
/// au format de référence 360 × 800 dp.
///
/// Sans option, chaque test vérifie seulement que l'état s'affiche sans
/// erreur. Pour produire les PNG de `docs/design/captures/` (vraies polices,
/// vraies icônes) :
///
///     flutter test --dart-define=FIDJU_CAPTURE=true --update-goldens \
///       test/features/ride/tracking/ride_tracking_captures_test.dart
const bool _capture = bool.fromEnvironment('FIDJU_CAPTURE');
const String _folder = '../../../../../../docs/design/captures/2026-12-06-mobile-suivi-course';

const String _dispatchFolder =
    '../../../../../../docs/design/captures/2026-12-10-passager-attente-dispatch-operateur';

final AppLocalizations fr = lookupAppLocalizations(const Locale('fr'));

Future<void> _shoot(WidgetTester tester, String name, {String folder = _folder}) async {
  expect(tester.takeException(), isNull);
  if (!_capture) return;
  await tester.runAsync(() async {
    final BuildContext context = tester.element(find.byType(Navigator).first);
    // Le logo est une image du paquet partagé : décodé avant la capture.
    await precacheImage(
      const AssetImage('assets/logo/logo-fidju-sans-slogan.png', package: 'fidju_shared'),
      context,
    );
  });
  await tester.pump(const Duration(milliseconds: 300));
  await expectLater(find.byKey(captureFrameKey), matchesGoldenFile('$folder/$name.png'));
}

void main() {
  setUpAll(() async {
    if (_capture) await loadCaptureFonts();
  });

  testWidgets('capture : chauffeur accepté, note 4,8', (WidgetTester tester) async {
    final TrackingBackend backend = TrackingBackend()
      ..rideScript.add(
        trackedRideJson(driver: driverJson(rating: 4.8), vehicle: vehicleJson()),
      );
    await pumpTracking(tester, backend: backend);
    expect(find.text(fr.trackingAcceptedTitle), findsOneWidget);
    await _shoot(tester, '01-acceptee-note');
  });

  testWidgets('capture : chauffeur accepté, nouveau chauffeur', (WidgetTester tester) async {
    final TrackingBackend backend = TrackingBackend()
      ..rideScript.add(
        trackedRideJson(driver: driverJson(rating: null), vehicle: vehicleJson()),
      );
    await pumpTracking(tester, backend: backend);
    expect(find.text(fr.trackingDriverNew), findsOneWidget);
    await _shoot(tester, '02-acceptee-nouveau-chauffeur');
  });

  testWidgets('capture : sur place', (WidgetTester tester) async {
    final TrackingBackend backend = TrackingBackend()
      ..rideScript.add(
        trackedRideJson(
          status: 'SUR_PLACE',
          driver: driverJson(rating: 5),
          vehicle: vehicleJson(),
        ),
      );
    await pumpTracking(tester, backend: backend);
    expect(find.text(fr.trackingArrivedTitle), findsOneWidget);
    await _shoot(tester, '03-sur-place-note-entiere');
  });

  testWidgets('capture : en course', (WidgetTester tester) async {
    final TrackingBackend backend = TrackingBackend()
      ..rideScript.add(
        trackedRideJson(
          status: 'EN_COURSE',
          driver: driverJson(rating: 4.8),
          vehicle: vehicleJson(),
        ),
      );
    await pumpTracking(tester, backend: backend);
    expect(find.text(fr.trackingInProgressToTitle('Gare routière')), findsOneWidget);
    await _shoot(tester, '04-en-course');
  });

  testWidgets('capture : course terminée, Wave', (WidgetTester tester) async {
    final TrackingBackend backend = TrackingBackend()
      ..rideScript.add(trackedRideJson(status: 'TERMINEE'));
    await pumpTracking(tester, backend: backend);
    expect(find.text(fr.trackingCompletedTitle), findsOneWidget);
    await _shoot(tester, '05-terminee-wave');
  });

  testWidgets('capture : course terminée, espèces', (WidgetTester tester) async {
    final TrackingBackend backend = TrackingBackend()
      ..rideScript.add(trackedRideJson(status: 'TERMINEE', method: 'CASH'));
    await pumpTracking(tester, backend: backend);
    expect(find.text(fr.trackingCompletedTitle), findsOneWidget);
    await _shoot(tester, '06-terminee-especes');
  });

  testWidgets('capture : course annulée', (WidgetTester tester) async {
    final TrackingBackend backend = TrackingBackend()
      ..rideScript.add(trackedRideJson(status: 'ANNULEE'));
    await pumpTracking(tester, backend: backend);
    expect(find.text(fr.trackingCancelledTitle), findsOneWidget);
    await _shoot(tester, '07-annulee');
  });

  testWidgets('capture : sans réseau, dernier statut connu', (WidgetTester tester) async {
    final TrackingBackend backend = TrackingBackend()
      ..rideScript.addAll(<Object>[
        trackedRideJson(status: 'EN_COURSE', driver: driverJson(), vehicle: vehicleJson()),
        const NetworkUnavailable(NetworkFailure.unreachable),
      ]);
    await pumpTracking(tester, backend: backend);
    await elapse(tester, pollInterval);
    expect(find.text(fr.trackingOffline), findsOneWidget);
    await _shoot(tester, '08-sans-reseau');
  });

  testWidgets('capture : course anonymisée en cours', (WidgetTester tester) async {
    final TrackingBackend backend = TrackingBackend()
      ..rideScript.add(
        trackedRideJson(
          status: 'EN_COURSE',
          anonymized: true,
          driver: driverJson(),
          vehicle: vehicleJson(),
        ),
      );
    await pumpTracking(tester, backend: backend);
    expect(find.text(fr.trackingInProgressTitle), findsOneWidget);
    await _shoot(tester, '09-anonymisee-en-course');
  });

  testWidgets('capture : texte à 200 %', (WidgetTester tester) async {
    final TrackingBackend backend = TrackingBackend()
      ..rideScript.add(
        trackedRideJson(driver: driverJson(), vehicle: vehicleJson()),
      );
    await pumpTracking(tester, backend: backend, textScale: 2);
    expect(find.text(fr.trackingAcceptedTitle), findsOneWidget);
    await _shoot(tester, '10-texte-200');
  });

  testWidgets('capture : accepté, texte à 200 %, défilé jusqu\'au bouton Alerte', (
    WidgetTester tester,
  ) async {
    final TrackingBackend backend = TrackingBackend()
      ..rideScript.add(
        trackedRideJson(driver: driverJson(), vehicle: vehicleJson()),
      );
    await pumpTracking(tester, backend: backend, textScale: 2);
    await tester.drag(find.byType(SingleChildScrollView).first, const Offset(0, -1000));
    await pumpFrames(tester);
    final Rect button = tester.getRect(find.byKey(const ValueKey<String>('tracking-alert')));
    expect(button.top >= 0 && button.bottom <= 800, isTrue);
    await _shoot(tester, '19-acceptee-texte-200-bas');
  });

  testWidgets('capture : course introuvable', (WidgetTester tester) async {
    final TrackingBackend backend = TrackingBackend()
      ..rideScript.add(problem(404, code: 'RESOURCE_NOT_FOUND'));
    await pumpTracking(tester, backend: backend);
    expect(find.text(fr.trackingNotFoundTitle), findsOneWidget);
    await _shoot(tester, '11-course-introuvable');
  });

  testWidgets('capture : session expirée', (WidgetTester tester) async {
    final TrackingBackend backend = TrackingBackend()..rideScript.add(problem(401));
    await pumpTracking(tester, backend: backend);
    expect(find.text(fr.trackingSessionExpired), findsOneWidget);
    await _shoot(tester, '12-session-expiree');
  });

  testWidgets('capture : compte désactivé', (WidgetTester tester) async {
    final TrackingBackend backend = TrackingBackend()
      ..rideScript.add(problem(403, code: 'ACCOUNT_DISABLED'));
    await pumpTracking(tester, backend: backend);
    expect(find.text(fr.trackingAccountDisabled), findsOneWidget);
    await _shoot(tester, '13-compte-desactive');
  });

  testWidgets('capture : course payée', (WidgetTester tester) async {
    final TrackingBackend backend = TrackingBackend()
      ..rideScript.add(trackedRideJson(status: 'PAYEE'));
    await pumpTracking(
      tester,
      backend: backend,
      overrides: <Override>[networkStatusProvider.overrideWithValue(FakeNetworkStatus())],
    );
    expect(find.text(fr.trackingPaidTitle), findsOneWidget);
    await _shoot(tester, '14-payee');
  });

  testWidgets('capture : suivi indisponible, chauffeur accepté', (WidgetTester tester) async {
    final TrackingBackend backend = TrackingBackend()
      ..rideScript.addAll(<Object>[
        trackedRideJson(driver: driverJson(), vehicle: vehicleJson()),
        problem(503),
      ]);
    await pumpTracking(tester, backend: backend);
    await elapse(tester, pollInterval);
    expect(find.text(fr.trackingUnavailable), findsOneWidget);
    await _shoot(tester, '15-suivi-indisponible');
  });

  testWidgets('capture : course terminée en espèces, texte à 200 %', (WidgetTester tester) async {
    final TrackingBackend backend = TrackingBackend()
      ..rideScript.add(trackedRideJson(status: 'TERMINEE', method: 'CASH'));
    await pumpTracking(tester, backend: backend, textScale: 2);
    expect(find.text(fr.trackingCompletedTitle), findsOneWidget);
    await _shoot(tester, '16-terminee-especes-texte-200');
  });

  testWidgets('capture : terminée en espèces, texte à 200 %, défilée jusqu\'au bouton', (
    WidgetTester tester,
  ) async {
    final TrackingBackend backend = TrackingBackend()
      ..rideScript.add(trackedRideJson(status: 'TERMINEE', method: 'CASH'));
    await pumpTracking(tester, backend: backend, textScale: 2);
    await tester.ensureVisible(find.text(fr.trackingBackHome));
    await pumpFrames(tester);
    expect(find.text(fr.trackingBackHome), findsOneWidget);
    await _shoot(tester, '18-terminee-especes-texte-200-bas');
  });

  testWidgets('capture : dispatch opérateur, en ligne', (WidgetTester tester) async {
    final TrackingBackend backend = TrackingBackend()
      ..rideScript.add(trackedRideJson(status: 'DISPATCH_OPERATEUR'));
    await pumpTracking(tester, backend: backend);
    expect(find.text(fr.trackingOperatorDispatchTitle), findsOneWidget);
    await _shoot(tester, '01-dispatch-operateur-en-ligne', folder: _dispatchFolder);
  });

  testWidgets('capture : dispatch opérateur, hors réseau', (WidgetTester tester) async {
    final TrackingBackend backend = TrackingBackend()
      ..rideScript.addAll(<Object>[
        trackedRideJson(status: 'DISPATCH_OPERATEUR'),
        const NetworkUnavailable(NetworkFailure.unreachable),
      ]);
    await pumpTracking(tester, backend: backend);
    await elapse(tester, pollInterval);
    expect(find.text(fr.trackingOffline), findsOneWidget);
    expect(find.text(fr.trackingOperatorDispatchTitle), findsOneWidget);
    await _shoot(tester, '02-dispatch-operateur-hors-reseau', folder: _dispatchFolder);
  });

  testWidgets('capture : recherche (non-régression)', (WidgetTester tester) async {
    final TrackingBackend backend = TrackingBackend()
      ..rideScript.add(trackedRideJson(status: 'RECHERCHE'));
    await pumpTracking(tester, backend: backend);
    expect(find.text(fr.trackingSearchingTitle), findsOneWidget);
    await _shoot(tester, '03-recherche', folder: _dispatchFolder);
  });
}
