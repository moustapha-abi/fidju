import 'dart:async';
import 'dart:convert';

import 'package:chauffeur/features/offer/offer_controller.dart';
import 'package:chauffeur/features/offer/offer_host.dart';
import 'package:chauffeur/features/offer/offer_live.dart';
import 'package:chauffeur/features/offer/offer_models.dart';
import 'package:chauffeur/features/offer/widgets/offer_outcome_notice.dart';
import 'package:chauffeur/features/ride/ride_controller.dart';
import 'package:chauffeur/features/ride/ride_gateway.dart';
import 'package:chauffeur/features/ride/ride_models.dart';
import 'package:chauffeur/features/ride/ride_screen.dart';
import 'package:chauffeur/features/ride/ride_state.dart';
import 'package:chauffeur/features/service/shift_models.dart';
import 'package:chauffeur/features/session/session_end_guard.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';

import '../ride/ride_fakes.dart' as rd show FakeRideGateway, demoRide;
import '../service/service_fakes.dart' as svc show FakeShiftGateway, demoShift, demoVehicle, pumpService;
import 'offer_fakes.dart';
import 'offer_host_test.dart' show ControlledNetwork;

/// Faux canal du direct : garde ce que le client écrit, rend ce que le « serveur » envoie.
class _Transport implements StompTransport {
  final StreamController<String> _incoming = StreamController<String>();
  final List<String> sent = <String>[];
  bool closed = false;

  @override
  Stream<String> get incoming => _incoming.stream;

  @override
  void send(String data) => sent.add(data);

  @override
  Future<void> close() async {
    closed = true;
  }

  List<StompFrame> get frames {
    final StompFrameDecoder decoder = StompFrameDecoder();
    return <StompFrame>[for (final String text in sent) ...decoder.add(text)];
  }

  List<String> get commands => frames.map((StompFrame f) => f.command).toList();

  void serverSends(StompFrame frame) => _incoming.add(frame.encode());

  void serverCloses() => unawaited(_incoming.close());
}

class _InertTimer implements Timer {
  @override
  void cancel() {}

  @override
  bool get isActive => false;

  @override
  int get tick => 0;
}

class _Auth implements StompAuth {
  /// Motifs de fin de session reçus pour un téléphone refusé par le direct.
  final List<SessionEndReason> tabletRefusals = <SessionEndReason>[];

  @override
  Future<StompCredentials?> credentials() async =>
      const StompCredentials(token: 'jeton-test', epoch: 1, tokenVersion: 0);

  @override
  Future<bool> renew(StompCredentials used) async => true;

  @override
  Future<void> sessionRefused(StompCredentials used) async {}

  @override
  Future<void> accountDisabled(StompCredentials used) async {}

  @override
  Future<void> tabletRefused(StompCredentials used, SessionEndReason reason) async =>
      tabletRefusals.add(reason);
}

