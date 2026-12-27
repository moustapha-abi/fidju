import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';
import 'package:passager/features/alert/alert_queue.dart';
import 'package:passager/features/ride/departure/departure_map.dart';
import 'package:passager/features/ride/destination/landmark.dart';
import 'package:passager/features/ride/tracking/driver_position.dart';
import 'package:passager/features/ride/tracking/tracking_map.dart';

import '../../../support/capture_fonts.dart';
import '../../alert/alert_fakes.dart'
    show FakeAlertQueue, FakeNetworkStatus, pendingAlert, tapInDialog;
import '../destination/support.dart' show captureFrameKey;
import '../order/support.dart' show pumpFrames, rideId;
import 'position_support.dart';
import 'support.dart';

/// Captures du suivi avec la position du chauffeur (L1-RID-04, partie mobile passager 2),
/// golden tests au format de référence 360 × 800 dp.
///
/// **Le fond de carte n'est pas rendu** : la carte MapLibre est native et ne tourne pas dans un
/// test. La carte est remplacée par un schéma qui place le tricycle et le repère au même endroit
/// que la vraie carte (même cadrage `trackingFraming`, mêmes couleurs), sur le fond `--carte` de la
/// charte, sans tuiles. Tout le reste est l'écran réel : bandeau, ligne de position, étapes, boutons.
///
/// Sans option, chaque test vérifie seulement que l'état s'affiche sans erreur. Pour produire les
/// PNG de `docs/design/captures/` (vraies polices, vraies icônes) :
///
///     flutter test --dart-define=FIDJU_CAPTURE=true --update-goldens \
///       test/features/ride/tracking/driver_position_captures_test.dart
const bool _capture = bool.fromEnvironment('FIDJU_CAPTURE');
const String _folder =
    '../../../../../../docs/design/captures/2026-12-18-passager-position-chauffeur';

/// Tricycle proche du départ (environ 400 m), pour un cadrage lisible.
const Map<String, Object?> _nearPoint = <String, Object?>{'lat': 12.5760, 'lng': -16.2705};

Future<void> _shoot(WidgetTester tester, String name) async {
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
  await expectLater(find.byKey(captureFrameKey), matchesGoldenFile('$_folder/$name.png'));
}

/// Schéma de la carte : fond `--carte`, tricycle et repère aux positions de la vraie carte.
Widget _schematicMap(BuildContext context, TrackingMapParams params) => CustomPaint(
  key: const ValueKey<String>('tracking-map-double'),
  painter: _SchematicMapPainter(params, MediaQuery.textScalerOf(context)),
  child: const SizedBox.expand(),
);

class _SchematicMapPainter extends CustomPainter {
  _SchematicMapPainter(this.params, this.scaler);

  final TrackingMapParams params;
  final TextScaler scaler;

  @override
  void paint(Canvas canvas, Size size) {
    canvas.drawRect(Offset.zero & size, Paint()..color = mapBackgroundColor);
    final MapFraming framing = trackingFraming(params.driver, params.target, scaler: scaler);
    Offset at(GeoPoint point) => trackingMarkerOffset(framing, point, size);

    final GeoPoint? target = params.target;
    if (target != null) {
      final Offset center = at(target);
      canvas.drawCircle(
        center,
        9,
        Paint()..color = params.targetIsDestination ? FidjuColors.green : FidjuColors.black,
      );
      canvas.drawCircle(
        center,
        9,
        Paint()
          ..style = PaintingStyle.stroke
          ..strokeWidth = 3
          ..color = FidjuColors.white,
      );
    }
    final Offset driver = at(params.driver);
    canvas.drawCircle(
      driver,
      20,
      Paint()..color = params.live ? const Color(0x55F6C21C) : const Color(0x33B9BBB3),
    );
    canvas.drawCircle(
      driver,
      11,
      Paint()..color = params.live ? const Color(0xFFF6C21C) : const Color(0xFFB9BBB3),
    );
    canvas.drawCircle(
      driver,
      11,
      Paint()
        ..style = PaintingStyle.stroke
        ..strokeWidth = 3
        ..color = params.live ? const Color(0xFF141414) : const Color(0xFF5A5D55),
    );
  }

