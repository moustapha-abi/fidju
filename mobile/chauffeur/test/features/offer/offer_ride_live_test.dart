import 'dart:async';
import 'dart:convert';

import 'package:chauffeur/features/offer/offer_controller.dart';
import 'package:chauffeur/features/offer/offer_live.dart';
import 'package:chauffeur/features/offer/offer_models.dart' show CurrentOffer;
import 'package:chauffeur/features/ride/ride_controller.dart' show rideControllerProvider, waveRefreshIntervalProvider;
import 'package:chauffeur/features/ride/ride_gateway.dart';
import 'package:chauffeur/features/ride/ride_models.dart';
import 'package:chauffeur/features/service/shift_models.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';

import '../ride/ride_fakes.dart' as rd show FakeRideGateway, demoRide;
import '../service/service_fakes.dart' as svc show FakeShiftGateway, demoVehicle, pumpService;
import 'offer_fakes.dart';

/// Ordre des trames et des lectures de la course, dans une seule liste.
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

/// Une autre course que [demoRideId], pour le changement de course.
const String _otherRideId = '0192b6f0-8888-7000-8000-000000000008';

String _statusTopic(String rideId) => '/topic/rides/$rideId/status';

/// Statut de la course ouverte, suivi en direct (L1-RID-04) : l'app s'abonne à
/// `/topic/rides/{rideId}/status` de la course acceptée ou attribuée, comme de la course
/// reprise, et une annulation reçue en direct la ferme à l'écran.
void main() {
  final AppLocalizations fr = frTexts();

  late FakeOfferGateway offers;
  late _LoggedRideGateway rides;
  late StompClient client;
  late List<_Transport> transports;
  late List<void Function()> timerCallbacks;

  /// Horloge de la course, que le test fait avancer (délai d'un `Retry-After`).
  late DateTime rideNow;

  setUp(() {
    rideNow = demoNow;
    timerCallbacks = <void Function()>[];
    _events.clear();
    offers = FakeOfferGateway();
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

  List<Override> extra() => <Override>[
    offerClockProvider.overrideWithValue(() => demoNow),
    offerTimerFactoryProvider.overrideWithValue(
      (Duration period, void Function(Timer timer) callback) => FakeTimer(),
    ),
    rideGatewayProvider.overrideWithValue(rides),
    rideClockProvider.overrideWithValue(() => rideNow),
    waveRefreshIntervalProvider.overrideWithValue(const Duration(seconds: 5)),
    offerLiveClientProvider.overrideWithValue(client),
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

  /// Faux accès au service de la dernière construction : le test fait évoluer la course en cours.
  late svc.FakeShiftGateway shifts;

  Future<ProviderContainer> pumpAvailable(WidgetTester tester, {String? currentRideId}) async {
    shifts = svc.FakeShiftGateway(context: ServiceContext(openShift: shiftWith(currentRideId: currentRideId)));
    final ProviderContainer container = await svc.pumpService(
      tester,
      shifts,
      offers: offers,
      extra: extra(),
    );
    await settle(tester);
    return container;
  }

  Future<void> connected(WidgetTester tester) async {
    transports.last.serverSends(
      const StompFrame('CONNECTED', headers: <String, String>{'version': '1.2'}),
    );
    await settle(tester);
  }

  /// Message du serveur sur la destination [destination] (la dernière trame d'abonnement).
  Future<void> serverMessage(
    WidgetTester tester,
    String destination,
    String type,
    Map<String, Object?> data,
    String id,
  ) async {
    final _Transport transport = transports.last;
    final StompFrame subscribe = transport.frames.lastWhere(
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

  Map<String, Object?> statusData(String rideId, String status, int revision) => <String, Object?>{
    'rideId': rideId,
    'revision': revision,
    'ride': <String, Object?>{'id': rideId, 'status': status, 'revision': revision},
  };

  Map<String, Object?> assignedData(String rideId, {int revision = 5, String status = 'ACCEPTEE'}) =>
      <String, Object?>{
        'rideId': rideId,
        'revision': revision,
        'assignedBy': <String, Object?>{'userId': '0192b5a0-aaaa-7000-8000-00000000000a', 'role': 'OPERATOR'},
        'ride': <String, Object?>{'id': rideId, 'status': status, 'revision': revision},
      };

  Future<void> cancelledByCore(WidgetTester tester, String rideId, String messageId) => serverMessage(
    tester,
    _statusTopic(rideId),
    'RIDE_STATUS_CHANGED',
    statusData(rideId, 'ANNULEE', 9),
    messageId,
  );

  Finder acceptButton() => find.widgetWithText(TextButton, fr.offerAccept);

  int count(String event) => _events.where((String e) => e == event).length;

  /// Le chauffeur accepte la proposition lue par REST (client déjà connecté).
  Future<ProviderContainer> acceptedRide(WidgetTester tester) async {
    final ProviderContainer container = await pumpAvailable(tester);
    await connected(tester);
    expect(acceptButton(), findsOneWidget);
    await tester.tap(acceptButton());
    await settle(tester);
    expect(find.text(fr.rideStatusToPassenger), findsWidgets);
    return container;
  }

  group('course acceptée par le chauffeur', () {
    testWidgets('abonné AVANT la relecture de l\'écran, une seule relecture, puis l\'annulation en direct ferme la course', (tester) async {
      await acceptedRide(tester);

      final int subscribed = _events.indexOf('SUBSCRIBE ${_statusTopic(demoRideId)}');
      expect(subscribed, isNonNegative, reason: _events.join(' | '));
      expect(_events.indexOf('getRide'), greaterThan(subscribed), reason: _events.join(' | '));
      // Client déjà connecté, l'écran relit après l'abonnement : aucune relecture en plus.
      expect(count('getRide'), 1, reason: _events.join(' | '));

      await cancelledByCore(tester, demoRideId, 'm-annulee-1');

      expect(find.text(fr.rideClosedCancelledTitle), findsOneWidget);
      expect(find.text(fr.rideStatusToPassenger), findsNothing);
      expect(tester.takeException(), isNull);
      await tester.pumpWidget(const SizedBox());
    });

    testWidgets('client pas encore connecté : l\'abonnement part au CONNECTED, qui relit la course ouverte', (tester) async {
      await pumpAvailable(tester);
      // Aucun CONNECTED : la proposition vient du rattrapage REST.
      expect(acceptButton(), findsOneWidget);
      await tester.tap(acceptButton());
      await settle(tester);
      expect(find.text(fr.rideStatusToPassenger), findsWidgets);
      expect(_events, isNot(contains('SUBSCRIBE ${_statusTopic(demoRideId)}')));
      expect(count('getRide'), 1);

      await connected(tester);

      final int subscribed = _events.indexOf('SUBSCRIBE ${_statusTopic(demoRideId)}');
      expect(subscribed, isNonNegative, reason: _events.join(' | '));
      expect(_events.lastIndexOf('getRide'), greaterThan(subscribed), reason: _events.join(' | '));
      expect(count('getRide'), 2, reason: _events.join(' | '));

      await cancelledByCore(tester, demoRideId, 'm-annulee-2');
      expect(find.text(fr.rideClosedCancelledTitle), findsOneWidget);
      await tester.pumpWidget(const SizedBox());
    });

    testWidgets('message d\'une révision plus ancienne : ignoré', (tester) async {
      await acceptedRide(tester);

      // La course lue est à la révision 3 ; un message de révision 2 ne la défait pas.
      await serverMessage(
        tester,
        _statusTopic(demoRideId),
        'RIDE_STATUS_CHANGED',
        statusData(demoRideId, 'ANNULEE', 2),
        'm-ancien',
      );

      expect(find.text(fr.rideStatusToPassenger), findsWidgets);
      expect(find.text(fr.rideClosedCancelledTitle), findsNothing);
      await tester.pumpWidget(const SizedBox());
    });
  });

  group('course attribuée par l\'opérateur', () {
    setUp(() => offers.current = null);

    testWidgets('RIDE_ASSIGNED : abonné au statut de cette course, l\'annulation en direct la ferme', (tester) async {
      await pumpAvailable(tester);
      await connected(tester);
      expect(_events, isNot(contains('SUBSCRIBE ${_statusTopic(demoRideId)}')));

      await serverMessage(tester, offerQueueDestination, 'RIDE_ASSIGNED', assignedData(demoRideId), 'm-attrib-1');

      expect(find.text(fr.rideStatusToPassenger), findsWidgets);
      final int subscribed = _events.indexOf('SUBSCRIBE ${_statusTopic(demoRideId)}');
      expect(subscribed, isNonNegative, reason: _events.join(' | '));
      expect(_events.indexOf('getRide'), greaterThan(subscribed), reason: _events.join(' | '));
      expect(count('getRide'), 1, reason: _events.join(' | '));

      await cancelledByCore(tester, demoRideId, 'm-annulee-3');

      expect(find.text(fr.rideClosedCancelledTitle), findsOneWidget);
      await tester.pumpWidget(const SizedBox());
    });

    testWidgets('RIDE_ASSIGNED mal formé, course en cours du service relue ACCEPTEE : abonné, annulation en direct', (tester) async {
      await pumpAvailable(tester);
      await connected(tester);
      // Le message est perdu, mais le cœur a bien fait de cette course la course en cours du service.
      shifts.context = ServiceContext(openShift: shiftWith(currentRideId: demoRideId));

      await serverMessage(
        tester,
        offerQueueDestination,
        'RIDE_ASSIGNED',
        assignedData(demoRideId, status: 'EN_COURSE'),
        'm-attrib-mal',
      );

      expect(find.text(fr.rideStatusToPassenger), findsWidgets);
      expect(_events, contains('SUBSCRIBE ${_statusTopic(demoRideId)}'));

      await cancelledByCore(tester, demoRideId, 'm-annulee-4');

      expect(find.text(fr.rideClosedCancelledTitle), findsOneWidget);
      await tester.pumpWidget(const SizedBox());
    });

    testWidgets('RIDE_ASSIGNED mal formé : une seule lecture du service et une seule des propositions', (tester) async {
      await pumpAvailable(tester);
      await connected(tester);
      shifts.context = ServiceContext(openShift: shiftWith(currentRideId: demoRideId));
      final int shiftReads = shifts.loadCount;
      final int offerReads = offers.loadCount;

      await serverMessage(
        tester,
        offerQueueDestination,
        'RIDE_ASSIGNED',
        assignedData(demoRideId, status: 'EN_COURSE'),
        'm-attrib-mal-2',
      );

      expect(shifts.loadCount, shiftReads + 1);
      expect(offers.loadCount, offerReads + 1);
      await tester.pumpWidget(const SizedBox());
    });

    testWidgets('course ouverte, lecture en échec avec Retry-After, direct connecté : le suivi relit après le délai, pas avant', (tester) async {
      final ProviderContainer container = await pumpAvailable(tester);
      await connected(tester);
      await serverMessage(tester, offerQueueDestination, 'RIDE_ASSIGNED', assignedData(demoRideId), 'm-attrib-d');
      expect(find.text(fr.rideStatusToPassenger), findsWidgets);

      rides.loadError = const ApiProblem(status: 503, retryAfter: Duration(seconds: 30));
      unawaited(container.read(rideControllerProvider.notifier).reload());
      await settle(tester);
      final int reads = count('getRide');

      // Pendant le délai, le suivi bat mais ne relit pas.
      await tester.pump(const Duration(seconds: 5));
      await tester.pump(const Duration(seconds: 5));
      expect(count('getRide'), reads);

      // Après le délai, la relecture repart toute seule, direct connecté.
      rides.loadError = null;
      rideNow = rideNow.add(const Duration(seconds: 31));
      await tester.pump(const Duration(seconds: 5));
      await settle(tester);

      expect(count('getRide'), reads + 1);
      expect(find.text(fr.rideStatusToPassenger), findsWidgets);
      await tester.pumpWidget(const SizedBox());
    });
  });

  group('un seul abonnement de course à la fois', () {
    setUp(() => offers.current = null);

    testWidgets('retour à Disponible : désabonné ; autre course : abonnement de la nouvelle seulement', (tester) async {
      final ProviderContainer container = await pumpAvailable(tester);
      await connected(tester);
      await serverMessage(tester, offerQueueDestination, 'RIDE_ASSIGNED', assignedData(demoRideId), 'm-attrib-a');
      expect(count('SUBSCRIBE ${_statusTopic(demoRideId)}'), 1);
      expect(count('UNSUBSCRIBE'), 0);

      await container.read(offerControllerProvider.notifier).acknowledge();
      await settle(tester);
      expect(find.text(fr.serviceAvailableTitle), findsOneWidget);
      expect(count('UNSUBSCRIBE'), 1, reason: _events.join(' | '));

      rides.ride = rd.demoRide(id: _otherRideId);
      await serverMessage(tester, offerQueueDestination, 'RIDE_ASSIGNED', assignedData(_otherRideId), 'm-attrib-b');

      expect(count('SUBSCRIBE ${_statusTopic(_otherRideId)}'), 1);
      expect(count('SUBSCRIBE ${_statusTopic(demoRideId)}'), 1, reason: 'pas de nouvel abonnement à l\'ancienne');
      expect(
        _events.where((String e) => e.contains('/topic/rides/') || e == 'UNSUBSCRIBE').toList(),
        <String>[
          'SUBSCRIBE ${_statusTopic(demoRideId)}',
          'UNSUBSCRIBE',
          'SUBSCRIBE ${_statusTopic(_otherRideId)}',
        ],
      );
      await tester.pumpWidget(const SizedBox());
    });

    testWidgets('hôte détruit : l\'abonnement de course est fermé avec celui des propositions', (tester) async {
      // Une proposition à accepter (le groupe n'en lit aucune par défaut).
      offers.current = CurrentOffer(offer: demoOffer());
      await acceptedRide(tester);
      expect(count('UNSUBSCRIBE'), 0);

      await tester.pumpWidget(const SizedBox());
      await settle(tester);

      expect(count('UNSUBSCRIBE'), 2, reason: _events.join(' | '));
    });

    testWidgets('fin de session ou changement de compte : désabonné, aucun nouvel abonnement à l\'ancienne course', (tester) async {
      final ProviderContainer container = await pumpAvailable(tester);
      await connected(tester);
      await serverMessage(tester, offerQueueDestination, 'RIDE_ASSIGNED', assignedData(demoRideId), 'm-attrib-s');
      expect(count('SUBSCRIBE ${_statusTopic(demoRideId)}'), 1);
      expect(count('UNSUBSCRIBE'), 0);

      container.invalidate(offerControllerProvider);
      await settle(tester);

      expect(container.read(offerControllerProvider).rideId, isNull);
      expect(count('UNSUBSCRIBE'), 1, reason: _events.join(' | '));
      expect(count('SUBSCRIBE ${_statusTopic(demoRideId)}'), 1);
      await tester.pumpWidget(const SizedBox());
    });

    testWidgets('course reprise : abonnée une seule fois, avant la connexion, et gardée à l\'ouverture de la course', (tester) async {
      offers.current = null;
      await pumpAvailable(tester, currentRideId: demoRideId);
      await connected(tester);

      expect(find.text(fr.rideStatusToPassenger), findsWidgets);
      expect(count('SUBSCRIBE ${_statusTopic(demoRideId)}'), 1, reason: _events.join(' | '));
      expect(_events.first, 'CONNECT');
      expect(count('UNSUBSCRIBE'), 0);
      expect(
        _events.indexOf('SUBSCRIBE ${_statusTopic(demoRideId)}'),
        lessThan(_events.indexOf('getRide')),
      );
      await tester.pumpWidget(const SizedBox());
    });
  });

  group('abonnement de course refusé par le cœur', () {
    setUp(() => offers.current = null);

    /// Refus répétés jusqu'au plafond : le client abandonne l'abonnement de course.
    Future<void> refuseUntilAbandoned(WidgetTester tester) async {
      for (int i = 0; i < 3; i++) {
        transports.last.serverSends(
          const StompFrame('ERROR', headers: <String, String>{'message': 'FORBIDDEN'}),
        );
        await settle(tester);
        timerCallbacks.last();
        await settle(tester);
        await connected(tester);
      }
    }

    testWidgets('course attribuée : repli REST à intervalle régulier ; l\'abandon ne vaut pas pour la course suivante', (tester) async {
      final ProviderContainer container = await pumpAvailable(tester);
      await connected(tester);
      await serverMessage(tester, offerQueueDestination, 'RIDE_ASSIGNED', assignedData(demoRideId), 'm-attrib-c');
      await refuseUntilAbandoned(tester);

      final List<String?> destinations = transports.last.frames
          .where((StompFrame f) => f.command == 'SUBSCRIBE')
          .map((StompFrame f) => f.headers['destination'])
          .toList();
      expect(destinations, <String?>[offerQueueDestination], reason: 'plus d\'abonnement de course');
      expect(find.text(fr.rideStatusToPassenger), findsWidgets);

      // Repli REST : la course ouverte est relue à chaque intervalle.
      int loads = rides.loaded.length;
      await tester.pump(const Duration(seconds: 5));
      await settle(tester);
      expect(rides.loaded.length, greaterThan(loads), reason: 'relecture périodique');

      // Retour à Disponible, puis une autre course : abonnement ouvert, plus de suivi REST.
      await container.read(offerControllerProvider.notifier).acknowledge();
      await settle(tester);
      rides.ride = rd.demoRide(id: _otherRideId);
      await serverMessage(tester, offerQueueDestination, 'RIDE_ASSIGNED', assignedData(_otherRideId), 'm-attrib-d');
      expect(find.text(fr.rideStatusToPassenger), findsWidgets);
      expect(
        transports.last.frames.any(
          (StompFrame f) =>
              f.command == 'SUBSCRIBE' && f.headers['destination'] == _statusTopic(_otherRideId),
        ),
        isTrue,
      );

      loads = rides.loaded.length;
      await tester.pump(const Duration(seconds: 5));
      await settle(tester);
      await tester.pump(const Duration(seconds: 5));
      await settle(tester);
      expect(rides.loaded.length, loads, reason: 'abonnée en direct : aucune relecture périodique');

      await cancelledByCore(tester, _otherRideId, 'm-annulee-5');
      expect(find.text(fr.rideClosedCancelledTitle), findsOneWidget);
      expect(tester.takeException(), isNull);
      await tester.pumpWidget(const SizedBox());
    });
  });
}