/// Branchement du direct à l'écran Disponible (L1-DSP-01, partie mobile chauffeur 3) :
/// abonnement à `/user/queue/dispatch/offers`, proposition et fin reçues en direct, rattrapage
/// REST relancé à chaque connexion, désabonnement à la fermeture de l'écran.
void main() {
  final AppLocalizations fr = frTexts();

  late FakeOfferGateway offers;
  late StompClient client;
  late _Auth auth;
  late List<_Transport> transports;
  late rd.FakeRideGateway rides;
  late svc.FakeShiftGateway shifts;

  setUp(() {
    shifts = svc.FakeShiftGateway(context: ServiceContext(openShift: svc.demoShift()));
    offers = FakeOfferGateway()..current = null;
    transports = <_Transport>[];
    // Même identifiant que celui du message : la relecture exige le même `id`.
    rides = rd.FakeRideGateway(ride: rd.demoRide(id: demoRideId));
    auth = _Auth();
    client = StompClient(
      url: Uri.parse('wss://api.test/ws'),
      auth: auth,
      connect: (Uri url) async {
        final _Transport transport = _Transport();
        transports.add(transport);
        return transport;
      },
      timers: (Duration delay, void Function() callback) => _InertTimer(),
    );
  });

  tearDown(() => unawaited(client.dispose()));

  List<Override> extra() => <Override>[
    offerClockProvider.overrideWithValue(() => demoNow),
    offerTimerFactoryProvider.overrideWithValue(
      (Duration period, void Function(Timer timer) callback) => FakeTimer(),
    ),
    rideGatewayProvider.overrideWithValue(rides),
    rideClockProvider.overrideWithValue(() => demoNow),
    offerLiveClientProvider.overrideWithValue(client),
  ];

  Future<void> settle(WidgetTester tester) async {
    await tester.runAsync(() => pumpEventQueue());
    await tester.pumpAndSettle();
  }

  test('téléphone refusé par le direct : même fin de session que le 403 REST, sans reconnexion', () async {
    for (final (String code, SessionEndReason reason, String? screen) in <(String, SessionEndReason, String?)>[
      ('TABLET_REVOKED', SessionEndReason.tabletRevoked, deviceDisabledLocation),
      ('TABLET_IDENTITY_REQUIRED', SessionEndReason.tabletIdentityRequired, null),
    ]) {
      auth.tabletRefusals.clear();
      transports.clear();
      final StompClient live = StompClient(
        url: Uri.parse('wss://api.test/ws'),
        auth: auth,
        connect: (Uri url) async {
          final _Transport transport = _Transport();
          transports.add(transport);
          return transport;
        },
        timers: (Duration delay, void Function() callback) => _InertTimer(),
      );
      live.start();
      await pumpEventQueue();
      transports.last.serverSends(
        const StompFrame('CONNECTED', headers: <String, String>{'version': '1.2'}),
      );
      await pumpEventQueue();

      transports.last.serverSends(StompFrame('ERROR', headers: <String, String>{'message': code}));
      await pumpEventQueue();

      expect(live.status, StompStatus.stopped, reason: code);
      expect(transports, hasLength(1), reason: code);
      expect(auth.tabletRefusals, <SessionEndReason>[reason], reason: code);
      expect(sessionEndLocation(SessionExpired(auth.tabletRefusals.single)), screen, reason: code);
      await live.dispose();
    }
  });

  Future<ProviderContainer> pumpAvailable(WidgetTester tester, {NetworkStatus? network}) async {
    final ProviderContainer container = await svc.pumpService(
      tester,
      shifts,
      offers: offers,
      network: network,
      extra: extra(),
    );
    await settle(tester);
    return container;
  }

  /// Le serveur répond `CONNECTED` sur le dernier canal.
  Future<void> connected(WidgetTester tester) async {
    transports.last.serverSends(
      const StompFrame('CONNECTED', headers: <String, String>{'version': '1.2'}),
    );
    await settle(tester);
  }

  Future<void> serverMessage(WidgetTester tester, String type, Map<String, Object?> data, String id) async {
    final _Transport transport = transports.last;
    final StompFrame subscribe = transport.frames.firstWhere((StompFrame f) => f.command == 'SUBSCRIBE');
    transport.serverSends(
      StompFrame(
        'MESSAGE',
        headers: <String, String>{
          'subscription': subscribe.headers['id']!,
          'destination': offerQueueDestination,
          'message-id': 'm-$id',
        },
        body: jsonEncode(<String, Object?>{
          'type': type,
          'messageId': id,
          'sentAt': demoNow.toIso8601String(),
          'data': data,
        }),
      ),
    );
    await settle(tester);
  }

  Map<String, Object?> pendingOffer() => offerJson(
    extra: <String, Object?>{'expiresAt': demoNow.add(const Duration(minutes: 5)).toIso8601String()},
  );

  Future<void> receiveOffer(WidgetTester tester, String messageId) =>
      serverMessage(tester, 'DISPATCH_OFFER', <String, Object?>{'offer': pendingOffer()}, messageId);

  Finder button(String label) => find.widgetWithText(TextButton, label);

  testWidgets('s\'abonne à la file des propositions avec le jeton, sans envoyer autre chose', (tester) async {
    await pumpAvailable(tester);
    await connected(tester);

    final _Transport transport = transports.single;
    expect(transport.commands.take(2), <String>['CONNECT', 'SUBSCRIBE']);
    expect(transport.frames.first.headers['Authorization'], 'Bearer jeton-test');
    final StompFrame subscribe = transport.frames.firstWhere((StompFrame f) => f.command == 'SUBSCRIBE');
    expect(subscribe.headers['destination'], '/user/queue/dispatch/offers');
    expect(transport.commands, isNot(contains('SEND')));
    expect(client.status, StompStatus.connected);
  });

  testWidgets('une proposition reçue pendant que le chauffeur reste sur Disponible ouvre « Course proposée »', (tester) async {
    await pumpAvailable(tester);
    await connected(tester);
    expect(find.text(fr.serviceAvailableTitle), findsOneWidget);
    expect(find.text(fr.offerTitle), findsNothing);

    await receiveOffer(tester, 'm-offre-1');

    expect(find.text(fr.offerTitle), findsOneWidget);
    expect(find.text('Boucotte, près de la pharmacie'), findsOneWidget);
    expect(button(fr.offerAccept), findsOneWidget);
    expect(button(fr.offerDecline), findsOneWidget);
  });

  testWidgets('doublon avec le rattrapage REST : une seule proposition, jamais rejouée', (tester) async {
    offers.current = CurrentOffer(
      offer: DispatchOffer.tryParse(pendingOffer())!,
    );
    await pumpAvailable(tester);
    await connected(tester);
    expect(find.text(fr.offerTitle), findsOneWidget);

    await receiveOffer(tester, 'm-offre-2');

    expect(find.text(fr.offerTitle), findsOneWidget);
    expect(button(fr.offerAccept), findsOneWidget);
    expect(find.byType(OfferOutcomeNotice), findsNothing);
  });

  testWidgets('DISPATCH_OFFER_CLOSED EXPIRED : message de fin sur Disponible, puis retour automatique', (tester) async {
    await pumpAvailable(tester);
    await connected(tester);
    await receiveOffer(tester, 'm-offre-3');
    expect(find.text(fr.offerTitle), findsOneWidget);

    await serverMessage(tester, 'DISPATCH_OFFER_CLOSED', <String, Object?>{
      'offerId': demoOfferId,
      'rideId': demoRideId,
      'status': 'EXPIRED',
    }, 'm-fin-1');

    expect(find.text(fr.offerTitle), findsNothing);
    expect(find.byType(OfferOutcomeNotice), findsOneWidget);
    expect(find.text(fr.serviceAvailableTitle), findsOneWidget);

    await tester.pump(offerNoticeDuration);
    await settle(tester);
    expect(find.byType(OfferOutcomeNotice), findsNothing);
    expect(find.text(fr.offerTitle), findsNothing);
  });

  testWidgets('un type inconnu est ignoré, sans erreur', (tester) async {
    await pumpAvailable(tester);
    await connected(tester);

    await serverMessage(tester, 'TYPE_DE_DEMAIN', <String, Object?>{'x': 1}, 'm-inconnu');

    expect(find.text(fr.serviceAvailableTitle), findsOneWidget);
    expect(tester.takeException(), isNull);
  });

  testWidgets('à chaque connexion, le rattrapage REST est relancé (première connexion et reconnexion)', (tester) async {
    final ControlledNetwork network = ControlledNetwork();
    addTearDown(network.changes.close);
    await pumpAvailable(tester, network: network);
    final int beforeConnect = offers.loadCount;

    await connected(tester);
    expect(offers.loadCount, greaterThan(beforeConnect), reason: 'relecture à la première connexion');

    // Coupure : le serveur ferme ; une proposition émise pendant la coupure est perdue.
    transports.last.serverCloses();
    await settle(tester);
    expect(client.status, StompStatus.waiting);
    offers.current = CurrentOffer(offer: DispatchOffer.tryParse(pendingOffer())!);
    final int beforeReconnect = offers.loadCount;

    // Retour du réseau : reconnexion immédiate, abonnement renvoyé, puis relecture.
    network.changes.add(true);
    await settle(tester);
    expect(transports, hasLength(2));
    await connected(tester);

    expect(transports.last.commands, containsAllInOrder(<String>['CONNECT', 'SUBSCRIBE']));
    expect(offers.loadCount, greaterThan(beforeReconnect));
    expect(find.text(fr.offerTitle), findsOneWidget, reason: 'la proposition manquée est retrouvée');
  });

  testWidgets('en quittant l\'écran (fin de service, fin de session) : désabonné et connexion fermée', (tester) async {
    await pumpAvailable(tester);
    await connected(tester);
    final _Transport transport = transports.single;

    await tester.pumpWidget(const SizedBox.shrink());
    await settle(tester);

    expect(transport.commands, contains('UNSUBSCRIBE'));
    expect(transport.commands.last, 'DISCONNECT');
    expect(client.status, StompStatus.stopped);
    expect(client.stopReason, StompStopReason.requested);
  });

  testWidgets('sans client branché : rattrapage REST seul, aucune connexion', (tester) async {
    offers.current = CurrentOffer(offer: DispatchOffer.tryParse(pendingOffer())!);
    final ProviderContainer container = await svc.pumpService(
      tester,
      svc.FakeShiftGateway(context: ServiceContext(openShift: svc.demoShift())),
      offers: offers,
      extra: <Override>[
        offerClockProvider.overrideWithValue(() => demoNow),
        offerTimerFactoryProvider.overrideWithValue(
          (Duration period, void Function(Timer timer) callback) => FakeTimer(),
        ),
        rideGatewayProvider.overrideWithValue(rd.FakeRideGateway()),
        rideClockProvider.overrideWithValue(() => demoNow),
      ],
    );
    await settle(tester);

    expect(container.read(offerLiveClientProvider), isNull);
    expect(find.text(fr.offerTitle), findsOneWidget);
    expect(transports, isEmpty);
  });

  group('course attribuée par l\'opérateur (RIDE_ASSIGNED)', () {
    Map<String, Object?> assignedData({int revision = 5, Object? ride = _absent}) => <String, Object?>{
      'rideId': demoRideId,
      'revision': revision,
      'assignedBy': <String, Object?>{'userId': '0192b5a0-aaaa-7000-8000-00000000000a', 'role': 'OPERATOR'},
      'ride': identical(ride, _absent)
          ? <String, Object?>{'id': demoRideId, 'status': 'ACCEPTEE', 'revision': revision}
          : ride,
    };

    testWidgets('sur Disponible : la course s\'ouvre à « Vers le passager »', (tester) async {
      await pumpAvailable(tester);
      await connected(tester);
      expect(find.text(fr.serviceAvailableTitle), findsOneWidget);

      await serverMessage(tester, 'RIDE_ASSIGNED', assignedData(), 'm-attrib-1');

      expect(find.text(fr.rideStatusToPassenger), findsWidgets);
      expect(find.text(fr.serviceAvailableTitle), findsNothing);
      expect(find.text(fr.offerTitle), findsNothing);
      expect(tester.takeException(), isNull);
    });

    testWidgets('même messageId ou même révision : ouverte une fois', (tester) async {
      final ProviderContainer container = await pumpAvailable(tester);
      await connected(tester);
      await serverMessage(tester, 'RIDE_ASSIGNED', assignedData(), 'm-attrib-2');
      expect(find.text(fr.rideStatusToPassenger), findsWidgets);
      final OfferController controller = container.read(offerControllerProvider.notifier);
      await controller.acknowledge();
      await settle(tester);
      expect(find.text(fr.rideStatusToPassenger), findsNothing);

      // Même messageId : écarté par le client STOMP.
      await serverMessage(tester, 'RIDE_ASSIGNED', assignedData(), 'm-attrib-2');
      // Autre messageId, même révision : écarté par le contrôleur.
      await serverMessage(tester, 'RIDE_ASSIGNED', assignedData(), 'm-attrib-3');

      expect(find.text(fr.rideStatusToPassenger), findsNothing);
      expect(find.text(fr.serviceAvailableTitle), findsOneWidget);
    });

    testWidgets('mal formé : ignoré sans plantage, la course est relue par le rattrapage REST', (tester) async {
      // La relecture `getRide` rend une course qui n'est pas (ou plus) `ACCEPTEE`.
      rides.ride = rd.demoRide(id: demoRideId, status: RideStatus.inProgress);
      await pumpAvailable(tester);
      await connected(tester);
      final int loads = offers.loadCount;

      await serverMessage(tester, 'RIDE_ASSIGNED', assignedData(ride: <String, Object?>{'status': 'EN_COURSE'}), 'm-mal-1');
      await serverMessage(tester, 'RIDE_ASSIGNED', <String, Object?>{'rideId': 12, 'revision': 1}, 'm-mal-2');

      expect(tester.takeException(), isNull);
      expect(find.text(fr.serviceAvailableTitle), findsOneWidget);
      expect(find.text(fr.rideStatusToPassenger), findsNothing);
      expect(offers.loadCount, greaterThan(loads), reason: 'rattrapage REST relancé pour le premier');
    });

    /// Message illisible : la course attribuée est la course en cours du service ([current]) ou le
    /// cœur n'en connaît plus (la course a été quittée entre-temps).
    Future<void> malformed(WidgetTester tester, String id, {int revision = 3, bool current = true}) {
      shifts.context = ServiceContext(
        openShift: Shift(
          id: '11111111-2222-4333-8444-555555555555',
          startedAt: demoNow,
          vehicle: svc.demoVehicle,
          startOdometerKm: 12486,
          currentRideId: current ? demoRideId : null,
        ),
      );
      return serverMessage(
        tester,
        'RIDE_ASSIGNED',
        assignedData(revision: revision, ride: <String, Object?>{'status': 'EN_COURSE'}),
        id,
      );
    }

    testWidgets('mal formé, course relue `ACCEPTEE` : la course s\'ouvre à « Vers le passager »', (tester) async {
      await pumpAvailable(tester);
      await connected(tester);

      await malformed(tester, 'm-relue-1');

      expect(rides.loaded, contains(demoRideId));
      expect(find.text(fr.rideStatusToPassenger), findsWidgets);
      expect(find.text(fr.serviceAvailableTitle), findsNothing);
      expect(tester.takeException(), isNull);
    });

    final Map<String, void Function(rd.FakeRideGateway)> refusals = <String, void Function(rd.FakeRideGateway)>{
      'autre statut': (g) => g.ride = rd.demoRide(id: demoRideId, status: RideStatus.completed),
      'autre identifiant': (g) =>
          g.ride = const DriverRide(id: 'autre-course', status: RideStatus.accepted, revision: 3),
      '404': (g) => g.loadError = const ApiProblem(status: 404, code: 'RESOURCE_NOT_FOUND'),
      'hors réseau': (g) => g.loadError = const NetworkUnavailable(NetworkFailure.unreachable),
      'réponse illisible': (g) => g.loadError = const UnexpectedRideResponse(),
    };
    for (final MapEntry<String, void Function(rd.FakeRideGateway)> entry in refusals.entries) {
      testWidgets('mal formé, relecture (${entry.key}) : rien n\'est ouvert, sans plantage', (tester) async {
        entry.value(rides);
        await pumpAvailable(tester);
        await connected(tester);

        await malformed(tester, 'm-relue-x');

        expect(rides.loaded, contains(demoRideId));
        expect(find.text(fr.serviceAvailableTitle), findsOneWidget);
        expect(find.text(fr.rideStatusToPassenger), findsNothing);
        expect(tester.takeException(), isNull);
        // Lecture en échec sans réponse du cœur : la course reste à retrouver, « Actualiser » le dit.
        final bool failed = entry.key == 'hors réseau' || entry.key == 'réponse illisible';
        expect(find.text(fr.offerRefresh), failed ? findsOneWidget : findsNothing);
      });
    }

    testWidgets('mal formé, course relue en cours (EN_COURSE) : elle s\'ouvre aussi, comme une attribution manquée', (tester) async {
      rides.ride = rd.demoRide(id: demoRideId, status: RideStatus.inProgress);
      await pumpAvailable(tester);
      await connected(tester);

      await malformed(tester, 'm-relue-en-cours');

      expect(find.byType(RideScreen), findsOneWidget);
      expect(tester.takeException(), isNull);
    });

    testWidgets('mal formé deux fois, course relue `ACCEPTEE` : ouverte une seule fois', (tester) async {
      final ProviderContainer container = await pumpAvailable(tester);
      await connected(tester);
      await malformed(tester, 'm-relue-2');
      expect(find.byType(RideScreen), findsOneWidget);
      // Course quittée : le cœur n'a plus de course en cours pour ce chauffeur.
      shifts.context = ServiceContext(openShift: svc.demoShift());
      await container.read(offerControllerProvider.notifier).acknowledge();
      await settle(tester);

      // Le cœur n'a plus de course en cours pour ce chauffeur : le message en double n'ouvre rien.
      await malformed(tester, 'm-relue-3', current: false);

      expect(find.byType(RideScreen), findsNothing);
      expect(find.text(fr.serviceAvailableTitle), findsOneWidget);
    });

    testWidgets('mal formé, réponse arrivée après la fin de session : écartée', (tester) async {
      final Completer<void> gate = Completer<void>();
      rides.loadGate = gate;
      final ProviderContainer container = await pumpAvailable(tester);
      await connected(tester);
      await malformed(tester, 'm-relue-4');
      expect(rides.loaded, contains(demoRideId));

      container.invalidate(offerControllerProvider);
      await settle(tester);
      gate.complete();
      await settle(tester);

      expect(container.read(offerControllerProvider).rideId, isNull);
      expect(find.byType(RideScreen), findsNothing);
      expect(tester.takeException(), isNull);
    });

    testWidgets('proposition affichée : l\'écran n\'est pas écrasé', (tester) async {
      offers.current = CurrentOffer(offer: DispatchOffer.tryParse(pendingOffer())!);
      await pumpAvailable(tester);
      await connected(tester);
      expect(find.text(fr.offerTitle), findsOneWidget);

      await serverMessage(tester, 'RIDE_ASSIGNED', assignedData(), 'm-attrib-4');

      expect(find.text(fr.offerTitle), findsOneWidget);
      expect(button(fr.offerAccept), findsOneWidget);
      expect(find.text(fr.rideStatusToPassenger), findsNothing);
    });

    testWidgets('course déjà ouverte : aucun second écran pour la même course', (tester) async {
      await pumpAvailable(tester);
      await connected(tester);
      await serverMessage(tester, 'RIDE_ASSIGNED', assignedData(), 'm-attrib-5');
      final int screens = find.text(fr.rideStatusToPassenger).evaluate().length;
      expect(screens, greaterThan(0));

      await serverMessage(tester, 'RIDE_ASSIGNED', assignedData(revision: 6), 'm-attrib-6');

      expect(find.text(fr.rideStatusToPassenger).evaluate().length, screens);
      expect(find.byType(RideScreen), findsOneWidget);
    });

    testWidgets('fin de session ou changement de compte : la course attribuée ne survit pas', (tester) async {
      final ProviderContainer container = await pumpAvailable(tester);
      await connected(tester);
      await serverMessage(tester, 'RIDE_ASSIGNED', assignedData(), 'm-attrib-7');
      expect(container.read(offerControllerProvider).rideId, demoRideId);

      container.invalidate(offerControllerProvider);
      await settle(tester);

      expect(container.read(offerControllerProvider).rideId, isNull);
    });
  });

  group('course gardée après un échec de lecture, direct connecté (#642)', () {
    const Duration tick = Duration(seconds: 5);

    Future<ProviderContainer> openRide(WidgetTester tester) async {
      final ProviderContainer container = await pumpAvailable(tester);
      await connected(tester);
      await serverMessage(
        tester,
        'RIDE_ASSIGNED',
        <String, Object?>{
          'rideId': demoRideId,
          'revision': 5,
          'assignedBy': <String, Object?>{'userId': '0192b5a0-aaaa-7000-8000-00000000000a', 'role': 'OPERATOR'},
          'ride': <String, Object?>{'id': demoRideId, 'status': 'ACCEPTEE', 'revision': 5},
        },
        'm-garde-1',
      );
      expect(find.byType(RideScreen), findsOneWidget);
      return container;
    }

    Future<void> after(WidgetTester tester, Duration d) async {
      await tester.pump(d);
      await settle(tester);
    }

    testWidgets('503 : « Actualiser », relecture toutes les 5 s jusqu\'à une lecture réussie, puis arrêt', (tester) async {
      final ProviderContainer container = await openRide(tester);
      rides.loadError = const ApiProblem(status: 503);
      await container.read(rideControllerProvider.notifier).reload();
      await settle(tester);
      expect(container.read(rideControllerProvider).readFailed, isTrue);
      expect(find.text(fr.rideFailureUnexpected), findsOneWidget);
      expect(find.text(fr.rideOfflineBanner), findsNothing);
      expect(find.text(fr.rideRefresh), findsOneWidget);

      int loads = rides.loaded.length;
      await after(tester, tick);
      expect(rides.loaded.length, loads + 1);
      await after(tester, tick);
      expect(rides.loaded.length, loads + 2);
      expect(container.read(rideControllerProvider).readFailed, isTrue);

      rides.loadError = null;
      await after(tester, tick);
      expect(container.read(rideControllerProvider).readFailed, isFalse);
      expect(find.text(fr.rideFailureUnexpected), findsNothing);

      loads = rides.loaded.length;
      await after(tester, tick * 3);
      expect(rides.loaded.length, loads);
    });

    testWidgets('503, puis délai dépassé, puis lecture réussie : la relecture continue, puis s\'arrête', (tester) async {
      final ProviderContainer container = await openRide(tester);
      rides.loadError = const ApiProblem(status: 503);
      await container.read(rideControllerProvider.notifier).reload();
      await settle(tester);

      rides.loadError = const NetworkUnavailable(NetworkFailure.timeout);
      int loads = rides.loaded.length;
      await after(tester, tick);
      expect(rides.loaded.length, loads + 1);
      // Bandeau « Hors réseau », sans le message de lecture, relecture toujours à poursuivre.
      expect(find.text(fr.rideOfflineBanner), findsOneWidget);
      expect(find.text(fr.rideFailureUnexpected), findsNothing);
      expect(container.read(rideControllerProvider).rereadPending, isTrue);

      await after(tester, tick);
      expect(rides.loaded.length, loads + 2);

      rides.loadError = null;
      await after(tester, tick);
      expect(container.read(rideControllerProvider).rereadPending, isFalse);
      expect(find.text(fr.rideOfflineBanner), findsNothing);

      loads = rides.loaded.length;
      await after(tester, tick * 3);
      expect(rides.loaded.length, loads);
    });

    testWidgets('délai dépassé seul, sans 5xx avant : même relecture', (tester) async {
      final ProviderContainer container = await openRide(tester);
      rides.loadError = const NetworkUnavailable(NetworkFailure.timeout);
      await container.read(rideControllerProvider.notifier).reload();
      await settle(tester);

      final int loads = rides.loaded.length;
      await after(tester, tick);

      expect(rides.loaded.length, loads + 1);
      expect(container.read(rideControllerProvider).rereadPending, isTrue);
    });

    testWidgets('aucune relecture automatique tant qu\'une autre lecture est en cours', (tester) async {
      final ProviderContainer container = await openRide(tester);
      rides.loadError = const ApiProblem(status: 503);
      await container.read(rideControllerProvider.notifier).reload();
      await settle(tester);

      rides.loadGate = Completer<void>();
      unawaited(container.read(rideControllerProvider.notifier).reload());
      await settle(tester);
      final int loads = rides.loaded.length;

      await after(tester, tick * 3);
      expect(rides.loaded.length, loads);

      rides.loadGate!.complete();
      await settle(tester);
      await after(tester, tick);
      expect(rides.loaded.length, loads + 1);
    });

    testWidgets('refus définitif pendant la relecture : l\'erreur s\'affiche et la relecture s\'arrête', (tester) async {
      final ProviderContainer container = await openRide(tester);
      rides.loadError = const ApiProblem(status: 503);
      await container.read(rideControllerProvider.notifier).reload();
      await settle(tester);

      rides.loadError = const ApiProblem(status: 404, code: 'RESOURCE_NOT_FOUND');
      await after(tester, tick);
      expect(container.read(rideControllerProvider).phase, RidePhase.loadFailed);
      expect(container.read(rideControllerProvider).readFailed, isFalse);

      final int loads = rides.loaded.length;
      await after(tester, tick * 3);
      expect(rides.loaded.length, loads);
    });

    testWidgets('fermeture de la course : plus aucune relecture', (tester) async {
      final ProviderContainer container = await openRide(tester);
      rides.loadError = const ApiProblem(status: 503);
      await container.read(rideControllerProvider.notifier).reload();
      await settle(tester);

      container.invalidate(offerControllerProvider);
      await settle(tester);
      final int loads = rides.loaded.length;
      await after(tester, tick * 3);

      expect(rides.loaded.length, loads);
    });

    testWidgets('sans échec de lecture, direct connecté : aucune relecture périodique', (tester) async {
      await openRide(tester);
      final int loads = rides.loaded.length;

      await after(tester, tick * 3);

      expect(rides.loaded.length, loads);
    });
  });
}

const Object _absent = Object();
