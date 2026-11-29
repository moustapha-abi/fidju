import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:passager/features/ride/departure/departure_panel.dart';
import 'package:passager/features/ride/departure/departure_state.dart';
import 'package:passager/features/ride/destination/destination_providers.dart';
import 'package:passager/features/ride/destination/landmark.dart';
import 'package:passager/l10n/generated/app_localizations.dart';

import '../destination/support.dart';
import 'support.dart';

final AppLocalizations fr = lookupAppLocalizations(const Locale('fr'));
const GeoPoint phonePoint = GeoPoint(lat: 12.58, lng: -16.27);

Finder byKey(String key) => find.byKey(ValueKey<String>(key));

Finder tile(String id) => byKey(id);

/// Texte accessible posé par un widget `Semantics` (étiquette exacte).
Finder semanticsLabel(String label) =>
    find.byWidgetPredicate((Widget w) => w is Semantics && w.properties.label == label);

Future<ProviderContainer> pump(
  WidgetTester tester, {
  FakeLocationReader? reader,
  MapDouble? map,
  OpenedLinks? links,
  double textScale = 1,
  bool settle = true,
}) => pumpDestination(
  tester,
  overrides: overridesFor(
    clientReturning(sampleLandmarks),
    reader: reader,
    map: map,
    links: links,
  ),
  height: 2400,
  textScale: textScale,
  settle: settle,
);

