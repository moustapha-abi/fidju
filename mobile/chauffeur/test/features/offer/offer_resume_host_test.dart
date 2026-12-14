import 'dart:async';
import 'dart:convert';

import 'package:chauffeur/features/offer/offer_controller.dart';
import 'package:chauffeur/features/offer/offer_live.dart';
import 'package:chauffeur/features/ride/ride_gateway.dart';
import 'package:chauffeur/features/ride/ride_models.dart';
import 'package:chauffeur/features/service/shift_models.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/widgets.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';

import '../ride/ride_fakes.dart' as rd show FakeRideGateway, demoRide;
import '../service/service_fakes.dart' as svc show FakeShiftGateway, demoVehicle, pumpService;
import 'offer_fakes.dart';

/// Ordre des appels de la reprise, dans une seule liste.
final List<String> _events = <String>[];

/// Faux canal du direct : consigne chaque trame écrite par le client dans [_events].
class _Transport implements StompTransport {
  final StreamController<String> _incoming = StreamController<String>();
  final StompFrameDecoder _decoder = StompFrameDecoder();
  final List<StompFrame> frames = <StompFrame>[];

  @override
  Stream<String> get incoming => _incoming.stream;

  @override
  void send(String data) {
    for (final StompFrame frame in _decoder.add(data)) {
      frames.add(frame);
      final String? destination = frame.headers['destination'];
      _events.add(destination == null ? frame.command : '${frame.command} $destination');
    }
  }

  @override
  Future<void> close() async {}

  void serverSends(StompFrame frame) => _incoming.add(frame.encode());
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
  Future<void> tabletRefused(StompCredentials used, SessionEndReason reason) async {}
}

/// Faux accès à la course qui consigne chaque lecture dans [_events].
class _LoggedRideGateway extends rd.FakeRideGateway {
  _LoggedRideGateway({super.ride});

  @override
  Future<DriverRide> loadRide(String rideId) {
    _events.add('getRide');
    return super.loadRide(rideId);
  }
}

