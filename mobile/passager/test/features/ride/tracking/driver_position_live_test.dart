import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';
import 'package:passager/features/ride/destination/landmark.dart';
import 'package:passager/features/ride/order/order_controller.dart';
import 'package:passager/features/ride/tracking/driver_position.dart';
import 'package:passager/features/ride/tracking/ride_tracking.dart';
import 'package:passager/features/ride/tracking/tracking_map.dart';

import '../order/support.dart' show FakeSession, pumpFrames, ridePage, rideId;
import 'live_support.dart';
import 'position_support.dart';
import 'support.dart';

void main() {
  setUpAll(DakarTime.ensureInitialized);

  group('ordre d\'abonnement (section 5, étapes 4 à 8)', () {
    testWidgets('statut, puis relecture REST, puis position', (WidgetTester tester) async {
      final (ProviderContainer _, TrackingBackend backend, LiveHarness live, MapRecorder _) =
          await pumpConnected(tester);

      expect(live.subscribedDestinations, <String>[statusTopic, positionTopic]);
      // Statut abonné après la lecture de départ (1), position après la relecture de la reconnexion (2).
      expect(live.restCallsAtSubscribe, <int>[1, 2]);
      expect(backend.rideCalls, hasLength(2));
      await unmount(tester);
    });

    testWidgets('relecture REST en attente : la position n\'est pas encore abonnée', (
      WidgetTester tester,
    ) async {
      final Completer<ApiResponse> held = Completer<ApiResponse>();
      final (ProviderContainer _, TrackingBackend _, LiveHarness live, MapRecorder _) =
          await pumpConnected(tester, script: <Object>[acceptedRide(), held]);

      expect(live.subscribedDestinations, <String>[statusTopic]);

      held.complete(
        ApiResponse(status: 200, headers: const <String, String>{}, json: acceptedRide()),
      );
      await pumpFrames(tester);

      expect(live.subscribedDestinations, <String>[statusTopic, positionTopic]);
      await unmount(tester);
    });

    testWidgets('course encore en recherche : pas de position ; abonnée à l\'entrée dans ACCEPTEE', (
      WidgetTester tester,
    ) async {
      final (ProviderContainer _, TrackingBackend _, LiveHarness live, MapRecorder _) =
          await pumpConnected(
            tester,
            script: <Object>[trackedRideJson(status: 'RECHERCHE', revision: 1)],
          );
      expect(live.subscribedDestinations, <String>[statusTopic]);

      live.serverMessage(
        'RIDE_STATUS_CHANGED',
        acceptedRide(revision: 3),
        messageId: 'm-accepted',
        revision: 3,
      );
      await pumpFrames(tester);

      expect(live.subscribedDestinations, <String>[statusTopic, positionTopic]);
      await unmount(tester);
    });

    testWidgets('sans client de direct : aucune position, le statut est suivi par REST', (
      WidgetTester tester,
    ) async {
      final TrackingBackend backend = TrackingBackend()..rideScript.add(acceptedRide());
      final MapRecorder map = MapRecorder();
      final ProviderContainer container = await pumpTracking(
        tester,
        backend: backend,
        overrides: <Override>[trackingMapBuilderProvider.overrideWithValue(map.build)],
      );

      expect(trackingState(container).position, isNull);
      expect(find.byKey(const ValueKey<String>('tracking-position-waiting')), findsOneWidget);
      expect(map.params, isEmpty);
      expect(bannerTitle(fr.trackingAcceptedTitle), findsOneWidget);
      await unmount(tester);
    });
  });

  group('messages de position', () {
    testWidgets('position valable : carte, heure de mesure, temps d\'arrivée', (
      WidgetTester tester,
    ) async {
      final (ProviderContainer container, TrackingBackend _, LiveHarness live, MapRecorder map) =
          await pumpConnected(tester);

      live.serverPosition(messageId: 'p-1', pickupEtaSeconds: 125);
      await pumpFrames(tester);

      final TrackingState state = trackingState(container);
      expect(state.position, isNotNull);
      expect(state.positionLive, isTrue);
      expect(find.byKey(const ValueKey<String>('tracking-map-double')), findsOneWidget);
      expect(map.last.driver, const GeoPoint(lat: 12.5620, lng: -16.2712));
      expect(map.last.target, const GeoPoint(lat: 12.58, lng: -16.27), reason: 'départ');
      expect(map.last.targetIsDestination, isFalse);
      expect(map.last.live, isTrue);
      expect(find.text(fr.trackingPositionAt('10:41')), findsOneWidget);
      expect(bannerTitle(fr.trackingAcceptedEtaTitle(3)), findsOneWidget);
      expect(find.byKey(const ValueKey<String>('tracking-position-waiting')), findsNothing);
      await unmount(tester);
    });

    testWidgets('position mal formée, d\'une autre course ou d\'un autre type : ignorée', (
      WidgetTester tester,
    ) async {
      final (ProviderContainer container, TrackingBackend _, LiveHarness live, MapRecorder _) =
          await pumpConnected(tester);
      const String otherRide = '0192b6f0-9999-7000-8000-000000000099';

      int index = 0;
      void send({
        String type = 'DRIVER_POSITION',
        String positionRideId = rideId,
        Object? point = absentData,
        Object? recordedAt = '2026-12-18T10:41:13Z',
        Object? data = absentData,
      }) {
        live.serverPosition(
          messageId: 'bad-${index++}',
          type: type,
          positionRideId: positionRideId,
          point: point,
          recordedAt: recordedAt,
          data: data,
        );
      }

      send(positionRideId: otherRide);
      send(type: 'RIDE_UPDATED');
      send(data: 'position');
      send(point: null);
      send(point: <String, Object?>{'lat': 95, 'lng': -16.2});
      send(point: <String, Object?>{'lat': 12.5});
      send(recordedAt: null);
      send(recordedAt: 'hier');
      send(recordedAt: '2026-12-18T10:41:13');
      await pumpFrames(tester);

      expect(trackingState(container).position, isNull);
      expect(trackingState(container).positionLive, isFalse);
      expect(find.byKey(const ValueKey<String>('tracking-map-double')), findsNothing);
      expect(find.byKey(const ValueKey<String>('tracking-position-waiting')), findsOneWidget);
      await unmount(tester);
    });

    testWidgets('position plus ancienne ou de même heure que celle montrée : ignorée', (
      WidgetTester tester,
    ) async {
      final (ProviderContainer container, TrackingBackend _, LiveHarness live, MapRecorder _) =
          await pumpConnected(tester);

      live.serverPosition(
        messageId: 'p-1',
        recordedAt: '2026-12-18T10:41:13Z',
        point: <String, Object?>{'lat': 12.5600, 'lng': -16.2700},
      );
      await pumpFrames(tester);
      live.serverPosition(
        messageId: 'p-older',
        recordedAt: '2026-12-18T10:41:10Z',
        point: <String, Object?>{'lat': 12.5000, 'lng': -16.2000},
        pickupEtaSeconds: 30,
      );
      live.serverPosition(
        messageId: 'p-same',
        recordedAt: '2026-12-18T10:41:13Z',
        point: <String, Object?>{'lat': 12.5100, 'lng': -16.2100},
      );
      await pumpFrames(tester);

      expect(trackingState(container).position!.point, const GeoPoint(lat: 12.5600, lng: -16.2700));
      expect(trackingState(container).position!.pickupEtaSeconds, 120);

      live.serverPosition(
        messageId: 'p-newer',
        recordedAt: '2026-12-18T10:41:20Z',
        point: <String, Object?>{'lat': 12.5650, 'lng': -16.2750},
        pickupEtaSeconds: null,
      );
      await pumpFrames(tester);

      final DriverPosition position = trackingState(container).position!;
      expect(position.point, const GeoPoint(lat: 12.5650, lng: -16.2750));
      expect(position.pickupEtaSeconds, isNull, reason: 'le temps d\'un ancien message ne reste pas');
      expect(bannerTitle(fr.trackingAcceptedTitle), findsOneWidget);
      await unmount(tester);
    });

    testWidgets('l\'horloge du téléphone ne compte pas : position à une date lointaine, acceptée telle quelle', (
      WidgetTester tester,
    ) async {
      final (ProviderContainer container, TrackingBackend _, LiveHarness live, MapRecorder _) =
          await pumpConnected(tester);

      live.serverPosition(messageId: 'p-1', recordedAt: '2020-01-02T03:04:05Z');
      await pumpFrames(tester);

      expect(trackingState(container).positionLive, isTrue);
      expect(find.text(fr.trackingPositionAt('03:04')), findsOneWidget);
      await unmount(tester);
    });
  });

  group('temps d\'arrivée du bandeau', () {
    const Map<int?, int?> cases = <int?, int?>{
      125: 3,
      121: 3,
      120: 2,
      61: 2,
      60: 1,
      1: 1,
      0: null,
      -5: null,
      null: null,
    };
    for (final MapEntry<int?, int?> entry in cases.entries) {
      testWidgets('${entry.key} s servies : ${entry.value ?? 'pas de durée'}', (
        WidgetTester tester,
      ) async {
        final (ProviderContainer _, TrackingBackend _, LiveHarness live, MapRecorder _) =
            await pumpConnected(tester);

        live.serverPosition(messageId: 'p-1', pickupEtaSeconds: entry.key);
        await pumpFrames(tester);

        final int? minutes = entry.value;
        expect(
          bannerTitle(minutes == null ? fr.trackingAcceptedTitle : fr.trackingAcceptedEtaTitle(minutes)),
          findsOneWidget,
        );
        if (minutes == null) expect(minutesTexts(), findsNothing);
        await unmount(tester);
      });
    }

    testWidgets('SUR_PLACE et EN_COURSE : le bandeau garde son texte, même si un temps est servi', (
      WidgetTester tester,
    ) async {
      final (ProviderContainer _, TrackingBackend _, LiveHarness live, MapRecorder map) =
          await pumpConnected(tester);
      live.serverPosition(messageId: 'p-1', pickupEtaSeconds: 120);
      await pumpFrames(tester);
      expect(bannerTitle(fr.trackingAcceptedEtaTitle(2)), findsOneWidget);

      live.serverMessage(
        'RIDE_STATUS_CHANGED',
        trackedRideJson(
          status: 'SUR_PLACE',
          revision: 3,
          driver: driverJson(),
          vehicle: vehicleJson(),
        ),
        messageId: 'm-onsite',
        revision: 3,
      );
      await pumpFrames(tester);
      live.serverPosition(
        messageId: 'p-2',
        recordedAt: '2026-12-18T10:41:30Z',
        pickupEtaSeconds: 60,
      );
      await pumpFrames(tester);

      expect(bannerTitle(fr.trackingArrivedTitle), findsOneWidget);
      expect(minutesTexts(), findsNothing);
      expect(map.last.targetIsDestination, isFalse);

      live.serverMessage(
        'RIDE_STATUS_CHANGED',
        trackedRideJson(
          status: 'EN_COURSE',
          revision: 4,
          driver: driverJson(),
          vehicle: vehicleJson(),
        ),
        messageId: 'm-inprogress',
        revision: 4,
      );
      await pumpFrames(tester);
      live.serverPosition(
        messageId: 'p-3',
        recordedAt: '2026-12-18T10:42:00Z',
        pickupEtaSeconds: 45,
      );
      await pumpFrames(tester);

      expect(bannerTitle(fr.trackingInProgressToTitle('Gare routière')), findsOneWidget);
      expect(map.last.target, const GeoPoint(lat: 12.59, lng: -16.26), reason: 'destination');
      expect(map.last.targetIsDestination, isTrue);
      await unmount(tester);
    });

    testWidgets('minutes du bandeau : jamais « 0 min », sans durée « Votre chauffeur arrive »', (
      WidgetTester tester,
    ) async {
      final (ProviderContainer _, TrackingBackend _, LiveHarness live, MapRecorder _) =
          await pumpConnected(tester);
      live.serverPosition(messageId: 'p-1', pickupEtaSeconds: 0);
      await pumpFrames(tester);

      expect(find.text(fr.trackingAcceptedTitle), findsOneWidget);
      await unmount(tester);
    });
  });

  group('fin de course', () {
    for (final String status in <String>['TERMINEE', 'ANNULEE', 'PAYEE']) {
      testWidgets('$status en direct : désabonnement de la position, plus rien en mémoire ni à l\'écran', (
        WidgetTester tester,
      ) async {
        final (ProviderContainer container, TrackingBackend _, LiveHarness live, MapRecorder _) =
            await pumpConnected(tester);
        live.serverPosition(messageId: 'p-1');
        await pumpFrames(tester);
        final String positionId = live.positionSubscriptionId!;
        expect(trackingState(container).position, isNotNull);

        live.serverMessage(
          'RIDE_STATUS_CHANGED',
          trackedRideJson(status: status, revision: 9),
          messageId: 'm-end',
          revision: 9,
        );
        await pumpFrames(tester);

        expect(live.unsubscribedIds, contains(positionId));
        expect(trackingState(container).position, isNull);
        expect(trackingState(container).positionLive, isFalse);
        expect(find.byKey(const ValueKey<String>('tracking-map-double')), findsNothing);
        await unmount(tester);
      });
    }

    testWidgets('course close vue par la relecture seule : position effacée', (
      WidgetTester tester,
    ) async {
      final (ProviderContainer container, TrackingBackend _, LiveHarness live, MapRecorder _) =
          await pumpConnected(
            tester,
            script: <Object>[acceptedRide(), acceptedRide(), trackedRideJson(status: 'TERMINEE', revision: 6)],
          );
      live.serverPosition(messageId: 'p-1');
      await pumpFrames(tester);
      expect(trackingState(container).position, isNotNull);

      await elapse(tester, pollInterval * 13);

      expect(trackingState(container).ride!.status, 'TERMINEE');
      expect(trackingState(container).position, isNull);
      await unmount(tester);
    });

    testWidgets('retour à l\'accueil (commande remise à zéro) : position effacée et désabonnée', (
      WidgetTester tester,
    ) async {
      final (ProviderContainer container, TrackingBackend _, LiveHarness live, MapRecorder _) =
          await pumpConnected(tester);
      live.serverPosition(messageId: 'p-1');
      await pumpFrames(tester);
      final String positionId = live.positionSubscriptionId!;

      container.read(orderProvider.notifier).finish();
      await pumpFrames(tester);

      expect(trackingState(container).ride, isNull);
      expect(trackingState(container).position, isNull);
      expect(live.unsubscribedIds, contains(positionId));
      await unmount(tester);
    });
  });

  group('coupure du direct et reconnexion', () {
    testWidgets('coupure : dernière position gardée mais ancienne, sans temps d\'arrivée', (
      WidgetTester tester,
    ) async {
      final (ProviderContainer container, TrackingBackend _, LiveHarness live, MapRecorder map) =
          await pumpConnected(tester);
      live.serverPosition(messageId: 'p-1', pickupEtaSeconds: 120);
      await pumpFrames(tester);
      expect(bannerTitle(fr.trackingAcceptedEtaTitle(2)), findsOneWidget);

      live.last.serverCloses();
      await pumpFrames(tester);

      expect(trackingState(container).position, isNotNull);
      expect(trackingState(container).positionLive, isFalse);
      expect(map.last.live, isFalse);
      expect(find.text(fr.trackingPositionOldAt('10:41')), findsOneWidget);
      expect(find.text(fr.trackingPositionAt('10:41')), findsNothing);
      expect(bannerTitle(fr.trackingAcceptedTitle), findsOneWidget);
      expect(minutesTexts(), findsNothing);
      await unmount(tester);
    });

    testWidgets('reconnexion : statut d\'abord, relecture, puis position ; reste ancienne jusqu\'au premier message', (
      WidgetTester tester,
    ) async {
      final (ProviderContainer container, TrackingBackend backend, LiveHarness live, MapRecorder _) =
          await pumpConnected(tester);
      live.serverPosition(messageId: 'p-1', recordedAt: '2026-12-18T10:41:13Z');
      await pumpFrames(tester);
      live.last.serverCloses();
      await pumpFrames(tester);
      final int calls = live.restCallsAtSubscribe.length;

      await reconnect(tester, live, seconds: 2);

      expect(live.transports, hasLength(2));
      expect(live.subscribedDestinations, <String>[statusTopic, positionTopic]);
      expect(live.restCallsAtSubscribe, hasLength(calls + 2));
      final int statusAt = live.restCallsAtSubscribe[calls];
      final int positionAt = live.restCallsAtSubscribe[calls + 1];
      expect(positionAt, greaterThan(statusAt), reason: 'une relecture entre les deux');
      expect(backend.rideCalls.length, greaterThanOrEqualTo(positionAt));
      expect(trackingState(container).positionLive, isFalse);

      // Un message plus ancien que celui déjà montré reste sans effet.
      live.serverPosition(messageId: 'p-old', recordedAt: '2026-12-18T10:40:00Z');
      await pumpFrames(tester);
      expect(trackingState(container).positionLive, isFalse);

      live.serverPosition(
        messageId: 'p-2',
        recordedAt: '2026-12-18T10:43:00Z',
        pickupEtaSeconds: 180,
      );
      await pumpFrames(tester);

      expect(trackingState(container).positionLive, isTrue);
      expect(bannerTitle(fr.trackingAcceptedEtaTitle(3)), findsOneWidget);
      await unmount(tester);
    });

    testWidgets('course terminée pendant la coupure : relue, la position n\'est jamais réabonnée', (
      WidgetTester tester,
    ) async {
      final (ProviderContainer container, TrackingBackend _, LiveHarness live, MapRecorder _) =
          await pumpConnected(
            tester,
            script: <Object>[
              acceptedRide(),
              acceptedRide(),
              trackedRideJson(status: 'TERMINEE', revision: 7),
            ],
          );
      live.serverPosition(messageId: 'p-1');
      await pumpFrames(tester);
      live.last.serverCloses();
      await pumpFrames(tester);

      await reconnect(tester, live, seconds: 2);

      expect(live.subscribedDestinations, <String>[statusTopic]);
      expect(trackingState(container).ride!.status, 'TERMINEE');
      expect(trackingState(container).position, isNull);
      await unmount(tester);
    });
  });

  group('aucune nouvelle position, direct ouvert (délai de 60 s, PR #737)', () {
    // Temps écoulé par `pumpFrames` après la réception d'une position.
    const Duration framesTime = Duration(milliseconds: 800);
    const Duration oneSecond = Duration(seconds: 1);

    testWidgets('en direct à 59 s ; à 60 s gris et sans durée ; la position suivante rétablit', (
      WidgetTester tester,
    ) async {
      final (ProviderContainer container, TrackingBackend _, LiveHarness live, MapRecorder map) =
          await pumpConnected(tester);
      expect(driverPositionStaleDelay, const Duration(seconds: 60));
      live.serverPosition(messageId: 'p-1', pickupEtaSeconds: 120);
      await pumpFrames(tester);

      await tester.pump(driverPositionStaleDelay - oneSecond - framesTime);

      expect(trackingState(container).positionLive, isTrue);
      expect(map.last.live, isTrue);
      expect(bannerTitle(fr.trackingAcceptedEtaTitle(2)), findsOneWidget);

      await tester.pump(oneSecond);
      await tester.pump();

      expect(trackingState(container).position, isNotNull);
      expect(trackingState(container).positionLive, isFalse);
      expect(trackingState(container).positionStale, isTrue);
      expect(map.last.live, isFalse);
      expect(bannerTitle(fr.trackingAcceptedTitle), findsOneWidget);
      expect(minutesTexts(), findsNothing);
      expect(find.text(fr.trackingPositionStaleAt('10:41')), findsOneWidget);
      expect(find.text(fr.trackingPositionOldAt('10:41')), findsNothing);
      expect(live.client.status, StompStatus.connected);

      live.serverPosition(
        messageId: 'p-2',
        recordedAt: '2026-12-18T10:43:00Z',
        pickupEtaSeconds: 180,
      );
      await pumpFrames(tester);

      expect(trackingState(container).positionLive, isTrue);
      expect(trackingState(container).positionStale, isFalse);
      expect(map.last.live, isTrue);
      expect(bannerTitle(fr.trackingAcceptedEtaTitle(3)), findsOneWidget);
      expect(find.text(fr.trackingPositionAt('10:43')), findsOneWidget);
      await unmount(tester);
    });

    testWidgets('chaque nouvelle position relance le délai ; une position plus ancienne non', (
      WidgetTester tester,
    ) async {
      final (ProviderContainer container, TrackingBackend _, LiveHarness live, MapRecorder _) =
          await pumpConnected(tester);
      live.serverPosition(messageId: 'p-1', recordedAt: '2026-12-18T10:41:00Z');
      await pumpFrames(tester);
      await elapse(tester, const Duration(seconds: 40));
      live.serverPosition(messageId: 'p-2', recordedAt: '2026-12-18T10:41:40Z');
      await pumpFrames(tester);
      await elapse(tester, const Duration(seconds: 40));

      expect(trackingState(container).positionLive, isTrue);

      live.serverPosition(messageId: 'p-old', recordedAt: '2026-12-18T10:40:00Z');
      await pumpFrames(tester);
      await elapse(tester, const Duration(seconds: 20));

      expect(trackingState(container).positionStale, isTrue);
      await unmount(tester);
    });

    testWidgets('direct coupé après le délai : le texte redevient « Direct coupé »', (
      WidgetTester tester,
    ) async {
      final (ProviderContainer container, TrackingBackend _, LiveHarness live, MapRecorder _) =
          await pumpConnected(tester);
      live.serverPosition(messageId: 'p-1');
      await pumpFrames(tester);
      await elapse(tester, driverPositionStaleDelay);

      live.last.serverCloses();
      await pumpFrames(tester);

      expect(trackingState(container).positionLive, isFalse);
      expect(trackingState(container).positionStale, isFalse);
      expect(find.text(fr.trackingPositionOldAt('10:41')), findsOneWidget);
      await unmount(tester);
    });

    final Map<String, Future<void> Function(WidgetTester, Rig)> ends =
        <String, Future<void> Function(WidgetTester, Rig)>{
          'fin de course': (WidgetTester tester, Rig rig) async {
            rig.$3.serverMessage(
              'RIDE_STATUS_CHANGED',
              trackedRideJson(status: 'TERMINEE', revision: 9),
              messageId: 'm-end',
              revision: 9,
            );
            await pumpFrames(tester);
          },
          'fin de session': (WidgetTester tester, Rig rig) async {
            (rig.$1.read(sessionControllerProvider.notifier) as FakeSession).closeSession();
            await pumpFrames(tester);
          },
          'arrière-plan': (WidgetTester tester, Rig rig) =>
              sendLifecycle(tester, AppLifecycleState.paused),
          'écran fermé': (WidgetTester tester, Rig rig) => unmount(tester),
        };
    for (final MapEntry<String, Future<void> Function(WidgetTester, Rig)> end in ends.entries) {
      testWidgets('${end.key} : minuterie annulée', (WidgetTester tester) async {
        final Rig rig = await pumpConnected(tester);
        rig.$3.serverPosition(messageId: 'p-1');
        await pumpFrames(tester);
        final RideTrackingController controller = rig.$1.read(rideTrackingProvider.notifier);
        expect(controller.staleTimerPending, isTrue);

        await end.value(tester, rig);

        expect(controller.staleTimerPending, isFalse);
        if (end.key == 'arrière-plan') await sendLifecycle(tester, AppLifecycleState.resumed);
        await unmount(tester);
      });
    }
  });

  group('refus de la position (section 5, étape 8)', () {
    testWidgets('refus : le statut continue en direct, la position est réessayée puis abandonnée', (
      WidgetTester tester,
    ) async {
      final (ProviderContainer container, TrackingBackend _, LiveHarness live, MapRecorder _) =
          await pumpConnected(tester);
      expect(live.subscribedDestinations, <String>[statusTopic, positionTopic]);

      for (int attempt = 1; attempt <= 3; attempt++) {
        live.serverError('FORBIDDEN');
        await pumpFrames(tester);
        expect(live.client.stopReason, isNull, reason: 'refus $attempt');
        expect(trackingState(container).ride!.status, 'ACCEPTEE');
        expect(trackingState(container).issue, isNull);
        await reconnect(tester, live, seconds: 1 << attempt);
        expect(live.client.status, StompStatus.connected, reason: 'après le refus $attempt');
        if (attempt < 3) {
          // Les demandes continuent : la position « n'est pas encore arrivée ».
          expect(find.text(fr.trackingPositionWaiting), findsOneWidget, reason: 'refus $attempt');
          expect(trackingState(container).positionUnavailable, isFalse);
        }
        expect(
          live.subscribedDestinations,
          attempt < 3 ? <String>[statusTopic, positionTopic] : <String>[statusTopic],
          reason: 'après le refus $attempt',
        );
      }

      // Plus de position, mais le statut continue en direct.
      live.serverMessage(
        'RIDE_STATUS_CHANGED',
        trackedRideJson(
          status: 'SUR_PLACE',
          revision: 3,
          driver: driverJson(),
          vehicle: vehicleJson(),
        ),
        messageId: 'm-onsite',
        revision: 3,
      );
      await pumpFrames(tester);

      expect(bannerTitle(fr.trackingArrivedTitle), findsOneWidget);
      expect(find.byKey(const ValueKey<String>('tracking-position-waiting')), findsOneWidget);
      // Les demandes sont arrêtées : « pas encore arrivée » serait faux.
      expect(trackingState(container).positionUnavailable, isTrue);
      expect(find.text(fr.trackingPositionUnavailable), findsOneWidget);
      expect(find.text(fr.trackingPositionWaiting), findsNothing);
      await unmount(tester);
    });

    testWidgets('refus après une position reçue : la position reste, présentée comme ancienne', (
      WidgetTester tester,
    ) async {
      final (ProviderContainer container, TrackingBackend _, LiveHarness live, MapRecorder _) =
          await pumpConnected(tester);
      live.serverPosition(messageId: 'p-1');
      await pumpFrames(tester);

      live.serverError('FORBIDDEN');
      await pumpFrames(tester);

      expect(trackingState(container).position, isNotNull);
      expect(trackingState(container).positionLive, isFalse);
      expect(find.text(fr.trackingPositionOldAt('10:41')), findsOneWidget);
      await unmount(tester);
    });

    testWidgets('un message de position remet le compte de refus à zéro', (
      WidgetTester tester,
    ) async {
      final (ProviderContainer _, TrackingBackend _, LiveHarness live, MapRecorder _) =
          await pumpConnected(tester);

      for (int attempt = 1; attempt <= 4; attempt++) {
        live.serverPosition(
          messageId: 'p-$attempt',
          recordedAt: '2026-12-18T10:4$attempt:00Z',
        );
        await pumpFrames(tester);
        live.serverError('FORBIDDEN');
        await pumpFrames(tester);
        await reconnect(tester, live, seconds: 1 << attempt);
        expect(live.subscribedDestinations, <String>[statusTopic, positionTopic]);
      }
      await unmount(tester);
    });
  });

  group('arrière-plan, session, écran fermé', () {
    testWidgets('arrière-plan : position effacée et désabonnée ; premier plan : rien avant un nouveau message', (
      WidgetTester tester,
    ) async {
      final (ProviderContainer container, TrackingBackend _, LiveHarness live, MapRecorder _) =
          await pumpConnected(tester);
      live.serverPosition(messageId: 'p-1');
      await pumpFrames(tester);
      expect(trackingState(container).position, isNotNull);

      // Le système passe par `inactive` avant `paused` : la carte et la position sortent de
      // l'écran tant que Flutter dessine encore, donc avant l'image de l'aperçu des apps récentes.
      await sendLifecycle(tester, AppLifecycleState.inactive);
      expect(find.byKey(const ValueKey<String>('tracking-map-card')), findsNothing);
      expect(find.byKey(const ValueKey<String>('tracking-map-double')), findsNothing);

      await sendLifecycle(tester, AppLifecycleState.paused);

      expect(trackingState(container).position, isNull);
      expect(trackingState(container).positionLive, isFalse);
      expect(live.transports.first.commands.last, 'DISCONNECT');

      await sendLifecycle(tester, AppLifecycleState.resumed);
      expect(find.byKey(const ValueKey<String>('tracking-map-double')), findsNothing);
      live.serverConnected();
      await pumpFrames(tester);

      expect(live.subscribedDestinations, <String>[statusTopic, positionTopic]);
      expect(trackingState(container).position, isNull);
      expect(find.byKey(const ValueKey<String>('tracking-position-waiting')), findsOneWidget);

      live.serverPosition(messageId: 'p-2', recordedAt: '2026-12-18T10:45:00Z');
      await pumpFrames(tester);
      expect(trackingState(container).positionLive, isTrue);
      await unmount(tester);
    });

    testWidgets('fin de session : position effacée avec la course', (WidgetTester tester) async {
      final (ProviderContainer container, TrackingBackend _, LiveHarness live, MapRecorder _) =
          await pumpConnected(tester);
      live.serverPosition(messageId: 'p-1');
      await pumpFrames(tester);

      (container.read(sessionControllerProvider.notifier) as FakeSession).closeSession();
      await pumpFrames(tester);

      expect(trackingState(container).ride, isNull);
      expect(trackingState(container).position, isNull);
      expect(find.byKey(const ValueKey<String>('tracking-map-double')), findsNothing);
      await unmount(tester);
    });

    testWidgets('autre compte : l\'ancienne position n\'apparaît sur aucune image', (
      WidgetTester tester,
    ) async {
      final (ProviderContainer container, TrackingBackend backend, LiveHarness live, MapRecorder _) =
          await pumpConnected(tester);
      backend.listScript.add(ridePage(const <Map<String, Object?>>[]));
      live.serverPosition(messageId: 'p-1');
      await pumpFrames(tester);
      expect(find.byKey(const ValueKey<String>('tracking-map-double')), findsOneWidget);

      (container.read(sessionControllerProvider.notifier) as FakeSession).openSession(
        userId: 'u-2',
      );
      for (int frame = 0; frame < 30; frame++) {
        await tester.pump(const Duration(milliseconds: 16));
        expect(find.byKey(const ValueKey<String>('tracking-map-double')), findsNothing, reason: 'image $frame');
      }

      expect(trackingState(container).position, isNull);
      expect(trackingState(container).ride, isNull);
      await unmount(tester);
    });

    testWidgets('écran fermé : position effacée de la mémoire, direct fermé', (
      WidgetTester tester,
    ) async {
      final (ProviderContainer container, TrackingBackend _, LiveHarness live, MapRecorder _) =
          await pumpConnected(tester);
      live.serverPosition(messageId: 'p-1');
      await pumpFrames(tester);
      expect(trackingState(container).position, isNotNull);

      await unmount(tester);

      expect(trackingState(container).position, isNull);
      expect(trackingState(container).positionLive, isFalse);
      expect(live.last.commands.last, 'DISCONNECT');
    });
  });
}
