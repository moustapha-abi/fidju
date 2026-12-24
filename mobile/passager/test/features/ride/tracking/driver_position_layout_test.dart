import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';
import 'package:passager/features/ride/departure/departure_map.dart';
import 'package:passager/features/ride/tracking/driver_position.dart';
import 'package:passager/features/ride/tracking/tracking_map.dart';

import '../../../support/capture_fonts.dart';
import '../order/support.dart' show pumpFrames;
import 'position_support.dart';
import 'support.dart';

/// Écran de référence : 360 × 800 dp, texte à 100 %. Aucun défilement permis.
const Rect _screen = Rect.fromLTWH(0, 0, 360, 800);

const ValueKey<String> _alert = ValueKey<String>('tracking-alert');
const ValueKey<String> _cancel = ValueKey<String>('tracking-cancel-ride');
const ValueKey<String> _card = ValueKey<String>('tracking-map-card');
const ValueKey<String> _label = ValueKey<String>('tracking-map-label');
const ValueKey<String> _line = ValueKey<String>('tracking-position-line');
const ValueKey<String> _attribution = ValueKey<String>('map-attribution');

Map<String, Object?> _ride(String status, int revision) => trackedRideJson(
  status: status,
  revision: revision,
  driver: driverJson(),
  vehicle: vehicleJson(),
);

/// Un état du suivi : de quoi le monter, et si le lien « Annuler » y est offert.
class _Scenario {
  const _Scenario(this.name, this.setup, {this.cancelOffered = true});

  final String name;
  final Future<Rig> Function(WidgetTester tester) setup;
  final bool cancelOffered;
}

Future<Rig> _withPosition(
  WidgetTester tester, {
  String status = 'ACCEPTEE',
  Object? eta = 125,
}) async {
  final Rig rig = await pumpPosition(
    tester,
    script: <Object>[
      status == 'ACCEPTEE' ? acceptedRide() : _ride(status, status == 'SUR_PLACE' ? 3 : 4),
    ],
  );
  rig.$3.serverConnected();
  await pumpFrames(tester);
  rig.$3.serverPosition(messageId: 'p-1', pickupEtaSeconds: eta);
  await pumpFrames(tester);
  return rig;
}

final List<_Scenario> _scenarios = <_Scenario>[
  _Scenario('chauffeur en route, durée servie (titre sur deux lignes)', _withPosition),
  _Scenario(
    'chauffeur en route, durée non servie',
    (WidgetTester tester) => _withPosition(tester, eta: null),
  ),
  _Scenario('direct coupé, position ancienne (texte plus long)', (WidgetTester tester) async {
    final Rig rig = await _withPosition(tester);
    rig.$3.last.serverCloses();
    await pumpFrames(tester);
    return rig;
  }),
  _Scenario('sans nouvelle position depuis 60 s', (WidgetTester tester) async {
    final Rig rig = await _withPosition(tester);
    await elapse(tester, driverPositionStaleDelay);
    expect(find.text(fr.trackingPositionStaleAt('10:41')), findsOneWidget);
    return rig;
  }),
  _Scenario(
    'sur place',
    (WidgetTester tester) => _withPosition(tester, status: 'SUR_PLACE', eta: null),
  ),
  _Scenario(
    'en course',
    (WidgetTester tester) => _withPosition(tester, status: 'EN_COURSE', eta: null),
    cancelOffered: false,
  ),
  _Scenario('carte en échec', (WidgetTester tester) async {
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
    rig.$3.serverPosition(messageId: 'p-1');
    await pumpFrames(tester);
    await elapse(tester, const Duration(seconds: 90));
    // L'attente a dépassé le délai de péremption : une nouvelle position remet le direct.
    rig.$3.serverPosition(messageId: 'p-2', recordedAt: '2026-12-18T10:41:20Z');
    await pumpFrames(tester);
    expect(find.text(fr.trackingMapUnavailable), findsOneWidget);
    return rig;
  }),
  _Scenario('aucune position', (WidgetTester tester) async {
    final Rig rig = await pumpPosition(tester);
    rig.$3.serverConnected();
    await pumpFrames(tester);
    return rig;
  }),
];

