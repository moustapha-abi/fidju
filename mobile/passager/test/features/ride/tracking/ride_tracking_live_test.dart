import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:passager/features/ride/tracking/ride_tracking.dart';
import 'package:passager/features/ride/tracking/tracked_ride.dart';
import 'package:passager/l10n/generated/app_localizations.dart';

import '../order/support.dart' show FakeSession, pumpFrames, rideId;
import 'live_support.dart';
import 'support.dart';

final AppLocalizations fr = lookupAppLocalizations(const Locale('fr'));

const ValueKey<String> _title = ValueKey<String>('tracking-status');

const String _otherRideId = '0192b6f0-9999-7000-8000-000000000099';

/// Démarre le suivi d'une course `RECHERCHE` avec un direct sur faux canal.
///
/// [script] : réponses successives de `getRide` (la dernière se répète).
Future<(ProviderContainer, TrackingBackend, LiveHarness)> pumpLive(
  WidgetTester tester, {
  List<Object>? script,
  bool connectFails = false,
}) async {
  final TrackingBackend backend = TrackingBackend()
    ..rideScript.addAll(script ?? <Object>[trackedRideJson(status: 'RECHERCHE', revision: 1)]);
  final LiveHarness live = LiveHarness()
    ..connectFails = connectFails
    ..restCalls = (() => backend.rideCalls.length);
  final ProviderContainer container = await pumpTracking(
    tester,
    backend: backend,
    live: live.build,
  );
  addTearDown(live.client.dispose);
  return (container, backend, live);
}

TrackedRide? ride(ProviderContainer container) => container.read(rideTrackingProvider).ride;

/// Annonce un changement d'état de l'app au framework, comme le système.
Future<void> sendLifecycle(WidgetTester tester, AppLifecycleState state) async {
  final ByteData message = const StringCodec().encodeMessage('AppLifecycleState.${state.name}')!;
  await tester.binding.defaultBinaryMessenger.handlePlatformMessage(
    'flutter/lifecycle',
    message,
    (ByteData? _) {},
  );
  await pumpFrames(tester);
}

Finder title(String text) => find.descendant(of: find.byKey(_title), matching: find.text(text));