void main() {
  group('carte', () {
    testWidgets('la carte, le viseur et l\'attribution OpenStreetMap sont affichés', (
      WidgetTester tester,
    ) async {
      final MapDouble map = MapDouble();
      await pump(tester, map: map);

      expect(byKey('map-double'), findsOneWidget);
      expect(byKey('departure-crosshair'), findsOneWidget);
      expect(find.text(fr.departureSectionLabel), findsWidgets, reason: 'le viseur est doublé d\'un libellé');
      expect(find.text(fr.mapAttribution), findsOneWidget);
      expect(fr.mapAttribution, '© les contributeurs d\'OpenStreetMap');
      expect(find.text(fr.destinationTitle), findsOneWidget);
    });

    testWidgets('sans position, la carte s\'ouvre sur le centre-ville de Ziguinchor', (
      WidgetTester tester,
    ) async {
      final MapDouble map = MapDouble();
      await pump(tester, map: map, reader: FakeLocationReader(access: LocationAccess.deniedForever));

      expect(map.params!.initialCenter, ziguinchorCenter);
      expect(map.params!.initialZoom, cityZoom);
      expect(map.params!.userPosition, isNull);
      expect(map.params!.target, isNull);
    });

    testWidgets('position lue : point du passager et recentrage demandés à la carte', (
      WidgetTester tester,
    ) async {
      final MapDouble map = MapDouble();
      await pump(tester, map: map);

      expect(map.params!.userPosition, phonePoint);
      expect(map.params!.target!.point, phonePoint);
      expect(map.params!.target!.zoom, positionZoom);
    });

    testWidgets('l\'attribution ouvre la page des droits dans le navigateur', (WidgetTester tester) async {
      final OpenedLinks links = OpenedLinks();
      await pump(tester, links: links);

      await tester.tap(byKey('map-attribution'));
      await tester.pump();

      expect(links.opened, hasLength(1));
      expect(links.opened.single.toString(), 'https://www.openstreetmap.org/copyright');
    });

    testWidgets('navigateur indisponible : message en clair', (WidgetTester tester) async {
      final OpenedLinks links = OpenedLinks()..succeed = false;
      await pump(tester, links: links);

      await tester.tap(byKey('map-attribution'));
      await tester.pump();

      expect(find.text(fr.mapAttributionOpenError), findsOneWidget);
    });
  });

  group('départ à la position du téléphone', () {
    testWidgets('autorisation déjà accordée : le départ est la position, sans question', (
      WidgetTester tester,
    ) async {
      final FakeLocationReader reader = FakeLocationReader();
      final ProviderContainer container = await pump(tester, reader: reader);

      expect(find.text(fr.departureFromPhone), findsOneWidget);
      expect(byKey('departure-consent'), findsNothing);
      expect(container.read(departurePointProvider), phonePoint);
      expect(reader.requests, 0);
      expect(find.text(fr.departureApproximate), findsNothing);
    });

    testWidgets('position approximative : indication pour ajuster le départ', (WidgetTester tester) async {
      await pump(
        tester,
        reader: FakeLocationReader(
          fix: const LocationFix(latitude: 12.58, longitude: -16.27, approximate: true),
        ),
      );

      expect(find.text(fr.departureApproximate), findsOneWidget);
    });

    testWidgets('lecture en cours : libellé dans le volet seulement, bouton de hauteur stable', (
      WidgetTester tester,
    ) async {
      final FakeLocationReader reader = FakeLocationReader()..pendingRead = Completer<LocationFix>();
      await pump(tester, reader: reader, settle: false);
      await tester.pump();
      await tester.pump();

      // La phrase n'est plus posée sur la carte : seule la ligne « Départ » du volet la porte.
      expect(find.text(fr.departureReading), findsOneWidget);
      expect(
        find.descendant(of: byKey('departure-line'), matching: find.text(fr.departureReading)),
        findsOneWidget,
      );
      final double readingHeight = tester.getSize(byKey('departure-my-position')).height;
      final int readsBefore = reader.reads;
      await tester.tap(byKey('departure-my-position'));
      await tester.pump();
      expect(reader.reads, readsBefore, reason: 'appui sans effet pendant la lecture');

      reader.pendingRead!.complete(sampleFix);
      await tester.pumpAndSettle();
      expect(find.text(fr.departureFromPhone), findsOneWidget);
      expect(tester.getSize(byKey('departure-my-position')).height, readingHeight);
    });

    testWidgets('volet : coins du haut à 28 dp, qui recouvre la carte de 28 dp', (
      WidgetTester tester,
    ) async {
      await pump(tester);

      final DecoratedBox sheet = tester.widget<DecoratedBox>(byKey('destination-sheet'));
      final BoxDecoration decoration = sheet.decoration as BoxDecoration;
      expect(
        decoration.borderRadius,
        const BorderRadius.vertical(top: Radius.circular(FidjuRadii.bottomSheet)),
      );
      expect(FidjuRadii.bottomSheet, 28);
      expect(decoration.color, FidjuColors.white);
      final Rect panel = tester.getRect(find.byType(DepartureMapPanel));
      expect(tester.getRect(byKey('destination-sheet')).top, panel.bottom - 28);
    });

    testWidgets('viseur centré sur la zone visible : le point lu est celui qui est affiché', (
      WidgetTester tester,
    ) async {
      await pump(tester);

      final Rect panel = tester.getRect(find.byType(DepartureMapPanel));
      final Rect sheet = tester.getRect(byKey('destination-sheet'));
      final Rect mapArea = tester.getRect(byKey('departure-map-area'));
      final Rect crosshair = tester.getRect(byKey('departure-crosshair'));
      final double visibleCenter = (panel.top + sheet.top) / 2;
      // La pointe du viseur (bas de la colonne) est au centre de la carte et de la zone visible.
      expect(crosshair.bottom, closeTo(visibleCenter, 0.5));
      expect(mapArea.center.dy, closeTo(visibleCenter, 0.5));
      // Boutons et attribution restent au-dessus du volet.
      expect(tester.getRect(byKey('departure-my-position')).bottom, lessThanOrEqualTo(sheet.top));
      expect(tester.getRect(byKey('map-attribution')).bottom, lessThanOrEqualTo(sheet.top));
    });

    testWidgets('« Ma position » relit la position et reprend le départ', (WidgetTester tester) async {
      final FakeLocationReader reader = FakeLocationReader();
      final MapDouble map = MapDouble();
      final ProviderContainer container = await pump(tester, reader: reader, map: map);
      map.settle(12.55, -16.30, byUser: true);
      await tester.pump();
      expect(find.text(fr.departureFromMap), findsOneWidget);

      await tester.tap(byKey('departure-my-position'));
      await tester.pumpAndSettle();

      expect(reader.reads, 2);
      expect(find.text(fr.departureFromPhone), findsOneWidget);
      expect(container.read(departurePointProvider), phonePoint);
    });
  });

  group('explication avant l\'autorisation du système', () {
    testWidgets('texte en français, avant toute demande au système', (WidgetTester tester) async {
      final FakeLocationReader reader = FakeLocationReader(access: LocationAccess.notGranted);
      await pump(tester, reader: reader);

      expect(byKey('departure-consent'), findsOneWidget);
      expect(
        find.text(
          'FIDJU utilise votre position pour proposer votre point de départ et calculer le prix de votre course.',
        ),
        findsOneWidget,
      );
      expect(fr.departureConsentTitle, 'Utiliser votre position ?');
      expect(reader.requests, 0);
      expect(reader.reads, 0);
    });

    testWidgets('« Utiliser ma position » : demande au système, puis départ à la position', (
      WidgetTester tester,
    ) async {
      final FakeLocationReader reader = FakeLocationReader(
        access: LocationAccess.notGranted,
        accessAfterRequest: LocationAccess.granted,
      );
      final ProviderContainer container = await pump(tester, reader: reader);

      await tester.tap(byKey('departure-consent-accept'));
      await tester.pumpAndSettle();

      expect(reader.requests, 1);
      expect(byKey('departure-consent'), findsNothing);
      expect(find.text(fr.departureFromPhone), findsOneWidget);
      expect(container.read(departurePointProvider), phonePoint);
    });

    testWidgets('« Placer le départ moi-même » : message, aucune demande, départ à placer', (
      WidgetTester tester,
    ) async {
      final FakeLocationReader reader = FakeLocationReader(access: LocationAccess.notGranted);
      final MapDouble map = MapDouble();
      final ProviderContainer container = await pump(tester, reader: reader, map: map);

      await tester.tap(byKey('departure-consent-decline'));
      await tester.pumpAndSettle();

      expect(reader.requests, 0);
      expect(find.text(fr.departureDeniedMessage), findsOneWidget);
      expect(find.text(fr.departureUnset), findsOneWidget);
      expect(container.read(departurePointProvider), isNull);

      map.settle(12.575, -16.265, byUser: false);
      await tester.tap(byKey('departure-confirm'));
      await tester.pumpAndSettle();

      expect(find.text(fr.departureFromMap), findsOneWidget);
      expect(container.read(departurePointProvider), const GeoPoint(lat: 12.575, lng: -16.265));
      expect(byKey('departure-confirm'), findsNothing);
    });

    testWidgets('le système refuse : message clair, la carte reste sur la ville', (
      WidgetTester tester,
    ) async {
      final FakeLocationReader reader = FakeLocationReader(access: LocationAccess.notGranted);
      final MapDouble map = MapDouble();
      await pump(tester, reader: reader, map: map);

      await tester.tap(byKey('departure-consent-accept'));
      await tester.pumpAndSettle();

      expect(reader.requests, 1);
      expect(find.text(fr.departureDeniedMessage), findsOneWidget);
      expect(map.params!.target, isNull);
      expect(map.params!.userPosition, isNull);
    });
  });

  group('refus, localisation coupée, lecture impossible', () {
    testWidgets('autorisation bloquée : message et accès aux réglages', (WidgetTester tester) async {
      final FakeLocationReader reader = FakeLocationReader(access: LocationAccess.deniedForever);
      await pump(tester, reader: reader);

      expect(find.text(fr.departureBlockedMessage), findsOneWidget);
      expect(find.text(fr.departureUnset), findsOneWidget);
      expect(byKey('departure-confirm'), findsOneWidget);

      await tester.tap(find.text(fr.departureOpenSettings));
      await tester.pump();
      expect(reader.appSettingsOpened, 1);
    });

    testWidgets('localisation coupée : message et accès aux réglages de localisation', (
      WidgetTester tester,
    ) async {
      final FakeLocationReader reader = FakeLocationReader(failure: LocationFailure.serviceDisabled);
      await pump(tester, reader: reader);

      expect(find.text(fr.departureServiceOffMessage), findsOneWidget);
      await tester.tap(find.text(fr.departureOpenLocationSettings));
      await tester.pump();
      expect(reader.locationSettingsOpened, 1);
    });

    testWidgets('délai dépassé : message clair, le passager place le départ', (WidgetTester tester) async {
      final MapDouble map = MapDouble();
      final ProviderContainer container = await pump(
        tester,
        reader: FakeLocationReader(failure: LocationFailure.timeout),
        map: map,
      );

      expect(find.text(fr.departureFailedMessage), findsOneWidget);
      map.settle(12.56, -16.28, byUser: true);
      await tester.pump();
      expect(find.text(fr.departureFromMap), findsOneWidget);
      expect(container.read(departurePointProvider), const GeoPoint(lat: 12.56, lng: -16.28));
    });

    test('textes avec espaces insécables et guillemets français', () {
      expect(fr.departureDeniedMessage, contains('« Ma position »'));
      expect(fr.departureFailedMessage, contains('« Ma position »'));
    });
  });

  group('départ gardé pour l\'écran du prix', () {
    testWidgets('choisir un repère ne change pas le départ', (WidgetTester tester) async {
      final ProviderContainer container = await pump(tester);

      await tester.tap(tile('gare'));
      await tester.pump();

      expect(container.read(destinationSelectionProvider)!.id, 'gare');
      expect(container.read(departurePointProvider), phonePoint);
      expect(container.read(departureProvider).origin, DepartureOrigin.phone);
    });

    testWidgets('déplacer la carte sous le viseur change le départ', (WidgetTester tester) async {
      final MapDouble map = MapDouble();
      final ProviderContainer container = await pump(tester, map: map);

      map.settle(12.56, -16.28, byUser: true);
      await tester.pump();

      expect(container.read(departurePointProvider), const GeoPoint(lat: 12.56, lng: -16.28));
      expect(find.text(fr.departureFromMap), findsOneWidget);
    });
  });

  group('accessibilité', () {
    testWidgets('zones tactiles d\'au moins 48 dp : Ma position, attribution, explication', (
      WidgetTester tester,
    ) async {
      await pump(tester, reader: FakeLocationReader(access: LocationAccess.notGranted));

      for (final String key in <String>[
        'departure-my-position',
        'map-attribution',
        'departure-consent-accept',
        'departure-consent-decline',
      ]) {
        final Size size = tester.getSize(byKey(key));
        expect(size.height, greaterThanOrEqualTo(48), reason: key);
        expect(size.width, greaterThanOrEqualTo(48), reason: key);
      }
    });

    testWidgets('130 % de taille de texte : aucun débordement, explication et carte lisibles', (
      WidgetTester tester,
    ) async {
      await pump(
        tester,
        reader: FakeLocationReader(access: LocationAccess.notGranted),
        textScale: 1.3,
      );

      expect(tester.takeException(), isNull);
      expect(byKey('departure-consent'), findsOneWidget);
      expect(find.text(fr.mapAttribution), findsOneWidget);
    });

    testWidgets('le viseur, la carte et l\'attribution sont décrits aux lecteurs d\'écran', (
      WidgetTester tester,
    ) async {
      await pump(tester);

      expect(semanticsLabel(fr.departureCrosshairSemantics), findsOneWidget);
      expect(semanticsLabel(fr.mapSemantics), findsOneWidget);
      expect(semanticsLabel(fr.mapAttributionSemantics), findsOneWidget);
    });

    testWidgets('pictogrammes doublés d\'un libellé : « Ma position »', (WidgetTester tester) async {
      await pump(tester);

      expect(find.text(fr.departureMyPosition), findsOneWidget);
      expect(find.byIcon(Icons.my_location), findsWidgets);
    });
  });
}
