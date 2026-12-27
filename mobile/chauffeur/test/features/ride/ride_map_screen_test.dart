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

  FakeRideGateway withPoint({RideStatus status = RideStatus.accepted}) =>
      FakeRideGateway(ride: demoRide(status: status, point: demoPickup));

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
    expect(tester.getCenter(marker).dy, lessThan(tester.getTopLeft(find.text(fr.rideStatusToPassenger)).dy));
    // La pointe du repère est au centre de la carte, donc sur le point.
    expect(tester.getCenter(marker).dy + 20, moreOrLessEquals(tester.getCenter(map).dy, epsilon: 1));
    expect(tester.getCenter(marker).dx, moreOrLessEquals(180, epsilon: 1));
    // Le temps d'arrivée reste celui du cœur, sans distance.
    expect(find.text(fr.rideEta(4)), findsOneWidget);
    expect(find.textContaining(' km'), findsNothing);
    expect(tester.takeException(), isNull);
  });

  testWidgets('attribution visible, texte du fichier de traduction, rien au toucher', (tester) async {
    final FakeRideGateway gateway = withPoint();
    await pump(tester, gateway, FakeRideMap());

    expect(fr.rideMapAttribution, "© les contributeurs d'OpenStreetMap");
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

  for (final double scale in <double>[1.0, 1.3]) {
    testWidgets('hors réseau à ${(scale * 100).round()} % : bandeau posé sur la carte, repère visible', (
      tester,
    ) async {
      final FakeRideGateway gateway = withPoint();
      final ProviderContainer container = await pump(tester, gateway, FakeRideMap(), textScale: scale);
      gateway.loadError = const NetworkUnavailable(NetworkFailure.unreachable);
      await reload(tester, container);

      final Rect strip = tester.getRect(find.byType(RideOfflineStrip));
      final Rect room = tester.getRect(
        find.ancestor(of: find.byType(RideOfflineStrip), matching: find.byType(SingleChildScrollView)),
      );
      expect(strip.overlaps(tester.getRect(map)), isTrue);
      // Bandeau entier (rien à faire défiler) et au-dessus du repère.
      expect(strip.height, lessThanOrEqualTo(room.height));
      expect(strip.bottom, lessThanOrEqualTo(tester.getRect(marker).top + 4));
      expect(find.text(fr.rideMapAttribution), findsOneWidget);
      expect(
        tester.getRect(marker).bottom - 4,
        lessThanOrEqualTo(tester.getRect(find.text(fr.rideMapAttribution)).top),
      );
      expect(button(fr.rideArrive).hitTestable(), findsOneWidget);
      expect(tester.takeException(), isNull);
    });

    testWidgets('360 x 800 à ${(scale * 100).round()} % : gestes atteignables, 48 dp au moins', (
      tester,
    ) async {
      await pump(tester, withPoint(), FakeRideMap(), textScale: scale);

      expect(map, findsOneWidget);
      for (final String label in <String>[fr.rideArrive, fr.cancelRideButton]) {
        expect(button(label).hitTestable(), findsOneWidget);
        final Size size = tester.getSize(button(label));
        expect(size.height, greaterThanOrEqualTo(48));
        expect(size.width, greaterThanOrEqualTo(48));
      }
      expect(tester.takeException(), isNull);
    });
  }

  testWidgets('arrivée en file (hors réseau) : la carte et le bandeau restent', (tester) async {
    final FakeRideGateway gateway = withPoint()
      ..answer = ((RideAction _) => const RideActionQueued('k1'));
    await pump(tester, gateway, FakeRideMap());
    await tester.tap(button(fr.rideArrive));
    await tester.pumpAndSettle();

    expect(map, findsOneWidget);
    expect(tester.getRect(find.byType(RideOfflineStrip)).overlaps(tester.getRect(map)), isTrue);
    expect(tester.takeException(), isNull);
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

      gateway.ride = demoRide(
        status: status,
        point: demoPickup,
        revision: 9,
        paymentMethod: null,
      );
      await reload(tester, container);

      expectNoMap();
    });
  }

  testWidgets('point retiré par le cœur (anonymisation) : la carte disparaît', (tester) async {
    final FakeRideGateway gateway = withPoint();
    final ProviderContainer container = await pump(tester, gateway, FakeRideMap());
    gateway.ride = demoRide(revision: 9);
    await reload(tester, container);

    expectNoMap();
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