void main() {
  group('direct : abonnement', () {
    testWidgets('CONNECT avec le jeton, puis SUBSCRIBE à la course suivie, puis relecture REST', (
      WidgetTester tester,
    ) async {
      final (ProviderContainer _, TrackingBackend backend, LiveHarness live) = await pumpLive(
        tester,
      );

      expect(live.transports, hasLength(1));
      final StompFrame connect = live.last.frames.single;
      expect(connect.command, 'CONNECT');
      expect(connect.headers['Authorization'], 'Bearer jeton-test');
      expect(backend.rideCalls, hasLength(1), reason: 'lecture de départ, avant le direct');

      live.serverConnected();
      await pumpFrames(tester);

      final List<StompFrame> subscribes = live.last.frames
          .where((StompFrame f) => f.command == 'SUBSCRIBE')
          .toList();
      expect(subscribes, hasLength(1));
      expect(subscribes.single.headers['destination'], '/topic/rides/$rideId/status');
      // Section 5 : abonné d'abord, relu par REST ensuite.
      expect(live.restCallsAtSubscribe, <int>[1]);
      expect(backend.rideCalls, hasLength(2));
      await tester.pumpWidget(const SizedBox());
    });

    testWidgets('ni client branché ni direct : la relecture seule suit la course', (
      WidgetTester tester,
    ) async {
      final TrackingBackend backend = TrackingBackend()
        ..rideScript.addAll(<Object>[
          trackedRideJson(status: 'RECHERCHE', revision: 1),
          trackedRideJson(revision: 2, driver: driverJson()),
        ]);

      await pumpTracking(tester, backend: backend);
      await elapse(tester, pollInterval);

      expect(find.descendant(of: find.byKey(_title), matching: find.text(fr.trackingAcceptedTitle)), findsOneWidget);
    });
  });

  group('direct : messages et fusion par révision', () {
    testWidgets('RIDE_STATUS_CHANGED : le statut change aussitôt, sans attendre la relecture', (
      WidgetTester tester,
    ) async {
      final (ProviderContainer container, TrackingBackend backend, LiveHarness live) =
          await pumpLive(tester);
      live.serverConnected();
      await pumpFrames(tester);
      final int reads = backend.rideCalls.length;

      live.serverMessage(
        'RIDE_STATUS_CHANGED',
        trackedRideJson(
          status: 'ACCEPTEE',
          revision: 3,
          driver: driverJson(),
          vehicle: vehicleJson(),
        ),
        messageId: 'm-1',
        revision: 3,
      );
      await pumpFrames(tester);

      expect(title(fr.trackingAcceptedTitle), findsOneWidget);
      expect(ride(container)!.revision, 3);
      expect(find.text('Modou'), findsOneWidget);
      expect(backend.rideCalls, hasLength(reads), reason: 'aucune relecture pour un message');
      await tester.pumpWidget(const SizedBox());
    });

    testWidgets('RECHERCHE, DISPATCH_OPERATEUR puis ACCEPTEE en direct : l\'écran bascule seul', (
      WidgetTester tester,
    ) async {
      final (ProviderContainer container, TrackingBackend backend, LiveHarness live) =
          await pumpLive(tester);
      live.serverConnected();
      await pumpFrames(tester);
      expect(find.text(fr.trackingSearchingTitle), findsOneWidget);

      live.serverMessage(
        'RIDE_STATUS_CHANGED',
        trackedRideJson(status: 'DISPATCH_OPERATEUR', revision: 2),
        messageId: 'm-dispatch',
        revision: 2,
      );
      await pumpFrames(tester);
      expect(find.text(fr.trackingOperatorDispatchTitle), findsOneWidget);
      expect(find.text(fr.trackingSearchingTitle), findsNothing);

      live.serverMessage(
        'RIDE_STATUS_CHANGED',
        trackedRideJson(
          status: 'ACCEPTEE',
          revision: 3,
          driver: driverJson(),
          vehicle: vehicleJson(),
        ),
        messageId: 'm-accepted',
        revision: 3,
      );
      await pumpFrames(tester);
      expect(find.text(fr.trackingOperatorDispatchTitle), findsNothing);
      expect(title(fr.trackingAcceptedTitle), findsOneWidget);
      expect(ride(container)!.revision, 3);
      expect(backend.rideCalls, isNotEmpty);
      await tester.pumpWidget(const SizedBox());
    });

    testWidgets('message plus récent, puis réponse REST plus ancienne : la réponse est ignorée', (
      WidgetTester tester,
    ) async {
      final (ProviderContainer container, TrackingBackend backend, LiveHarness live) =
          await pumpLive(
            tester,
            script: <Object>[
              trackedRideJson(status: 'RECHERCHE', revision: 1),
              trackedRideJson(status: 'RECHERCHE', revision: 1),
              trackedRideJson(status: 'SUR_PLACE', revision: 4, driver: driverJson()),
            ],
          );
      live.serverConnected();
      await pumpFrames(tester);

      live.serverMessage(
        'RIDE_STATUS_CHANGED',
        trackedRideJson(status: 'EN_COURSE', revision: 5, driver: driverJson()),
        messageId: 'm-1',
        revision: 5,
      );
      await pumpFrames(tester);
      unawaited(container.read(rideTrackingProvider.notifier).refresh());
      await pumpFrames(tester);

      expect(backend.rideCalls, hasLength(3));
      expect(ride(container)!.status, 'EN_COURSE');
      expect(ride(container)!.revision, 5);
      expect(title(fr.trackingInProgressToTitle('Gare routière')), findsOneWidget);
      await tester.pumpWidget(const SizedBox());
    });

    testWidgets('réponse REST plus récente, puis message plus ancien : le message est ignoré', (
      WidgetTester tester,
    ) async {
      final (ProviderContainer container, TrackingBackend backend, LiveHarness live) =
          await pumpLive(
            tester,
            script: <Object>[
              trackedRideJson(status: 'RECHERCHE', revision: 1),
              trackedRideJson(status: 'RECHERCHE', revision: 1),
              trackedRideJson(status: 'EN_COURSE', revision: 6, driver: driverJson()),
            ],
          );
      live.serverConnected();
      await pumpFrames(tester);
      unawaited(container.read(rideTrackingProvider.notifier).refresh());
      await pumpFrames(tester);
      expect(ride(container)!.revision, 6);

      live.serverMessage(
        'RIDE_STATUS_CHANGED',
        trackedRideJson(status: 'ACCEPTEE', revision: 5, driver: driverJson()),
        messageId: 'm-old',
        revision: 5,
      );
      await pumpFrames(tester);
      expect(ride(container)!.status, 'EN_COURSE');
      expect(backend.rideCalls, hasLength(3));

      live.serverMessage(
        'RIDE_STATUS_CHANGED',
        trackedRideJson(status: 'TERMINEE', revision: 7, driver: driverJson()),
        messageId: 'm-new',
        revision: 7,
      );
      await pumpFrames(tester);
      expect(ride(container)!.status, 'TERMINEE');
      expect(ride(container)!.revision, 7);
      await tester.pumpWidget(const SizedBox());
    });

    testWidgets('révision égale à celle déjà appliquée : message ignoré', (
      WidgetTester tester,
    ) async {
      final (ProviderContainer container, TrackingBackend _, LiveHarness live) = await pumpLive(
        tester,
      );
      live.serverConnected();
      await pumpFrames(tester);
      expect(ride(container)!.revision, 1);

      live.serverMessage(
        'RIDE_STATUS_CHANGED',
        trackedRideJson(status: 'ACCEPTEE', revision: 1, driver: driverJson()),
        messageId: 'm-1',
        revision: 1,
      );
      await pumpFrames(tester);

      expect(ride(container)!.status, 'RECHERCHE');
      await tester.pumpWidget(const SizedBox());
    });

    testWidgets('un messageId déjà traité est écarté, même avec une révision plus grande', (
      WidgetTester tester,
    ) async {
      final (ProviderContainer container, TrackingBackend _, LiveHarness live) = await pumpLive(
        tester,
      );
      live.serverConnected();
      await pumpFrames(tester);

      live.serverMessage(
        'RIDE_UPDATED',
        trackedRideJson(status: 'RECHERCHE', revision: 4),
        messageId: 'm-dup',
        revision: 4,
      );
      live.serverMessage(
        'RIDE_UPDATED',
        trackedRideJson(status: 'RECHERCHE', revision: 8),
        messageId: 'm-dup',
        revision: 8,
      );
      await pumpFrames(tester);

      expect(ride(container)!.revision, 4);
      await tester.pumpWidget(const SizedBox());
    });

    testWidgets('types traités : RIDE_UPDATED et le cycle du paiement portant la course', (
      WidgetTester tester,
    ) async {
      final (ProviderContainer container, TrackingBackend _, LiveHarness live) = await pumpLive(
        tester,
      );
      live.serverConnected();
      await pumpFrames(tester);

      int revision = 1;
      for (final (String type, String status) in <(String, String)>[
        ('RIDE_UPDATED', 'ACCEPTEE'),
        ('PAYMENT_AWAITED', 'TERMINEE'),
        ('PAYMENT_STATUS_CHANGED', 'TERMINEE'),
        ('PAYMENT_TIMEOUT', 'TERMINEE'),
      ]) {
        revision++;
        live.serverMessage(
          type,
          trackedRideJson(status: status, revision: revision, driver: driverJson()),
          messageId: 'm-$type',
          revision: revision,
        );
        await pumpFrames(tester);

        expect(ride(container)!.revision, revision, reason: type);
        expect(ride(container)!.status, status, reason: type);
      }
      await tester.pumpWidget(const SizedBox());
    });

    testWidgets('type inconnu, message sans course, course d\'une autre course : ignorés', (
      WidgetTester tester,
    ) async {
      final (ProviderContainer container, TrackingBackend _, LiveHarness live) = await pumpLive(
        tester,
      );
      live.serverConnected();
      await pumpFrames(tester);

      live.serverMessage(
        'TYPE_DE_DEMAIN',
        trackedRideJson(status: 'EN_COURSE', revision: 20),
        messageId: 'm-1',
        revision: 20,
      );
      live.serverMessage('PAYMENT_STATUS_CHANGED', null, messageId: 'm-2');
      live.serverMessage(
        'RIDE_STATUS_CHANGED',
        trackedRideJson(id: _otherRideId, status: 'EN_COURSE', revision: 30),
        messageId: 'm-3',
        revision: 30,
      );
      live.serverMessage(
        'RIDE_STATUS_CHANGED',
        <String, Object?>{'id': rideId, 'status': 'EN_COURSE'},
        messageId: 'm-4',
        revision: 31,
      );
      await pumpFrames(tester);

      expect(ride(container)!.status, 'RECHERCHE');
      expect(ride(container)!.revision, 1);
      expect(live.client.status, StompStatus.connected);
      await tester.pumpWidget(const SizedBox());
    });

    testWidgets('un message efface le bandeau « pas de connexion » d\'une relecture échouée', (
      WidgetTester tester,
    ) async {
      final (ProviderContainer container, TrackingBackend _, LiveHarness live) = await pumpLive(
        tester,
        script: <Object>[const NetworkUnavailable(NetworkFailure.unreachable)],
      );
      live.serverConnected();
      await pumpFrames(tester);
      expect(find.text(fr.trackingOffline), findsOneWidget);

      live.serverMessage(
        'RIDE_STATUS_CHANGED',
        trackedRideJson(status: 'ACCEPTEE', revision: 3, driver: driverJson()),
        messageId: 'm-1',
        revision: 3,
      );
      await pumpFrames(tester);

      expect(find.text(fr.trackingOffline), findsNothing);
      expect(container.read(rideTrackingProvider).issue, isNull);
      await tester.pumpWidget(const SizedBox());
    });
  });

  group('direct : fin de course', () {
    for (final String status in <String>['PAYEE', 'ANNULEE']) {
      testWidgets('$status reçue en direct : désabonnement, connexion fermée, plus de relecture', (
        WidgetTester tester,
      ) async {
        final (ProviderContainer container, TrackingBackend backend, LiveHarness live) =
            await pumpLive(tester);
        live.serverConnected();
        await pumpFrames(tester);
        final int reads = backend.rideCalls.length;

        live.serverMessage(
          'RIDE_STATUS_CHANGED',
          trackedRideJson(status: status, revision: 9),
          messageId: 'm-end',
          revision: 9,
        );
        await pumpFrames(tester);

        expect(ride(container)!.status, status);
        expect(
          live.last.commands,
          <String>['CONNECT', 'SUBSCRIBE', 'UNSUBSCRIBE', 'DISCONNECT'],
        );
        expect(live.last.closed, isTrue);
        expect(live.client.status, StompStatus.stopped);
        await elapse(tester, const Duration(seconds: 90));
        expect(backend.rideCalls, hasLength(reads));
        expect(live.transports, hasLength(1), reason: 'aucune reconnexion');
        await tester.pumpWidget(const SizedBox());
      });
    }

    testWidgets('acceptée puis annulée par le chauffeur en direct : la ligne s\'affiche, un état plus ancien ne la retire pas', (
      WidgetTester tester,
    ) async {
      final (ProviderContainer container, TrackingBackend backend, LiveHarness live) =
          await pumpLive(tester);
      live.serverConnected();
      await pumpFrames(tester);
      live.serverMessage(
        'RIDE_STATUS_CHANGED',
        trackedRideJson(status: 'ACCEPTEE', revision: 3, driver: driverJson()),
        messageId: 'm-acc',
        revision: 3,
      );
      await pumpFrames(tester);
      expect(find.text(fr.trackingCancelledByDriver), findsNothing);

      live.serverMessage(
        'RIDE_STATUS_CHANGED',
        trackedRideJson(
          status: 'ANNULEE',
          revision: 4,
          cancellation: cancellationJson('DRIVER'),
        ),
        messageId: 'm-ann',
        revision: 4,
      );
      await pumpFrames(tester);
      expect(find.text(fr.trackingCancelledByDriver), findsOneWidget);
      expect(find.text(fr.trackingCancelledText), findsOneWidget);
      expect(find.textContaining(cancellationReasonProbe), findsNothing);

      container
          .read(rideTrackingProvider.notifier)
          .applyRide(TrackedRide.fromJson(trackedRideJson(revision: 3, driver: driverJson())));
      await pumpFrames(tester);
      expect(find.text(fr.trackingCancelledByDriver), findsOneWidget);
      await tester.pumpWidget(const SizedBox());
    });

    testWidgets('course close vue par la relecture : le direct est fermé', (
      WidgetTester tester,
    ) async {
      final (ProviderContainer container, TrackingBackend backend, LiveHarness live) =
          await pumpLive(
            tester,
            script: <Object>[trackedRideJson(status: 'PAYEE', revision: 4)],
          );

      expect(ride(container)!.status, 'PAYEE');
      expect(live.client.status, StompStatus.stopped);
      await elapse(tester, const Duration(seconds: 30));
      expect(backend.rideCalls, hasLength(1));
      expect(live.transports.length, lessThanOrEqualTo(1));
      await tester.pumpWidget(const SizedBox());
    });
  });

  group('repli par relecture REST', () {
    testWidgets('direct indisponible : la relecture continue au rythme normal', (
      WidgetTester tester,
    ) async {
      final (ProviderContainer container, TrackingBackend backend, LiveHarness live) =
          await pumpLive(
            tester,
            connectFails: true,
            script: <Object>[
              trackedRideJson(status: 'RECHERCHE', revision: 1),
              trackedRideJson(status: 'ACCEPTEE', revision: 2, driver: driverJson()),
              trackedRideJson(status: 'SUR_PLACE', revision: 3, driver: driverJson()),
            ],
          );
      expect(backend.rideCalls, hasLength(1));

      await elapse(tester, pollInterval);
      expect(backend.rideCalls, hasLength(2));
      expect(ride(container)!.status, 'ACCEPTEE');

      await elapse(tester, pollInterval);
      expect(backend.rideCalls, hasLength(3));
      expect(ride(container)!.status, 'SUR_PLACE');
      expect(live.client.status, StompStatus.waiting);
      await tester.pumpWidget(const SizedBox());
    });

    testWidgets('direct ouvert : relecture espacée de sécurité seulement', (
      WidgetTester tester,
    ) async {
      final (ProviderContainer _, TrackingBackend backend, LiveHarness live) = await pumpLive(
        tester,
      );
      live.serverConnected();
      await pumpFrames(tester);
      expect(backend.rideCalls, hasLength(2));

      await elapse(tester, const Duration(seconds: 30));
      expect(backend.rideCalls, hasLength(2), reason: 'le direct suffit');

      await elapse(tester, const Duration(seconds: 30));
      expect(backend.rideCalls, hasLength(3), reason: 'relecture de sécurité à 60 s');
      await tester.pumpWidget(const SizedBox());
    });

    testWidgets('direct coupé : la relecture reprend, puis le direct revient (abonné, puis relu)', (
      WidgetTester tester,
    ) async {
      final (ProviderContainer _, TrackingBackend backend, LiveHarness live) = await pumpLive(
        tester,
      );
      live.serverConnected();
      await pumpFrames(tester);
      expect(backend.rideCalls, hasLength(2));

      live.last.serverCloses();
      await pumpFrames(tester);
      final int afterCut = backend.rideCalls.length;
      await elapse(tester, pollInterval);
      expect(backend.rideCalls.length, greaterThan(afterCut), reason: 'repli REST');

      expect(live.transports, hasLength(2), reason: 'reconnexion automatique');
      final int beforeBack = backend.rideCalls.length;
      live.serverConnected();
      await pumpFrames(tester);

      expect(live.last.commands, <String>['CONNECT', 'SUBSCRIBE']);
      expect(backend.rideCalls.length, beforeBack + 1, reason: 'relecture après le réabonnement');
      expect(live.restCallsAtSubscribe.last, beforeBack);
      await tester.pumpWidget(const SizedBox());
    });

    testWidgets('relecture en cours quand le direct s\'ouvre : une autre repart derrière', (
      WidgetTester tester,
    ) async {
      final Completer<ApiResponse> held = Completer<ApiResponse>();
      final (ProviderContainer container, TrackingBackend backend, LiveHarness live) =
          await pumpLive(
            tester,
            script: <Object>[
              held,
              trackedRideJson(status: 'ACCEPTEE', revision: 3, driver: driverJson()),
            ],
          );
      expect(backend.rideCalls, hasLength(1));

      live.serverConnected();
      await pumpFrames(tester);
      expect(backend.rideCalls, hasLength(1), reason: 'la première lecture n\'est pas rendue');

      held.complete(
        ApiResponse(
          status: 200,
          headers: const <String, String>{},
          json: trackedRideJson(status: 'RECHERCHE', revision: 1),
        ),
      );
      await pumpFrames(tester);

      expect(backend.rideCalls, hasLength(2), reason: 'relecture faite après l\'abonnement');
      expect(ride(container)!.status, 'ACCEPTEE');
      await tester.pumpWidget(const SizedBox());
    });

    testWidgets('relecture différée abandonnée si l\'app passe en arrière-plan avant la fin de la lecture', (
      WidgetTester tester,
    ) async {
      final Completer<ApiResponse> held = Completer<ApiResponse>();
      final (ProviderContainer _, TrackingBackend backend, LiveHarness live) = await pumpLive(
        tester,
        script: <Object>[held],
      );
      expect(backend.rideCalls, hasLength(1));

      live.serverConnected();
      await pumpFrames(tester);
      await sendLifecycle(tester, AppLifecycleState.paused);

      held.complete(
        ApiResponse(
          status: 200,
          headers: const <String, String>{},
          json: trackedRideJson(status: 'RECHERCHE', revision: 1),
        ),
      );
      await pumpFrames(tester);

      expect(backend.rideCalls, hasLength(1), reason: 'aucune relecture après la suspension');
      await tester.pumpWidget(const SizedBox());
    });
  });

  group('arrière-plan et premier plan', () {
    testWidgets('arrière-plan : relecture suspendue et direct fermé ; premier plan : reprise', (
      WidgetTester tester,
    ) async {
      final (ProviderContainer _, TrackingBackend backend, LiveHarness live) = await pumpLive(
        tester,
      );
      live.serverConnected();
      await pumpFrames(tester);
      final int reads = backend.rideCalls.length;

      await sendLifecycle(tester, AppLifecycleState.paused);

      expect(live.client.status, StompStatus.stopped);
      expect(live.transports.first.closed, isTrue);
      expect(live.transports.first.commands.last, 'DISCONNECT');
      await elapse(tester, const Duration(seconds: 120));
      expect(backend.rideCalls, hasLength(reads), reason: 'aucune relecture en arrière-plan');
      expect(live.transports, hasLength(1), reason: 'aucune reconnexion en arrière-plan');

      await sendLifecycle(tester, AppLifecycleState.resumed);

      expect(backend.rideCalls, hasLength(reads + 1), reason: 'relecture immédiate au retour');
      expect(live.transports, hasLength(2));
      expect(live.last.commands, <String>['CONNECT']);
      live.serverConnected();
      await pumpFrames(tester);
      expect(live.last.commands, <String>['CONNECT', 'SUBSCRIBE']);
      expect(backend.rideCalls, hasLength(reads + 2), reason: 'relecture après le réabonnement');
      await tester.pumpWidget(const SizedBox());
    });

    testWidgets('« inactive » (volet, appel) ne suspend rien', (WidgetTester tester) async {
      final (ProviderContainer _, TrackingBackend backend, LiveHarness live) = await pumpLive(
        tester,
      );
      live.serverConnected();
      await pumpFrames(tester);

      await sendLifecycle(tester, AppLifecycleState.inactive);

      expect(live.client.status, StompStatus.connected);
      expect(live.transports, hasLength(1));
      expect(backend.rideCalls, hasLength(2));
      await tester.pumpWidget(const SizedBox());
    });

    testWidgets('sans client de direct, l\'arrière-plan suspend aussi la relecture', (
      WidgetTester tester,
    ) async {
      final TrackingBackend backend = TrackingBackend()
        ..rideScript.add(trackedRideJson(status: 'RECHERCHE', revision: 1));
      await pumpTracking(tester, backend: backend);
      expect(backend.rideCalls, hasLength(1));

      await sendLifecycle(tester, AppLifecycleState.paused);
      await elapse(tester, pollInterval * 4);
      expect(backend.rideCalls, hasLength(1));

      await sendLifecycle(tester, AppLifecycleState.resumed);
      expect(backend.rideCalls, hasLength(2));
      await elapse(tester, pollInterval);
      expect(backend.rideCalls, hasLength(3));
    });

    testWidgets('l\'écran fermé : le direct est fermé et ne repart pas', (
      WidgetTester tester,
    ) async {
      final (ProviderContainer _, TrackingBackend backend, LiveHarness live) = await pumpLive(
        tester,
      );
      live.serverConnected();
      await pumpFrames(tester);

      await tester.pumpWidget(const SizedBox());
      await elapse(tester, const Duration(seconds: 90));

      expect(live.client.status, StompStatus.stopped);
      expect(live.transports, hasLength(1));
      expect(backend.rideCalls, hasLength(2));
    });
  });

  group('direct : refus du serveur (section 5, étape 3)', () {
    testWidgets('ACCOUNT_DISABLED : comportement existant du compte désactivé, sans reconnexion', (
      WidgetTester tester,
    ) async {
      final (ProviderContainer container, TrackingBackend backend, LiveHarness live) =
          await pumpLive(tester);
      final FakeSession session = container.read(sessionControllerProvider.notifier) as FakeSession;
      live.serverConnected();
      await pumpFrames(tester);

      live.serverError('ACCOUNT_DISABLED');
      await pumpFrames(tester);

      expect(session.ended, <SessionEndReason>[SessionEndReason.accountDisabled]);
      expect(container.read(rideTrackingProvider).issue, TrackingIssue.accountDisabled);
      expect(find.text(fr.trackingAccountDisabled), findsOneWidget);
      final int reads = backend.rideCalls.length;
      await elapse(tester, const Duration(seconds: 120));
      expect(live.transports, hasLength(1), reason: 'aucune reconnexion');
      expect(backend.rideCalls, hasLength(reads));
      expect(live.client.status, StompStatus.stopped);
      await tester.pumpWidget(const SizedBox());
    });

    testWidgets('TOKEN_EXPIRED : jeton renouvelé, reconnexion, réabonnement', (
      WidgetTester tester,
    ) async {
      final (ProviderContainer container, TrackingBackend _, LiveHarness live) = await pumpLive(
        tester,
      );
      final FakeSession session = container.read(sessionControllerProvider.notifier) as FakeSession;
      live.serverConnected();
      await pumpFrames(tester);

      live.serverError('TOKEN_EXPIRED');
      await pumpFrames(tester);

      expect(session.renewals, 1);
      expect(session.ended, isEmpty);
      expect(live.transports, hasLength(2));
      live.serverConnected();
      await pumpFrames(tester);
      expect(live.last.commands, <String>['CONNECT', 'SUBSCRIBE']);
      await tester.pumpWidget(const SizedBox());
    });

    testWidgets('TOKEN_EXPIRED, renouvellement refusé : état « session expirée » existant', (
      WidgetTester tester,
    ) async {
      final (ProviderContainer container, TrackingBackend _, LiveHarness live) = await pumpLive(
        tester,
      );
      final FakeSession session = container.read(sessionControllerProvider.notifier) as FakeSession;
      live.serverConnected();
      await pumpFrames(tester);
      session.renewalSucceeds = false;

      live.serverError('TOKEN_EXPIRED');
      await pumpFrames(tester);

      expect(session.ended, <SessionEndReason>[SessionEndReason.unauthorized]);
      expect(container.read(rideTrackingProvider).issue, TrackingIssue.sessionExpired);
      expect(find.text(fr.trackingSessionExpired), findsOneWidget);
      await elapse(tester, const Duration(seconds: 120));
      expect(live.transports, hasLength(1));
      await tester.pumpWidget(const SizedBox());
    });

    testWidgets('UNAUTHENTICATED après renouvellement : session expirée', (
      WidgetTester tester,
    ) async {
      final (ProviderContainer container, TrackingBackend _, LiveHarness live) = await pumpLive(
        tester,
      );
      final FakeSession session = container.read(sessionControllerProvider.notifier) as FakeSession;

      live.serverError('UNAUTHENTICATED');
      await pumpFrames(tester);
      expect(session.renewals, 1);
      expect(live.transports, hasLength(2));
      expect(session.ended, isEmpty);

      live.serverError('UNAUTHENTICATED');
      await pumpFrames(tester);

      expect(session.renewals, 1);
      expect(session.ended, <SessionEndReason>[SessionEndReason.unauthorized]);
      expect(find.text(fr.trackingSessionExpired), findsOneWidget);
      await tester.pumpWidget(const SizedBox());
    });
  });
}