  @override
  bool shouldRepaint(_SchematicMapPainter oldDelegate) => oldDelegate.params != params;
}

Future<Rig> _pump(
  WidgetTester tester, {
  List<Object>? script,
  double textScale = 1,
  bool schematic = true,
  List<Override> overrides = const <Override>[],
}) async {
  final Rig rig = await pumpPosition(
    tester,
    script: script,
    textScale: textScale,
    simulatedMap: false,
    overrides: <Override>[
      if (schematic) trackingMapBuilderProvider.overrideWithValue(_schematicMap),
      ...overrides,
    ],
  );
  rig.$3.serverConnected();
  await pumpFrames(tester);
  return rig;
}

void main() {
  setUpAll(() async {
    await DakarTime.ensureInitialized();
    // Aussi sans capture : les mesures « visible sans défiler » demandent les vraies fontes.
    await loadCaptureFonts();
  });

  testWidgets('capture : chauffeur en route, temps d\'arrivée servi', (WidgetTester tester) async {
    final Rig rig = await _pump(tester);
    rig.$3.serverPosition(messageId: 'p-1', point: _nearPoint, pickupEtaSeconds: 185);
    await pumpFrames(tester);
    expect(bannerTitle(fr.trackingAcceptedEtaTitle(4)), findsOneWidget);
    await _shoot(tester, '01-acceptee-minutes');
    await unmount(tester);
  });

  testWidgets('capture : chauffeur en route, temps d\'arrivée non servi', (
    WidgetTester tester,
  ) async {
    final Rig rig = await _pump(tester);
    rig.$3.serverPosition(messageId: 'p-1', point: _nearPoint, pickupEtaSeconds: null);
    await pumpFrames(tester);
    expect(bannerTitle(fr.trackingAcceptedTitle), findsOneWidget);
    await _shoot(tester, '02-acceptee-sans-duree');
    await unmount(tester);
  });

  testWidgets('capture : direct coupé, dernière position connue présentée comme ancienne', (
    WidgetTester tester,
  ) async {
    final Rig rig = await _pump(tester);
    rig.$3.serverPosition(messageId: 'p-1', point: _nearPoint, pickupEtaSeconds: 185);
    await pumpFrames(tester);
    rig.$3.last.serverCloses();
    await pumpFrames(tester);
    expect(find.text(fr.trackingPositionOldAt('10:41')), findsOneWidget);
    await _shoot(tester, '03-direct-coupe-position-ancienne');
    await unmount(tester);
  });

  testWidgets('capture : aucune position reçue', (WidgetTester tester) async {
    await _pump(tester);
    expect(find.text(fr.trackingPositionWaiting), findsOneWidget);
    await _shoot(tester, '04-sans-position');
    await unmount(tester);
  });

  testWidgets('capture : sur place', (WidgetTester tester) async {
    final Rig rig = await _pump(
      tester,
      script: <Object>[
        trackedRideJson(
          status: 'SUR_PLACE',
          revision: 3,
          driver: driverJson(),
          vehicle: vehicleJson(),
        ),
      ],
    );
    rig.$3.serverPosition(
      messageId: 'p-1',
      point: <String, Object?>{'lat': 12.5799, 'lng': -16.2701},
      pickupEtaSeconds: null,
    );
    await pumpFrames(tester);
    expect(bannerTitle(fr.trackingArrivedTitle), findsOneWidget);
    await _shoot(tester, '05-sur-place');
    await unmount(tester);
  });

  testWidgets('capture : en course vers la destination', (WidgetTester tester) async {
    final Rig rig = await _pump(
      tester,
      script: <Object>[
        trackedRideJson(
          status: 'EN_COURSE',
          revision: 4,
          driver: driverJson(),
          vehicle: vehicleJson(),
        ),
      ],
    );
    rig.$3.serverPosition(
      messageId: 'p-1',
      point: <String, Object?>{'lat': 12.5850, 'lng': -16.2650},
      pickupEtaSeconds: null,
    );
    await pumpFrames(tester);
    expect(bannerTitle(fr.trackingInProgressToTitle('Gare routière')), findsOneWidget);
    await _shoot(tester, '06-en-course');
    await unmount(tester);
  });

  testWidgets('capture : carte en échec, le suivi continue', (WidgetTester tester) async {
    final Rig rig = await pumpPosition(
      tester,
      simulatedMap: false,
      overrides: <Override>[
        mapStyleProvider.overrideWith((Ref ref) async {
          throw const FormatException('style illisible');
        }),
      ],
    );
    rig.$3.serverConnected();
    await pumpFrames(tester);
    rig.$3.serverPosition(messageId: 'p-1', point: _nearPoint, pickupEtaSeconds: 185);
    await pumpFrames(tester);
    // Riverpod relance un fournisseur en échec avant de le déclarer en erreur.
    await elapse(tester, const Duration(seconds: 90));
    // L'attente a dépassé le délai de péremption : une nouvelle position remet le direct.
    rig.$3.serverPosition(
      messageId: 'p-2',
      recordedAt: '2026-12-18T10:41:20Z',
      point: _nearPoint,
      pickupEtaSeconds: 185,
    );
    await pumpFrames(tester);
    expect(find.text(fr.trackingMapUnavailable), findsOneWidget);
    await _shoot(tester, '07-carte-en-echec');
    await unmount(tester);
  });

  testWidgets('capture : texte à 200 %, en haut', (WidgetTester tester) async {
    final Rig rig = await _pump(tester, textScale: 2);
    rig.$3.serverPosition(messageId: 'p-1', point: _nearPoint, pickupEtaSeconds: 185);
    await pumpFrames(tester);
    expect(bannerTitle(fr.trackingAcceptedEtaTitle(4)), findsOneWidget);
    await _shoot(tester, '08-texte-200-haut');
    await unmount(tester);
  });

  testWidgets('capture : texte à 200 %, défilé jusqu\'aux boutons Annuler et Alerte', (
    WidgetTester tester,
  ) async {
    final Rig rig = await _pump(tester, textScale: 2);
    rig.$3.serverPosition(messageId: 'p-1', point: _nearPoint, pickupEtaSeconds: 185);
    await pumpFrames(tester);
    await tester.drag(find.byType(SingleChildScrollView).first, const Offset(0, -2000));
    await pumpFrames(tester);
    final Rect alert = tester.getRect(find.byKey(const ValueKey<String>('tracking-alert')));
    final Rect cancel = tester.getRect(find.byKey(const ValueKey<String>('tracking-cancel-ride')));
    expect(alert.top >= 0 && alert.bottom <= 800, isTrue);
    expect(cancel.top >= 0 && cancel.bottom <= 800, isTrue);
    await _shoot(tester, '09-texte-200-bas');
    await unmount(tester);
  });

  testWidgets('capture : app inactive, ni carte ni position (aperçu des apps récentes)', (
    WidgetTester tester,
  ) async {
    final Rig rig = await _pump(tester);
    rig.$3.serverPosition(messageId: 'p-1', point: _nearPoint, pickupEtaSeconds: 185);
    await pumpFrames(tester);
    await sendLifecycle(tester, AppLifecycleState.inactive);
    expect(find.byKey(const ValueKey<String>('tracking-map-card')), findsNothing);
    await _shoot(tester, '10-inactive-sans-carte');
    await unmount(tester);
  });

  testWidgets('capture : position plus demandée après les refus du direct', (
    WidgetTester tester,
  ) async {
    final Rig rig = await _pump(tester);
    for (int attempt = 1; attempt <= 3; attempt++) {
      rig.$3.serverError('FORBIDDEN');
      await pumpFrames(tester);
      await reconnect(tester, rig.$3, seconds: 1 << attempt);
    }
    expect(find.text(fr.trackingPositionUnavailable), findsOneWidget);
    await _shoot(tester, '11-position-indisponible');
    await unmount(tester);
  });

  for (final (double scale, String name) in <(double, String)>[
    (1, '12-sans-position-depuis-60-s'),
    (2, '13-sans-position-depuis-60-s-texte-200'),
  ]) {
    testWidgets('capture : aucune nouvelle position depuis 60 s, texte à ${(scale * 100).round()} %', (
      WidgetTester tester,
    ) async {
      final Rig rig = await _pump(tester, textScale: scale);
      rig.$3.serverPosition(messageId: 'p-1', point: _nearPoint, pickupEtaSeconds: 185);
      await pumpFrames(tester);
      await elapse(tester, driverPositionStaleDelay);
      expect(find.text(fr.trackingPositionStaleAt('10:41')), findsOneWidget);
      expect(bannerTitle(fr.trackingAcceptedTitle), findsOneWidget);
      await _shoot(tester, name);
      await unmount(tester);
    });
  }

  for (final (double scale, String name) in <(double, String)>[
    (1, '14-alerte-en-attente-et-carte'),
    (2, '15-alerte-en-attente-et-carte-texte-200'),
  ]) {
    testWidgets('capture : alerte en attente et carte, texte à ${(scale * 100).round()} %', (
      WidgetTester tester,
    ) async {
      final FakeAlertQueue queue = FakeAlertQueue()
        ..setPending(<PendingAlert>[pendingAlert(rideId)]);
      final Rig rig = await _pump(
        tester,
        textScale: scale,
        overrides: <Override>[
          alertQueueProvider.overrideWithValue(queue),
          networkStatusProvider.overrideWithValue(FakeNetworkStatus()),
        ],
      );
      rig.$3.serverPosition(messageId: 'p-1', point: _nearPoint, pickupEtaSeconds: 185);
      await pumpFrames(tester);

      const ValueKey<String> noticeKey = ValueKey<String>('alert-notice');
      final Finder notice = find.byKey(noticeKey);
      final Finder card = find.byKey(const ValueKey<String>('tracking-map-card'));
      final Finder alert = find.byKey(const ValueKey<String>('tracking-alert'));
      expect(bannerTitle(fr.trackingAcceptedEtaTitle(4)), findsOneWidget);
      expect(find.text(fr.alertQueuedTitle), findsOneWidget);
      expect(card, findsOneWidget);
      // « Alerte » est entier à l'écran et touchable, sans défiler, aux deux tailles.
      expect(alert.hitTestable(), findsOneWidget);
      final Rect button = tester.getRect(alert);
      expect(button.top >= 0 && button.bottom <= 800, isTrue, reason: '$button');
      expect(button.left >= 0 && button.right <= 360, isTrue, reason: '$button');
      if (scale == 1) {
        final Rect view = tester.getRect(find.byKey(const ValueKey<String>('tracking-content')));
        for (final Finder finder in <Finder>[notice, card]) {
          final Rect rect = tester.getRect(finder);
          expect(rect.top >= view.top && rect.bottom <= view.bottom, isTrue, reason: '$rect');
        }
      }
      await _shoot(tester, name);

      // Le bouton épinglé ouvre la fenêtre ; refermée, le bandeau et le bouton reviennent.
      await tester.tap(alert);
      await pumpFrames(tester);
      expect(find.byKey(const ValueKey<String>('alert-dialog')), findsOneWidget);
      await tapInDialog(tester, 'alert-cancel');
      expect(notice, findsOneWidget);
      expect(alert.hitTestable(), findsOneWidget);
      expect(tester.takeException(), isNull);
      await unmount(tester);
    });
  }
}
