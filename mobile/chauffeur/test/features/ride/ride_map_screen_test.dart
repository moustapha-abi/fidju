import 'dart:io';

import 'package:chauffeur/features/ride/ride_controller.dart';
import 'package:chauffeur/features/ride/ride_gateway.dart';
import 'package:chauffeur/features/ride/ride_models.dart';
import 'package:chauffeur/features/ride/widgets/offline_strip.dart';
import 'package:chauffeur/features/ride/widgets/ride_approach_map.dart';
import 'package:chauffeur/features/ride/widgets/ride_button.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';

import 'ride_fakes.dart';
import 'ride_map_fakes.dart';

/// Police Outfit de l'app : la police de test, plus large, fausserait les hauteurs.
Future<void> loadOutfit() async {
  final FontLoader loader = FontLoader(FidjuTheme.fontFamily);
  for (final int weight in <int>[400, 500, 600, 700, 800]) {
    loader.addFont(
      Future<ByteData>.value(
        ByteData.sublistView(File('../shared/fonts/Outfit-$weight.ttf').readAsBytesSync()),
      ),
    );
  }
  await loader.load();
}

/// Course anonymisée à la forme du contrat (`Ride`, « Course anonymisée ») : `pickup` absent,
/// `dropoff`, nom, numéro et langue du client à `null`, `anonymizedAt` renseigné.
DriverRide anonymizedRide({int revision = 3}) => DriverRide.tryParse(<String, Object?>{
  'id': demoRideId,
  'origin': 'APP',
  'status': 'ACCEPTEE',
  'version': 2,
  'revision': revision,
  'announcedPriceXof': 500,
  'discountXof': 0,
  'amountDueXof': 500,
  'paymentMethod': 'CASH',
  'createdAt': '2025-12-05T10:20:00Z',
  'passenger': <String, Object?>{'displayName': null, 'phoneNumber': null},
  'customerLanguage': null,
  'dropoff': null,
  'anonymizedAt': '2026-12-05T10:20:00Z',
})!;

