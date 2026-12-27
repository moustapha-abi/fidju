import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';
import 'package:passager/features/ride/departure/departure_map.dart';
import 'package:passager/features/ride/departure/departure_panel.dart';
import 'package:passager/features/ride/tracking/tracking_map.dart';

import '../departure/support.dart' show OpenedLinks;
import '../order/support.dart' show pumpFrames;
import 'position_support.dart';
import 'support.dart';

const List<String> _buttons = <String>['tracking-cancel-ride', 'tracking-alert'];

/// Chaque bouton du suivi se rejoint en défilant, et reste dans l'écran de 360 × 800 dp.
Future<void> expectButtonsReachable(WidgetTester tester) async {
  for (final String key in _buttons) {
    final Finder button = find.byKey(ValueKey<String>(key));
    expect(button, findsOneWidget, reason: key);
    await tester.ensureVisible(button);
    await pumpFrames(tester);
    final Rect rect = tester.getRect(button);
    expect(rect.left >= 0 && rect.right <= 360, isTrue, reason: '$key : largeur $rect');
    expect(rect.top >= 0 && rect.bottom <= 800, isTrue, reason: '$key : hauteur $rect');
    expect(button.hitTestable(), findsOneWidget, reason: key);
  }
  expect(find.byKey(const ValueKey<String>('tracking-steps')), findsOneWidget);
}

/// Riverpod relance un fournisseur en échec (nouvelles tentatives à délai croissant) avant de
/// le déclarer en erreur : la carte garde son fond tant que le style n'est pas définitivement refusé.
Future<void> waitForMapStyleFailure(WidgetTester tester) => elapse(tester, const Duration(seconds: 90));