/// Reprise de la course en cours après un redémarrage (L1-RID-04) : abonnement à
/// `/topic/rides/{rideId}/status` d'abord, relecture par `getRide` ensuite, écran selon le
/// statut, sans lire de proposition ; fusion des messages de statut par `revision`.
void main() {
  final AppLocalizations fr = frTexts();

  late FakeOfferGateway offers;
  late _LoggedRideGateway rides;
  late StompClient client;
  late List<_Transport> transports;
  late List<void Function()> timerCallbacks;

  setUp(() {
    timerCallbacks = <void Function()>[];
    _events.clear();
    offers = FakeOfferGateway()..current = null;
    rides = _LoggedRideGateway(ride: rd.demoRide(id: demoRideId));
    transports = <_Transport>[];
    client = StompClient(
      url: Uri.parse('wss://api.test/ws'),
      auth: _Auth(),
      connect: (Uri url) async {
        final _Transport transport = _Transport();
        transports.add(transport);
        return transport;
      },
      timers: (Duration delay, void Function() callback) {
        timerCallbacks.add(callback);
        return _InertTimer();
      },
    );
  });

  tearDown(() => unawaited(client.dispose()));

  List<Override> extra({bool live = true}) => <Override>[
    offerClockProvider.overrideWithValue(() => demoNow),
    offerTimerFactoryProvider.overrideWithValue(
      (Duration period, void Function(Timer timer) callback) => FakeTimer(),
    ),
    rideGatewayProvider.overrideWithValue(rides),
    rideClockProvider.overrideWithValue(() => demoNow),
    offerLiveClientProvider.overrideWithValue(live ? client : null),
  ];

  Future<void> settle(WidgetTester tester) async {
    await tester.runAsync(() => pumpEventQueue());
    await tester.pumpAndSettle();
  }

  Shift shiftWith({String? currentRideId}) => Shift(
    id: '11111111-2222-4333-8444-555555555555',
    startedAt: demoNow,
    vehicle: svc.demoVehicle,
    startOdometerKm: 12486,
    currentRideId: currentRideId,
  );

  Future<void> pumpAvailable(WidgetTester tester, {String? currentRideId, bool live = true}) async {
    await svc.pumpService(
      tester,
      svc.FakeShiftGateway(context: ServiceContext(openShift: shiftWith(currentRideId: currentRideId))),
      offers: offers,
      extra: extra(live: live),
    );
    await settle(tester);
  }

  Future<void> connected(WidgetTester tester) async {
    transports.last.serverSends(
      const StompFrame('CONNECTED', headers: <String, String>{'version': '1.2'}),
    );
    await settle(tester);
  }

  /// Message du serveur sur la destination [destination].
  Future<void> serverMessage(
    WidgetTester tester,
    String destination,
    String type,
    Map<String, Object?> data,
    String id,
  ) async {
    final _Transport transport = transports.last;
    final StompFrame subscribe = transport.frames.firstWhere(
      (StompFrame f) => f.command == 'SUBSCRIBE' && f.headers['destination'] == destination,
    );
    transport.serverSends(
      StompFrame(
        'MESSAGE',
        headers: <String, String>{
          'subscription': subscribe.headers['id']!,
          'destination': destination,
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

  String statusTopic() => '/topic/rides/$demoRideId/status';

  Map<String, Object?> statusData(String status, int revision) => <String, Object?>{
    'rideId': demoRideId,
    'revision': revision,
    'ride': <String, Object?>{'id': demoRideId, 'status': status, 'revision': revision},
  };

  group('service ouvert avec une course en cours', () {
    testWidgets('abonnement au statut AVANT la relecture, puis « Vers le passager », sans proposition lue', (tester) async {
      await pumpAvailable(tester, currentRideId: demoRideId);

      // Pas de connexion encore : rien n'est relu, aucune proposition n'est lue.
      expect(rides.loaded, isEmpty);
      expect(offers.loadCount, 0);
      expect(find.text(fr.serviceAvailableTitle), findsOneWidget);

      await connected(tester);

      final int subscribed = _events.indexOf('SUBSCRIBE $demoRideStatusTopic');
      expect(subscribed, isNonNegative, reason: _events.join(' | '));
      expect(_events.indexOf('getRide'), greaterThan(subscribed), reason: _events.join(' | '));
      expect(_events.first, 'CONNECT');
      expect(offers.loadCount, 0);
      expect(find.text(fr.rideStatusToPassenger), findsWidgets);
      expect(find.text(fr.serviceAvailableTitle), findsNothing);
      expect(tester.takeException(), isNull);
    });

    testWidgets('SUR_PLACE : l\'écran « Sur place »', (tester) async {
      rides.ride = rd.demoRide(id: demoRideId, status: RideStatus.onSite, revision: 4);
      await pumpAvailable(tester, currentRideId: demoRideId);
      await connected(tester);

      expect(find.text(fr.rideStatusOnSite), findsWidgets);
      expect(offers.loadCount, 0);
    });

    testWidgets('EN_COURSE : l\'écran « En course »', (tester) async {
      rides.ride = rd.demoRide(id: demoRideId, status: RideStatus.inProgress, revision: 5);
      await pumpAvailable(tester, currentRideId: demoRideId);
      await connected(tester);

      expect(find.text(fr.rideStatusInProgress), findsWidgets);
      expect(offers.loadCount, 0);
    });

    testWidgets('message de statut plus récent reçu pendant la relecture : fusionné par revision', (tester) async {
      rides.ride = rd.demoRide(id: demoRideId, status: RideStatus.accepted, revision: 3);
      final Completer<void> gate = Completer<void>();
      rides.loadGate = gate;
      await pumpAvailable(tester, currentRideId: demoRideId);
      await connected(tester);
      expect(rides.loaded, <String>[demoRideId]);

      // La course est annulée pendant la relecture (révision 4 > 3).
      await serverMessage(tester, statusTopic(), 'RIDE_STATUS_CHANGED', statusData('ANNULEE', 4), 'm-annulee');
      rides.loadGate = null;
      gate.complete();
      await settle(tester);

      // Aucun écran de course ; Disponible, et le chemin des propositions prend le relais.
      expect(find.text(fr.rideStatusToPassenger), findsNothing);
      expect(find.text(fr.serviceAvailableTitle), findsOneWidget);
      expect(offers.loadCount, 1);
    });

    testWidgets('relecture en échec : Disponible avec « Actualiser », aucune proposition lue, reprise ensuite', (tester) async {
      rides.loadError = const NetworkUnavailable(NetworkFailure.unreachable);
      await pumpAvailable(tester, currentRideId: demoRideId);
      await connected(tester);

      expect(find.text(fr.serviceAvailableTitle), findsOneWidget);
      expect(find.text(fr.offerRefresh), findsWidgets);
      expect(find.text(fr.rideStatusToPassenger), findsNothing);
      expect(offers.loadCount, 0);

      rides.loadError = null;
      await tester.tap(find.text(fr.offerRefresh).first);
      await settle(tester);

      expect(find.text(fr.rideStatusToPassenger), findsWidgets);
      expect(offers.loadCount, 0);
    });

    testWidgets('sans client du direct : la course est relue par REST seule', (tester) async {
      await pumpAvailable(tester, currentRideId: demoRideId, live: false);

      expect(rides.loaded, isNotEmpty);
      expect(transports, isEmpty);
      expect(offers.loadCount, 0);
      expect(find.text(fr.rideStatusToPassenger), findsWidgets);
    });
  });

  group('abonnement au statut de la course refusé par le cœur', () {
    testWidgets('refus répétés : reconnexion, plafond atteint, plus d\'abonnement de course, propositions toujours en direct', (tester) async {
      await pumpAvailable(tester, currentRideId: demoRideId);
      await connected(tester);
      expect(find.text(fr.rideStatusToPassenger), findsWidgets);

      for (int i = 0; i < 3; i++) {
        transports.last.serverSends(
          const StompFrame('ERROR', headers: <String, String>{'message': 'FORBIDDEN'}),
        );
        await settle(tester);
        // Le client attend, sans s'arrêter : jamais de fin du direct des propositions.
        expect(client.status, StompStatus.waiting, reason: 'refus ${i + 1}');
        expect(client.stopReason, isNull);
        timerCallbacks.last();
        await settle(tester);
        await connected(tester);
      }

      expect(client.status, StompStatus.connected);
      final List<String?> destinations = transports.last.frames
          .where((StompFrame f) => f.command == 'SUBSCRIBE')
          .map((StompFrame f) => f.headers['destination'])
          .toList();
      expect(destinations, <String?>['/user/queue/dispatch/offers']);
      // La course reste à l'écran, suivie par REST.
      expect(find.text(fr.rideStatusToPassenger), findsWidgets);
      expect(tester.takeException(), isNull);
      // Le suivi REST périodique est arrêté avec l'écran.
      await tester.pumpWidget(const SizedBox());
    });

    testWidgets('abonnement abandonné, course ouverte : relue à intervalle régulier et à chaque CONNECTED (REST de secours)', (tester) async {
      await pumpAvailable(tester, currentRideId: demoRideId);
      await connected(tester);
      for (int i = 0; i < 3; i++) {
        transports.last.serverSends(
          const StompFrame('ERROR', headers: <String, String>{'message': 'FORBIDDEN'}),
        );
        await settle(tester);
        timerCallbacks.last();
        await settle(tester);
        await connected(tester);
      }
      expect(find.text(fr.rideStatusToPassenger), findsWidgets);

      // Intervalle régulier : la course ouverte est relue sans aucun abonnement de course.
      int loads = rides.loaded.length;
      await tester.pump(const Duration(seconds: 5));
      await settle(tester);
      expect(rides.loaded.length, greaterThan(loads), reason: 'relecture périodique');

      // Reconnexion : la course ouverte est relue au CONNECTED.
      transports.last.serverSends(
        const StompFrame('ERROR', headers: <String, String>{'message': 'INTERNAL'}),
      );
      await settle(tester);
      timerCallbacks.last();
      await settle(tester);
      loads = rides.loaded.length;
      await connected(tester);
      expect(rides.loaded.length, greaterThan(loads), reason: 'relecture au CONNECTED');
      await tester.pumpWidget(const SizedBox());
    });
  });

  group('suivi REST après l\'abandon de l\'abonnement : refus définitif', () {
    /// Abandonne l'abonnement de course (refus répétés du cœur), course ouverte à l'écran.
    Future<void> abandonSubscription(WidgetTester tester) async {
      await pumpAvailable(tester, currentRideId: demoRideId);
      await connected(tester);
      for (int i = 0; i < 3; i++) {
        transports.last.serverSends(
          const StompFrame('ERROR', headers: <String, String>{'message': 'FORBIDDEN'}),
        );
        await settle(tester);
        timerCallbacks.last();
        await settle(tester);
        await connected(tester);
      }
      expect(find.text(fr.rideStatusToPassenger), findsWidgets);
    }

    Future<void> intervals(WidgetTester tester, int count) async {
      for (int i = 0; i < count; i++) {
        await tester.pump(const Duration(seconds: 5));
        await settle(tester);
      }
    }

    for (final (String label, int status, String code) in [
      ('404', 404, 'RESOURCE_NOT_FOUND'),
      ('403 FORBIDDEN', 403, 'FORBIDDEN'),
    ]) {
      testWidgets('$label : plus de relecture à chaque intervalle', (
        tester,
      ) async {
        await abandonSubscription(tester);
        rides.loadError = ApiProblem(status: status, code: code);

        // Le premier tick reçoit le refus définitif.
        await intervals(tester, 1);
        final int afterRefusal = rides.loaded.length;
        expect(afterRefusal, greaterThan(0));

        await intervals(tester, 4);
        expect(
          rides.loaded.length,
          afterRefusal,
          reason: 'plus de relecture périodique',
        );
        expect(tester.takeException(), isNull);
        await tester.pumpWidget(const SizedBox());
      });
    }

    testWidgets('erreur passagère (réseau) : le suivi continue', (
      tester,
    ) async {
      await abandonSubscription(tester);
      rides.loadError = const NetworkUnavailable(NetworkFailure.unreachable);

      await intervals(tester, 1);
      final int afterFailure = rides.loaded.length;
      await intervals(tester, 3);
      expect(
        rides.loaded.length,
        afterFailure + 3,
        reason: 'une relecture par intervalle',
      );
      expect(tester.takeException(), isNull);
      await tester.pumpWidget(const SizedBox());
    });
  });

  group('reprise en attente après l\'abandon de l\'abonnement', () {
    testWidgets('REST revient : le tick suivant du suivi REST reprend la course et ouvre l\'écran', (tester) async {
      rides.loadError = const NetworkUnavailable(NetworkFailure.unreachable);
      await pumpAvailable(tester, currentRideId: demoRideId);
      await connected(tester);
      for (int i = 0; i < 3; i++) {
        transports.last.serverSends(
          const StompFrame('ERROR', headers: <String, String>{'message': 'FORBIDDEN'}),
        );
        await settle(tester);
        timerCallbacks.last();
        await settle(tester);
        await connected(tester);
      }
      // Les lectures échouent toujours : aucun écran de course, la reprise reste en attente.
      expect(find.text(fr.rideStatusToPassenger), findsNothing);
      expect(find.text(fr.serviceAvailableTitle), findsOneWidget);

      // REST revient : le prochain tick du minuteur relance la reprise.
      rides.loadError = null;
      await tester.pump(const Duration(seconds: 5));
      await settle(tester);

      expect(find.text(fr.rideStatusToPassenger), findsWidgets);
      expect(offers.loadCount, 0);
      expect(tester.takeException(), isNull);
      // Le suivi REST périodique est arrêté avec l'écran.
      await tester.pumpWidget(const SizedBox());
    });
  });

  group('direct injoignable au redémarrage', () {
    testWidgets('tentative de connexion en échec : la course est reprise par REST, sans attendre un CONNECTED', (tester) async {
      unawaited(client.dispose());
      client = StompClient(
        url: Uri.parse('wss://api.test/ws'),
        auth: _Auth(),
        connect: (Uri url) async => throw Exception('injoignable'),
        timers: (Duration delay, void Function() callback) {
          timerCallbacks.add(callback);
          return _InertTimer();
        },
      );
      await pumpAvailable(tester, currentRideId: demoRideId);

      expect(client.status, StompStatus.waiting);
      expect(rides.loaded, isNotEmpty);
      expect(offers.loadCount, 0);
      expect(find.text(fr.rideStatusToPassenger), findsWidgets);
      expect(tester.takeException(), isNull);

      // `/ws` reste injoignable, sans aucun CONNECTED : l'annulation servie par REST est vue au
      // tick suivant du suivi périodique.
      rides.ride = rd.demoRide(id: demoRideId, status: RideStatus.cancelled, revision: 5);
      final int loads = rides.loaded.length;
      await tester.pump(const Duration(seconds: 5));
      await settle(tester);
      expect(rides.loaded.length, greaterThan(loads), reason: 'relecture périodique sans direct');
      expect(find.text(fr.rideStatusToPassenger), findsNothing);
      expect(client.status, StompStatus.waiting);
      await tester.pumpWidget(const SizedBox());
    });

    testWidgets('connecté, abonnement de course actif : le suivi périodique s\'arrête', (tester) async {
      unawaited(client.dispose());
      int attempts = 0;
      client = StompClient(
        url: Uri.parse('wss://api.test/ws'),
        auth: _Auth(),
        connect: (Uri url) async {
          // Première tentative en échec, la seconde aboutit.
          if (attempts++ == 0) throw Exception('injoignable');
          final _Transport transport = _Transport();
          transports.add(transport);
          return transport;
        },
        timers: (Duration delay, void Function() callback) {
          timerCallbacks.add(callback);
          return _InertTimer();
        },
      );
      await pumpAvailable(tester, currentRideId: demoRideId);
      expect(client.status, StompStatus.waiting);
      expect(find.text(fr.rideStatusToPassenger), findsWidgets);

      // Le suivi REST tourne tant que le direct est indisponible.
      int loads = rides.loaded.length;
      await tester.pump(const Duration(seconds: 5));
      await settle(tester);
      expect(rides.loaded.length, greaterThan(loads));

      // Reconnexion : abonnement de course actif, le suivi périodique s'arrête.
      timerCallbacks.last();
      await settle(tester);
      await connected(tester);
      expect(client.status, StompStatus.connected);
      loads = rides.loaded.length;
      await tester.pump(const Duration(seconds: 5));
      await tester.pump(const Duration(seconds: 5));
      await settle(tester);
      expect(rides.loaded.length, loads, reason: 'plus de getRide sur les ticks suivants');
      expect(find.text(fr.rideStatusToPassenger), findsWidgets);
      await tester.pumpWidget(const SizedBox());
    });
  });

  group('service ouvert sans course en cours', () {
    testWidgets('currentRideId null : aucun abonnement à une course, chemin des propositions', (tester) async {
      await pumpAvailable(tester);
      await connected(tester);

      expect(_events.where((String e) => e.startsWith('SUBSCRIBE /topic/rides')), isEmpty);
      expect(_events, contains('SUBSCRIBE /user/queue/dispatch/offers'));
      expect(rides.loaded, isEmpty);
      expect(offers.loadCount, greaterThanOrEqualTo(1));
      expect(find.text(fr.serviceAvailableTitle), findsOneWidget);
    });
  });
}

/// Destination du statut de la course de [demoRideId].
String get demoRideStatusTopic => '/topic/rides/$demoRideId/status';