void main() {
  setUpAll(loadOutfit);

  final AppLocalizations fr = frTexts();
  final Finder map = find.byKey(const ValueKey<String>('fake-ride-map'));
  final Finder marker = find.byKey(const ValueKey<String>('ride-map-marker'));
  Finder button(String label) => find.widgetWithText(RideButton, label);

  Future<ProviderContainer> pump(
    WidgetTester tester,
    FakeRideGateway gateway,
    FakeRideMap fake, {
    double textScale = 1.0,
  }) => pumpRide(tester, gateway, textScale: textScale, overrides: fake.overrides);

  FakeRideGateway withPoint({RideStatus status = RideStatus.accepted}) => FakeRideGateway(
    ride: demoRide(status: status, point: demoPickup),
  );

  Future<void> reload(WidgetTester tester, ProviderContainer container) async {
    await container.read(rideControllerProvider.notifier).reload();
    await tester.pumpAndSettle();
  }

  void expectNoMap() {
    expect(map, findsNothing);
    expect(marker, findsNothing);
    expect(find.text(fr.rideMapAttribution), findsNothing);
    expect(find.text(fr.rideMapUnavailable), findsNothing);
  }

  testWidgets('course acceptée : carte en haut, centrée sur la prise en charge, avec repère', (
    tester,
  ) async {
    final FakeRideMap fake = FakeRideMap();
    await pump(tester, withPoint(), fake);

    expect(map, findsOneWidget);
    expect(marker, findsOneWidget);
    expect(fake.last.pickup, demoPickup);
    // Carte au-dessus du panneau.
    expect(
      tester.getCenter(marker).dy,
      lessThan(tester.getTopLeft(find.text(fr.rideStatusToPassenger)).dy),
    );
    // La pointe du repère est au centre de la carte, donc sur le point.
    expect(
      tester.getCenter(marker).dy + 20,
      moreOrLessEquals(tester.getCenter(map).dy, epsilon: 1),
    );
    expect(tester.getCenter(marker).dx, moreOrLessEquals(180, epsilon: 1));
    // Le temps d'arrivée reste celui du cœur, sans distance.
    expect(find.text(fr.rideEta(4)), findsOneWidget);
    expect(find.textContaining(' km'), findsNothing);
    expect(tester.takeException(), isNull);
  });

  testWidgets('attribution visible, texte du fichier de traduction, rien au toucher', (
    tester,
  ) async {
    final FakeRideGateway gateway = withPoint();
    await pump(tester, gateway, FakeRideMap());

    expect(fr.rideMapAttribution, "© les contributeurs d’OpenStreetMap");
    final Finder attribution = find.text(fr.rideMapAttribution);
    expect(attribution, findsOneWidget);
    expect(find.text(fr.rideMapAttributionAddress), findsOneWidget);
    expect(find.ancestor(of: attribution, matching: find.byType(InkWell)), findsNothing);
    expect(find.ancestor(of: attribution, matching: find.byType(GestureDetector)), findsNothing);
    final int loads = gateway.loaded.length;
    await tester.tap(attribution, warnIfMissed: false);
    await tester.pumpAndSettle();
    expect(gateway.loaded.length, loads);
    expect(gateway.performed, isEmpty);
    expect(map, findsOneWidget);
  });

  testWidgets('carte en échec : message neutre, lieu et gestes utilisables', (tester) async {
    final FakeRideMap fake = FakeRideMap()..failing = true;
    final FakeRideGateway gateway = withPoint();
    await pump(tester, gateway, fake);

    expect(find.text(fr.rideMapUnavailable), findsOneWidget);
    expect(map, findsNothing);
    expect(marker, findsNothing);
    expect(find.text('Boucotte, près de la pharmacie'), findsOneWidget);
    expect(button(fr.cancelRideButton).hitTestable(), findsOneWidget);
    await tester.tap(button(fr.rideArrive));
    await tester.pumpAndSettle();
    expect(gateway.performed.single.$2, RideAction.arrive);
    expect(tester.takeException(), isNull);
  });

  testWidgets('au retour du réseau, une carte en échec est réessayée', (tester) async {
    final FakeRideMap fake = FakeRideMap()..failing = true;
    final FakeRideGateway gateway = withPoint();
    final ProviderContainer container = await pump(tester, gateway, fake);
    gateway.loadError = const NetworkUnavailable(NetworkFailure.unreachable);
    await reload(tester, container);
    expect(find.text(fr.rideMapUnavailable), findsOneWidget);

    fake.failing = false;
    gateway.loadError = null;
    await reload(tester, container);

    expect(find.text(fr.rideMapUnavailable), findsNothing);
    expect(map, findsOneWidget);
  });

  final Finder scrollHint = find.byKey(const ValueKey<String>('scroll-hint'));

  void expectNothingScrolls(WidgetTester tester) {
    expect(scrollHint, findsNothing);
    for (final ScrollableState scrollable in tester.stateList<ScrollableState>(
      find.byType(Scrollable),
    )) {
      expect(scrollable.position.maxScrollExtent, moreOrLessEquals(0, epsilon: 0.5));
    }
  }

  Future<ProviderContainer> goOffline(
    WidgetTester tester,
    FakeRideGateway gateway, {
    double textScale = 1.0,
  }) async {
    final ProviderContainer container = await pump(
      tester,
      gateway,
      FakeRideMap(),
      textScale: textScale,
    );
    gateway.loadError = const NetworkUnavailable(NetworkFailure.unreachable);
    await reload(tester, container);
    return container;
  }

  testWidgets('barres système, 100 % : carte, et rien ne défile', (tester) async {
    useSystemBars(tester);
    await pump(tester, withPoint(), FakeRideMap());

    expect(map, findsOneWidget);
    expect(marker, findsOneWidget);
    expectNothingScrolls(tester);
  });

  testWidgets('barres système, hors réseau à 100 % : bandeau posé sur la carte, rien ne défile', (
    tester,
  ) async {
    useSystemBars(tester);
    await goOffline(tester, withPoint());

    final Rect strip = tester.getRect(find.byType(RideOfflineStrip));
    expect(strip.overlaps(tester.getRect(map)), isTrue);
    expect(strip.bottom, lessThanOrEqualTo(tester.getRect(marker).top + 4));
    expect(
      tester.getRect(marker).bottom - 4,
      lessThanOrEqualTo(tester.getRect(find.text(fr.rideMapAttribution)).top),
    );
    expectNothingScrolls(tester);
    expect(tester.takeException(), isNull);
  });

  testWidgets('barres système, hors réseau à 130 % : le lieu reste entier sans défiler', (
    tester,
  ) async {
    useSystemBars(tester);
    await goOffline(tester, withPoint(), textScale: 1.3);

    final Finder place = find.text('Boucotte, près de la pharmacie');
    final Rect viewport = tester.getRect(
      find.ancestor(of: place, matching: find.byType(SingleChildScrollView)).first,
    );
    // L'indice de défilement couvre les 24 dp du bas quand il est là.
    final double visibleBottom = viewport.bottom - (scrollHint.evaluate().isEmpty ? 0 : 24);
    for (final Finder text in <Finder>[find.text(fr.ridePickupTitle), place]) {
      expect(tester.getRect(text).top, greaterThanOrEqualTo(viewport.top));
      expect(tester.getRect(text).bottom, lessThanOrEqualTo(visibleBottom));
    }
    // La carte a cédé la place : le bandeau reste, entier, au-dessus du panneau.
    expectNoMap();
    expect(find.byType(RideOfflineStrip).hitTestable(), findsOneWidget);
    expect(button(fr.rideArrive).hitTestable(), findsOneWidget);
    expect(button(fr.cancelRideButton).hitTestable(), findsOneWidget);
    expect(tester.takeException(), isNull);
  });

  for (final double scale in <double>[1.0, 1.3]) {
    for (final bool bars in <bool>[false, true]) {
      testWidgets('360 x 800 à ${(scale * 100).round()} %${bars ? ', barres système' : ''} : '
          'gestes atteignables, 48 dp au moins', (tester) async {
        if (bars) useSystemBars(tester);
        await pump(tester, withPoint(), FakeRideMap(), textScale: scale);

        for (final String label in <String>[fr.rideArrive, fr.cancelRideButton]) {
          expect(button(label).hitTestable(), findsOneWidget);
          final Size size = tester.getSize(button(label));
          expect(size.height, greaterThanOrEqualTo(48));
          expect(size.width, greaterThanOrEqualTo(48));
        }
        expect(tester.takeException(), isNull);
      });
    }
  }

  /// Arrivée en file, puis échec de lecture ou sortie de la file (« expirée »).
  Future<void> queueArrival(
    WidgetTester tester,
    FakeRideGateway gateway, {
    bool readFailure = false,
    bool expired = false,
  }) async {
    gateway.answer = (RideAction _) => const RideActionQueued('k1');
    await pump(tester, gateway, FakeRideMap());
    await tester.tap(button(fr.rideArrive));
    await tester.pumpAndSettle();
    if (readFailure) gateway.loadError = StateError('illisible');
    if (expired) gateway.pending = null;
    if (readFailure || expired) {
      await tester.tap(button(fr.rideRefresh));
      await tester.pumpAndSettle();
    }
  }

  for (final (String name, bool readFailure, bool expired) in <(String, bool, bool)>[
    ('arrivée en file', false, false),
    ('arrivée en file, échec de lecture', true, false),
    ('arrivée expirée', false, true),
  ]) {
    for (final bool bars in <bool>[false, true]) {
      final String where = bars ? ', barres système' : '';
      testWidgets('$name$where : le texte passe avant la carte, rien ne défile à 100 %', (
        tester,
      ) async {
        if (bars) useSystemBars(tester);
        await queueArrival(tester, withPoint(), readFailure: readFailure, expired: expired);

        expectNothingScrolls(tester);
        // La carte n'est là qu'avec un repère entier sous le bandeau.
        if (marker.evaluate().isNotEmpty) {
          final Finder strip = find.byType(RideOfflineStrip);
          if (strip.evaluate().isNotEmpty) {
            expect(tester.getRect(strip).bottom, lessThanOrEqualTo(tester.getRect(marker).top + 4));
          }
          expect(
            tester.getRect(marker).bottom - 4,
            lessThanOrEqualTo(tester.getRect(find.text(fr.rideMapAttribution)).top),
          );
        }
        expect(tester.takeException(), isNull);
      });
    }
  }

  testWidgets('arrivée en file sans place pour le repère : pas de carte, bandeau gardé', (
    tester,
  ) async {
    useSystemBars(tester);
    await queueArrival(tester, withPoint(), readFailure: true);

    expectNoMap();
    expect(find.byType(RideOfflineStrip).hitTestable(), findsOneWidget);
  });

  testWidgets('course sans point : aucune carte, aucun repère, aucune erreur', (tester) async {
    final FakeRideMap fake = FakeRideMap();
    await pump(tester, FakeRideGateway(), fake);

    expectNoMap();
    expect(fake.built, isEmpty);
    expect(button(fr.rideArrive).hitTestable(), findsOneWidget);
    expect(tester.takeException(), isNull);
  });

  for (final RideStatus status in <RideStatus>[
    RideStatus.onSite,
    RideStatus.inProgress,
    RideStatus.completed,
    RideStatus.cancelled,
  ]) {
    testWidgets('la course passe à ${status.wire} : le point n\'est plus affiché', (tester) async {
      final FakeRideGateway gateway = withPoint();
      final ProviderContainer container = await pump(tester, gateway, FakeRideMap());
      expect(map, findsOneWidget);

      gateway.ride = demoRide(status: status, point: demoPickup, revision: 9, paymentMethod: null);
      await reload(tester, container);

      expectNoMap();
      expect(container.read(rideControllerProvider).ride!.pickupPoint, isNull);
    });
  }

  testWidgets('point retiré par le cœur (anonymisation) : la carte disparaît', (tester) async {
    final FakeRideGateway gateway = withPoint();
    final ProviderContainer container = await pump(tester, gateway, FakeRideMap());
    gateway.ride = anonymizedRide(revision: 9);
    await reload(tester, container);

    expectNoMap();
  });

  testWidgets('course anonymisée à l\'ouverture : ni carte ni repère, course lisible', (
    tester,
  ) async {
    final FakeRideMap fake = FakeRideMap();
    final FakeRideGateway gateway = FakeRideGateway(ride: anonymizedRide());
    await pump(tester, gateway, fake);

    expectNoMap();
    expect(fake.built, isEmpty);
    expect(find.text(fr.rideStatusToPassenger), findsOneWidget);
    expect(button(fr.rideArrive).hitTestable(), findsOneWidget);
    expect(tester.takeException(), isNull);
  });

  testWidgets('point corrigé par le cœur : la carte est recréée sur le nouveau', (tester) async {
    const RidePoint other = RidePoint(lat: 12.56, lng: -16.27);
    final FakeRideGateway gateway = withPoint();
    final FakeRideMap fake = FakeRideMap();
    final ProviderContainer container = await pump(tester, gateway, fake);
    gateway.ride = demoRide(point: other, revision: 9);
    await reload(tester, container);

    expect(fake.last.pickup, other);
    expect(map, findsOneWidget);
  });

  testWidgets('autre course ouverte : le point précédent n\'est pas montré', (tester) async {
    final FakeRideGateway gateway = withPoint();
    final ProviderContainer container = await pump(tester, gateway, FakeRideMap());
    gateway.ride = demoRide(id: 'autre-course', point: demoPickup);
    await container.read(rideControllerProvider.notifier).open('autre-course');
    await tester.pumpAndSettle();

    expectNoMap();
  });

  testWidgets('fin de session : le point n\'est plus affiché', (tester) async {
    final ProviderContainer container = await pump(tester, withPoint(), FakeRideMap());
    container.invalidate(rideControllerProvider);
    await tester.pump();

    expectNoMap();
  });

  test('les paramètres de la carte ne donnent aucune coordonnée en texte', () {
    final RideMapParams params = RideMapParams(pickup: demoPickup, onUnavailable: () {});
    expect(params.toString(), isNot(contains('12.5')));
  });
}