void main() {
  setUpAll(DakarTime.ensureInitialized);

  for (final double scale in <double>[1, 2]) {
    final String zoom = '${(scale * 100).round()} %';

    testWidgets('sans position, texte à $zoom : étapes et boutons atteignables', (
      WidgetTester tester,
    ) async {
      final Rig rig = await pumpPosition(tester, textScale: scale);
      rig.$3.serverConnected();
      await pumpFrames(tester);

      expect(find.byKey(const ValueKey<String>('tracking-position-waiting')), findsOneWidget);
      expect(find.byKey(const ValueKey<String>('tracking-map-card')), findsNothing);
      await expectButtonsReachable(tester);
      await unmount(tester);
    });

    testWidgets('avec position, carte simulée, texte à $zoom : étapes et boutons atteignables', (
      WidgetTester tester,
    ) async {
      final Rig rig = await pumpPosition(tester, textScale: scale);
      rig.$3.serverConnected();
      await pumpFrames(tester);
      rig.$3.serverPosition(messageId: 'p-1');
      await pumpFrames(tester);

      expect(find.byKey(const ValueKey<String>('tracking-map-card')), findsOneWidget);
      await expectButtonsReachable(tester);
      await unmount(tester);
    });

    testWidgets('carte en échec (style illisible), texte à $zoom : message, étapes et boutons atteignables', (
      WidgetTester tester,
    ) async {
      final Rig rig = await pumpPosition(
        tester,
        textScale: scale,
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
      await waitForMapStyleFailure(tester);
      // L'attente a dépassé le délai de péremption : une nouvelle position remet le direct.
      rig.$3.serverPosition(messageId: 'p-2', recordedAt: '2026-12-18T10:41:20Z');
      await pumpFrames(tester);

      expect(find.text(fr.trackingMapUnavailable), findsOneWidget);
      expect(find.text(fr.trackingPositionAt('10:41')), findsOneWidget);
      await expectButtonsReachable(tester);
      await unmount(tester);
    });
  }

  testWidgets('carte qui charge encore : fond de carte, boutons atteignables', (
    WidgetTester tester,
  ) async {
    final Completer<String> never = Completer<String>();
    final Rig rig = await pumpPosition(
      tester,
      simulatedMap: false,
      overrides: <Override>[mapStyleProvider.overrideWith((Ref ref) => never.future)],
    );
    rig.$3.serverConnected();
    await pumpFrames(tester);
    rig.$3.serverPosition(messageId: 'p-1');
    await pumpFrames(tester);

    expect(find.byKey(const ValueKey<String>('tracking-map-card')), findsOneWidget);
    await expectButtonsReachable(tester);
    await unmount(tester);
  });

  testWidgets('équivalent texte de la carte pour le lecteur d\'écran', (WidgetTester tester) async {
    final SemanticsHandle semantics = tester.ensureSemantics();
    final Rig rig = await pumpConnected(tester);
    rig.$3.serverPosition(messageId: 'p-1');
    await pumpFrames(tester);

    expect(
      find.bySemanticsLabel(
        '${fr.trackingMapSemantics} ${fr.trackingMapSemanticsPickup('Marché Saint-Maur')} '
        '${fr.trackingPositionAt('10:41')}',
      ),
      findsOneWidget,
    );

    rig.$3.last.serverCloses();
    await pumpFrames(tester);

    expect(
      find.bySemanticsLabel(
        '${fr.trackingMapSemantics} ${fr.trackingMapSemanticsPickup('Marché Saint-Maur')} '
        '${fr.trackingPositionOldAt('10:41')}',
      ),
      findsOneWidget,
      reason: 'le direct coupé est dit aussi au lecteur d\'écran',
    );
    semantics.dispose();
    await unmount(tester);
  });

  testWidgets('en course : l\'équivalent texte cite la destination', (WidgetTester tester) async {
    final SemanticsHandle semantics = tester.ensureSemantics();
    final Rig rig = await pumpConnected(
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
    rig.$3.serverPosition(messageId: 'p-1');
    await pumpFrames(tester);

    expect(
      find.bySemanticsLabel(
        '${fr.trackingMapSemantics} ${fr.trackingMapSemanticsDropoff('Gare routière')} '
        '${fr.trackingPositionAt('10:41')}',
      ),
      findsOneWidget,
    );
    semantics.dispose();
    await unmount(tester);
  });

  testWidgets('attribution OpenStreetMap : zone de 48 dp au moins, ouvre la page des droits', (
    WidgetTester tester,
  ) async {
    final OpenedLinks links = OpenedLinks();
    final Rig rig = await pumpPosition(
      tester,
      overrides: <Override>[externalLinkOpenerProvider.overrideWithValue(links.open)],
    );
    rig.$3.serverConnected();
    await pumpFrames(tester);
    rig.$3.serverPosition(messageId: 'p-1');
    await pumpFrames(tester);

    final Finder attribution = find.byKey(const ValueKey<String>('map-attribution'));
    expect(attribution, findsOneWidget);
    expect(tester.getSize(attribution).height, greaterThanOrEqualTo(48));
    expect(find.text(fr.mapAttribution), findsOneWidget);

    await tester.tap(attribution);
    await pumpFrames(tester);

    expect(links.opened, <Uri>[MapConfig.copyrightUrl]);
    await unmount(tester);
  });

  testWidgets('la carte ne prend aucun geste : le glissement fait défiler la page', (
    WidgetTester tester,
  ) async {
    int captured = 0;
    final Rig rig = await pumpPosition(
      tester,
      textScale: 2,
      simulatedMap: false,
      overrides: <Override>[
        trackingMapBuilderProvider.overrideWithValue(
          (BuildContext context, TrackingMapParams params) => GestureDetector(
            behavior: HitTestBehavior.opaque,
            onVerticalDragUpdate: (DragUpdateDetails details) => captured++,
            child: const ColoredBox(
              key: ValueKey<String>('tracking-map-double'),
              color: mapBackgroundColor,
              child: SizedBox.expand(),
            ),
          ),
        ),
      ],
    );
    rig.$3.serverConnected();
    await pumpFrames(tester);
    rig.$3.serverPosition(messageId: 'p-1');
    await pumpFrames(tester);
    final Finder map = find.byKey(const ValueKey<String>('tracking-map-double'));
    final double before = tester.getTopLeft(map).dy;

    await tester.dragFrom(tester.getCenter(map), const Offset(0, -120));
    await pumpFrames(tester);

    expect(captured, 0);
    expect(tester.getTopLeft(map).dy, lessThan(before));
    expect(tester.getSize(map).height, trackingMapHeightFor(const TextScaler.linear(2)));
    expect(
      trackingMapHeightFor(const TextScaler.linear(2)),
      greaterThan(trackingMapHeightFor(TextScaler.noScaling)),
    );
    await unmount(tester);
  });
}