void main() {
  setUpAll(() async {
    await DakarTime.ensureInitialized();
    // Vraies fontes : avec la police de test (Ahem) les textes sont bien plus larges et le
    // résultat ne dit rien de l'écran réel.
    await loadCaptureFonts();
  });

  group('boutons visibles sans défiler, 360 × 800 dp, texte à 100 %', () {
    for (final _Scenario scenario in _scenarios) {
      testWidgets(scenario.name, (WidgetTester tester) async {
        await scenario.setup(tester);

        final Finder alert = find.byKey(_alert);
        expect(alert, findsOneWidget);
        final Rect rect = tester.getRect(alert);
        expect(
          _screen.contains(rect.topLeft) && _screen.contains(rect.bottomRight - const Offset(0.01, 0.01)),
          isTrue,
          reason: 'le bouton « Alerte » est entier dans l\'écran : $rect',
        );
        expect(alert.hitTestable(), findsOneWidget);
        if (scenario.cancelOffered) {
          final Rect cancel = tester.getRect(find.byKey(_cancel));
          expect(
            _screen.contains(cancel.topLeft) &&
                _screen.contains(cancel.bottomRight - const Offset(0.01, 0.01)),
            isTrue,
            reason: 'le lien « Annuler » est entier dans l\'écran : $cancel',
          );
        }
        await unmount(tester);
      });
    }
  });

  group('bandeau réseau : « Alerte » visible sans défiler, 360 × 800 dp, texte à 100 %', () {
    for (final bool withPosition in <bool>[true, false]) {
      testWidgets(withPosition ? 'avec la carte' : 'sans position', (WidgetTester tester) async {
        final Rig rig;
        if (withPosition) {
          rig = await _withPosition(tester);
        } else {
          rig = await pumpPosition(tester);
          rig.$3.serverConnected();
          await pumpFrames(tester);
        }
        // Direct coupé, puis relecture sans réseau : le bandeau s'affiche.
        rig.$2.rideScript
          ..clear()
          ..add(const NetworkUnavailable(NetworkFailure.unreachable));
        rig.$3.last.serverCloses();
        await pumpFrames(tester);
        await elapse(tester, pollInterval);

        expect(find.byKey(const ValueKey<String>('tracking-offline')), findsOneWidget);
        expect(find.byKey(_card), withPosition ? findsOneWidget : findsNothing);
        final Finder alert = find.byKey(_alert);
        expect(alert.hitTestable(), findsOneWidget);
        final Rect rect = tester.getRect(alert);
        expect(
          _screen.contains(rect.topLeft) &&
              _screen.contains(rect.bottomRight - const Offset(0.01, 0.01)),
          isTrue,
          reason: 'le bouton « Alerte » est entier dans l\'écran : $rect',
        );
        expect(tester.takeException(), isNull);
        await unmount(tester);
      });
    }
  });

  group('légende des repères', () {
    Future<void> expectLabel(
      WidgetTester tester, {
      required String status,
      required String text,
      required Color color,
    }) async {
      final Rig rig = await _withPosition(tester, status: status, eta: null);
      final Finder label = find.text(text);
      expect(label, findsOneWidget);
      final TextStyle style = tester.widget<Text>(label).style!;
      expect(style.fontSize, greaterThanOrEqualTo(14));
      expect(style.color, color);

      // Elle ne recouvre ni le tricycle, ni le repère, ni la ligne de position, ni l'attribution.
      final Rect card = tester.getRect(find.byKey(_card));
      final Rect map = Rect.fromLTWH(
        card.left,
        card.top,
        card.width,
        trackingMapHeightFor(TextScaler.noScaling),
      );
      final Rect chip = tester.getRect(find.byKey(_label));
      expect(map.inflate(0.01).contains(chip.topLeft), isTrue, reason: 'dans la carte : $chip');
      expect(map.inflate(0.01).contains(chip.bottomRight), isTrue, reason: 'dans la carte : $chip');
      final Rect line = tester.getRect(find.byKey(_line));
      final Rect attribution = tester.getRect(find.byKey(_attribution));
      expect(chip.overlaps(line), isFalse, reason: 'ligne de position');
      expect(chip.overlaps(attribution), isFalse, reason: 'attribution');
      final TrackingMapParams params = rig.$4.last;
      final MapFraming framing = trackingFraming(params.driver, params.target);
      final Offset car = card.topLeft + trackingMarkerOffset(framing, params.driver, map.size);
      final Offset pin = card.topLeft + trackingMarkerOffset(framing, params.target!, map.size);
      expect(chip.overlaps(Rect.fromCircle(center: car, radius: 20)), isFalse, reason: 'tricycle');
      expect(chip.overlaps(Rect.fromCircle(center: pin, radius: 12)), isFalse, reason: 'repère');
      expect(line.overlaps(Rect.fromCircle(center: car, radius: 20)), isFalse);
      expect(line.overlaps(Rect.fromCircle(center: pin, radius: 12)), isFalse);
      expect(attribution.overlaps(Rect.fromCircle(center: car, radius: 20)), isFalse);
      expect(attribution.overlaps(Rect.fromCircle(center: pin, radius: 12)), isFalse);
      await unmount(tester);
    }

    testWidgets('« Départ », en noir, avant la prise en charge', (WidgetTester tester) async {
      await expectLabel(
        tester,
        status: 'ACCEPTEE',
        text: fr.trackingMapLabelPickup,
        color: FidjuColors.black,
      );
    });

    testWidgets('« Départ », en noir, sur place', (WidgetTester tester) async {
      await expectLabel(
        tester,
        status: 'SUR_PLACE',
        text: fr.trackingMapLabelPickup,
        color: FidjuColors.black,
      );
    });

    testWidgets('« Destination », en vert, en course', (WidgetTester tester) async {
      await expectLabel(
        tester,
        status: 'EN_COURSE',
        text: fr.trackingMapLabelDropoff,
        color: FidjuColors.green,
      );
    });

    testWidgets('aucune légende quand la carte ne s\'affiche pas', (WidgetTester tester) async {
      await _scenarios.firstWhere((_Scenario s) => s.name == 'carte en échec').setup(tester);

      expect(find.byKey(_label), findsNothing);
      expect(find.text(fr.trackingMapLabelPickup), findsNothing);
      await unmount(tester);
    });

    testWidgets('texte à 200 % : la ligne passe sous la carte, la légende reste lisible', (
      WidgetTester tester,
    ) async {
      final Rig rig = await pumpPosition(tester, textScale: 2);
      rig.$3.serverConnected();
      await pumpFrames(tester);
      rig.$3.serverPosition(messageId: 'p-1');
      await pumpFrames(tester);

      final Rect card = tester.getRect(find.byKey(_card));
      final Rect line = tester.getRect(find.byKey(_line));
      expect(line.top, greaterThanOrEqualTo(card.top + trackingMapHeightFor(const TextScaler.linear(2)) - 0.01));
      final TextStyle style = tester.widget<Text>(find.text(fr.trackingMapLabelPickup)).style!;
      expect(style.fontSize, greaterThanOrEqualTo(14));
      await unmount(tester);
    });
  });

  group('app qui quitte le premier plan (inactive)', () {
    testWidgets('carte, position et durée sortent de l\'écran ; le direct continue ; retour en resumed', (
      WidgetTester tester,
    ) async {
      final Rig rig = await _withPosition(tester);
      final ProviderContainer container = rig.$1;
      expect(find.byKey(_card), findsOneWidget);
      expect(bannerTitle(fr.trackingAcceptedEtaTitle(3)), findsOneWidget);

      await sendLifecycle(tester, AppLifecycleState.inactive);

      expect(find.byKey(_card), findsNothing);
      expect(find.byKey(const ValueKey<String>('tracking-map-double')), findsNothing);
      expect(find.byKey(_line), findsNothing);
      expect(find.byKey(const ValueKey<String>('tracking-position-waiting')), findsNothing);
      expect(find.byKey(const ValueKey<String>('tracking-map-placeholder')), findsOneWidget);
      expect(find.text(fr.trackingPositionAt('10:41')), findsNothing);
      expect(minutesTexts(), findsNothing);
      expect(bannerTitle(fr.trackingAcceptedTitle), findsOneWidget);
      // Une simple perte de focus (volet de notifications) ne coupe pas le direct.
      expect(rig.$3.unsubscribedIds, isEmpty);
      expect(rig.$3.client.status, StompStatus.connected);
      expect(trackingState(container).positionLive, isTrue);

      await sendLifecycle(tester, AppLifecycleState.resumed);

      expect(find.byKey(_card), findsOneWidget);
      expect(find.text(fr.trackingPositionAt('10:41')), findsOneWidget);
      expect(bannerTitle(fr.trackingAcceptedEtaTitle(3)), findsOneWidget);
      await unmount(tester);
    });

    for (final double scale in <double>[1, 2]) {
      testWidgets('les boutons ne bougent pas en resumed, inactive, resumed (texte à ${(scale * 100).round()} %)', (
        WidgetTester tester,
      ) async {
        // Durée servie : le titre du bandeau est sur deux lignes à 100 %.
        final Rig rig = await pumpPosition(tester, textScale: scale);
        rig.$3.serverConnected();
        await pumpFrames(tester);
        rig.$3.serverPosition(messageId: 'p-1', pickupEtaSeconds: 125);
        await pumpFrames(tester);
        expect(bannerTitle(fr.trackingAcceptedEtaTitle(3)), findsOneWidget);

        Map<String, Rect> rects() => <String, Rect>{
          'alerte': tester.getRect(find.byKey(_alert)),
          'annuler': tester.getRect(find.byKey(_cancel)),
          'bandeau': tester.getRect(find.byKey(trackingTitleKey)),
          'étapes': tester.getRect(find.byKey(const ValueKey<String>('tracking-steps'))),
        };
        void expectSame(Map<String, Rect> expected, Map<String, Rect> actual, String when) {
          for (final String name in expected.keys) {
            final Rect a = expected[name]!;
            final Rect b = actual[name]!;
            expect(b.left, closeTo(a.left, 0.5), reason: '$name $when');
            expect(b.top, closeTo(a.top, 0.5), reason: '$name $when : $a puis $b');
            expect(b.width, closeTo(a.width, 0.5), reason: '$name $when');
            expect(b.height, closeTo(a.height, 0.5), reason: '$name $when : $a puis $b');
          }
        }

        final Map<String, Rect> before = rects();
        await sendLifecycle(tester, AppLifecycleState.inactive);
        expect(find.byKey(_card), findsNothing);
        expect(find.byKey(const ValueKey<String>('tracking-map-placeholder')), findsOneWidget);
        expect(minutesTexts(), findsNothing);
        expect(find.text(fr.trackingPositionAt('10:41')), findsNothing);
        expectSame(before, rects(), 'en inactive');

        await sendLifecycle(tester, AppLifecycleState.resumed);
        expect(find.byKey(_card), findsOneWidget);
        expectSame(before, rects(), 'au retour en resumed');
        await unmount(tester);
      });
    }
  });
}
