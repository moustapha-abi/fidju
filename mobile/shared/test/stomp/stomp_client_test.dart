import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support.dart';

const String statusTopic = '/topic/rides/0192b6f0-7777-7000-8000-000000000007/status';

void main() {
  group('connexion', () {
    test('CONNECT : version 1.2, jeton en Authorization Bearer, battements de cœur', () async {
      final StompHarness h = StompHarness();

      await h.start();

      expect(h.transports, hasLength(1));
      final StompFrame connect = h.last.frames.single;
      expect(connect.command, 'CONNECT');
      expect(connect.headers['accept-version'], '1.2');
      expect(connect.headers['host'], 'fidju');
      expect(connect.headers['Authorization'], 'Bearer jeton-1');
      expect(connect.headers['heart-beat'], '10000,10000');
      expect(h.client.status, StompStatus.connecting);
    });

    test('aucune session : pas de connexion, arrêt « sans session »', () async {
      final StompHarness h = StompHarness(auth: FakeAuth()..token = null);

      await h.start();

      expect(h.transports, isEmpty);
      expect(h.client.status, StompStatus.stopped);
      expect(h.client.stopReason, StompStopReason.noSession);
    });

    test('CONNECTED : les abonnements enregistrés partent, puis l\'état est « connecté »', () async {
      final StompHarness h = StompHarness();
      final StompSubscription sub = h.client.subscribe(statusTopic, (StompMessage m) {});

      await h.connect();

      final List<StompFrame> subscribes = h.last.framesOf('SUBSCRIBE');
      expect(subscribes, hasLength(1));
      expect(subscribes.single.headers['id'], sub.id);
      expect(subscribes.single.headers['destination'], statusTopic);
      expect(h.client.status, StompStatus.connected);
      expect(h.statuses, <StompStatus>[StompStatus.connecting, StompStatus.connected]);
    });

    test('abonnement et désabonnement sur une connexion ouverte', () async {
      final StompHarness h = StompHarness();
      await h.connect();

      final StompSubscription sub = h.client.subscribe(statusTopic, (StompMessage m) {});
      h.client.unsubscribe(sub);
      h.client.unsubscribe(sub);

      expect(h.last.commands, <String>['CONNECT', 'SUBSCRIBE', 'UNSUBSCRIBE']);
      expect(h.last.framesOf('UNSUBSCRIBE').single.headers['id'], sub.id);
      expect(sub.isActive, isFalse);
    });

    test('jamais de trame SEND, même après un cycle complet', () async {
      final StompHarness h = StompHarness();
      final StompSubscription sub = h.client.subscribe(statusTopic, (StompMessage m) {});
      await h.connect(heartBeat: '10000,10000');
      await h.serverMessage(sub);
      await h.clock.advance(const Duration(seconds: 25));
      h.client.unsubscribe(sub);
      await h.client.stop();

      final Set<String> commands = h.transports
          .expand((FakeTransport t) => t.commands)
          .toSet();
      expect(commands, isNot(contains('SEND')));
      expect(
        commands,
        everyElement(isIn(<String>['CONNECT', 'SUBSCRIBE', 'UNSUBSCRIBE', 'DISCONNECT'])),
      );
    });

    test('délai dépassé sans CONNECTED : nouvelle tentative', () async {
      final StompHarness h = StompHarness();
      await h.start();

      await h.clock.advance(const Duration(seconds: 10));

      expect(h.client.status, StompStatus.waiting);
      expect(h.last.closed, isTrue);
      await h.clock.advance(const Duration(seconds: 1));
      expect(h.transports, hasLength(2));
    });

    test('ouverture impossible : nouvelle tentative avec le délai croissant', () async {
      final StompHarness h = StompHarness()..connectFails = true;

      await h.start();
      expect(h.client.status, StompStatus.waiting);
      expect(h.clock.pending, <Duration>[const Duration(seconds: 1)]);
      await h.clock.advance(const Duration(seconds: 1));
      expect(h.clock.pending, <Duration>[const Duration(seconds: 2)]);
      h.connectFails = false;
      await h.clock.advance(const Duration(seconds: 2));

      expect(h.transports, hasLength(1));
      expect(h.client.status, StompStatus.connecting);
    });
  });

  group('messages', () {
    test('l\'enveloppe est remise au récepteur de l\'abonnement', () async {
      final StompHarness h = StompHarness();
      final List<StompMessage> received = <StompMessage>[];
      final StompSubscription sub = h.client.subscribe(statusTopic, received.add);
      await h.connect();

      await h.serverMessage(
        sub,
        type: 'RIDE_UPDATED',
        data: <String, Object?>{'revision': 5},
      );

      expect(received, hasLength(1));
      expect(received.single.destination, statusTopic);
      expect(received.single.envelope.type, 'RIDE_UPDATED');
      expect(received.single.envelope.data, <String, Object?>{'revision': 5});
    });

    test('un messageId déjà traité est écarté, même sur une autre connexion', () async {
      final StompHarness h = StompHarness();
      final List<StompMessage> received = <StompMessage>[];
      final StompSubscription sub = h.client.subscribe(statusTopic, received.add);
      await h.connect();

      await h.serverMessage(sub, messageId: 'm-a');
      await h.serverMessage(sub, messageId: 'm-a');
      await h.serverMessage(sub, messageId: 'm-b');
      h.last.serverCloses();
      await pumpEventQueue();
      await h.clock.advance(const Duration(seconds: 1));
      await h.serverSends(const StompFrame('CONNECTED'));
      await h.serverMessage(sub, messageId: 'm-b');

      expect(
        received.map((StompMessage m) => m.envelope.messageId),
        <String>['m-a', 'm-b'],
      );
    });

    test('la mémoire des doublons est bornée', () async {
      final StompHarness h = StompHarness(config: const StompConfig(dedupeCapacity: 2));
      final List<StompMessage> received = <StompMessage>[];
      final StompSubscription sub = h.client.subscribe(statusTopic, received.add);
      await h.connect();

      await h.serverMessage(sub, messageId: 'm-1');
      await h.serverMessage(sub, messageId: 'm-2');
      await h.serverMessage(sub, messageId: 'm-3');
      await h.serverMessage(sub, messageId: 'm-1');

      expect(received, hasLength(4), reason: 'm-1 est sorti de la mémoire de deux entrées');
    });

    test('abonnement inconnu, corps illisible : ignorés sans erreur', () async {
      final StompHarness h = StompHarness();
      final List<StompMessage> received = <StompMessage>[];
      final StompSubscription sub = h.client.subscribe(statusTopic, received.add);
      await h.connect();

      await h.serverSends(
        const StompFrame(
          'MESSAGE',
          headers: <String, String>{'subscription': 'sub-99'},
          body: '{"type":"X","messageId":"m-x"}',
        ),
      );
      await h.serverSends(
        StompFrame('MESSAGE', headers: <String, String>{'subscription': sub.id}, body: 'abc'),
      );

      expect(received, isEmpty);
      expect(h.client.status, StompStatus.connected);
    });

    test('un message après le désabonnement n\'est plus remis', () async {
      final StompHarness h = StompHarness();
      final List<StompMessage> received = <StompMessage>[];
      final StompSubscription sub = h.client.subscribe(statusTopic, received.add);
      await h.connect();

      h.client.unsubscribe(sub);
      await h.serverMessage(sub);

      expect(received, isEmpty);
    });
  });

  group('battements de cœur', () {
    test('envoie une fin de ligne à chaque intervalle négocié', () async {
      // Réception désactivée côté client : seul l'envoi est observé.
      final StompHarness h = StompHarness(
        config: const StompConfig(heartbeatIncoming: Duration.zero),
      );
      await h.connect(heartBeat: '10000,10000');

      await h.clock.advance(const Duration(seconds: 10));
      expect(h.last.beats, 1);
      await h.clock.advance(const Duration(seconds: 20));
      expect(h.last.beats, 3);
    });

    test('le serveur ne veut pas de battement : aucun n\'est envoyé', () async {
      final StompHarness h = StompHarness();
      await h.connect(heartBeat: '0,0');

      await h.clock.advance(const Duration(minutes: 5));

      expect(h.last.beats, 0);
      expect(h.client.status, StompStatus.connected);
    });

    test('silence du serveur au-delà de la tolérance : connexion perdue, nouvelle tentative', () async {
      final StompHarness h = StompHarness();
      await h.connect(heartBeat: '10000,10000');

      await h.clock.advance(const Duration(seconds: 19));
      expect(h.client.status, StompStatus.connected);
      await h.clock.advance(const Duration(seconds: 1));

      expect(h.client.status, StompStatus.waiting);
      expect(h.transports.first.closed, isTrue);
    });

    test('un battement reçu prolonge l\'attente', () async {
      final StompHarness h = StompHarness();
      await h.connect(heartBeat: '10000,10000');

      await h.clock.advance(const Duration(seconds: 15));
      h.last.serverSendsRaw('\n');
      await pumpEventQueue();
      await h.clock.advance(const Duration(seconds: 15));

      expect(h.client.status, StompStatus.connected);
    });
  });

  group('reconnexion', () {
    test('connexion perdue : délai croissant, plafonné, remis à zéro après CONNECTED', () async {
      final StompHarness h = StompHarness();
      await h.connect();

      final List<int> delays = <int>[];
      for (int i = 0; i < 7; i++) {
        h.last.serverCloses();
        await pumpEventQueue();
        expect(h.client.status, StompStatus.waiting);
        delays.add(h.clock.pending.single.inSeconds);
        await h.clock.advance(h.clock.pending.single);
        expect(h.client.status, StompStatus.connecting);
      }
      expect(delays, <int>[1, 2, 4, 8, 16, 30, 30]);

      await h.serverSends(const StompFrame('CONNECTED'));
      // Tant que la session n'est pas restée ouverte, le délai ne repart pas de zéro.
      await h.clock.advance(const Duration(seconds: 30));
      h.last.serverCloses();
      await pumpEventQueue();
      expect(h.clock.pending.single, const Duration(seconds: 1));
    });

    test('la part aléatoire retranche jusqu\'à la moitié du délai', () async {
      final StompHarness h = StompHarness(randomValue: 1);
      await h.connect();

      h.last.serverCloses();
      await pumpEventQueue();

      expect(h.clock.pending.single, const Duration(milliseconds: 500));
    });

    test('après la reconnexion, les abonnements sont renvoyés avant tout le reste', () async {
      final StompHarness h = StompHarness();
      h.client.subscribe(statusTopic, (StompMessage m) {});
      await h.connect();
      h.last.serverCloses();
      await pumpEventQueue();

      await h.clock.advance(const Duration(seconds: 1));
      await h.serverSends(const StompFrame('CONNECTED'));

      expect(h.transports, hasLength(2));
      expect(h.last.commands, <String>['CONNECT', 'SUBSCRIBE']);
      expect(h.client.status, StompStatus.connected);
    });

    test('reconnectNow : la tentative en attente part tout de suite', () async {
      final StompHarness h = StompHarness();
      await h.connect();
      h.last.serverCloses();
      await pumpEventQueue();
      expect(h.client.status, StompStatus.waiting);

      h.client.reconnectNow();
      await pumpEventQueue();

      expect(h.transports, hasLength(2));
      expect(h.client.status, StompStatus.connecting);
      // Le minuteur annulé ne déclenche pas une seconde connexion.
      await h.clock.advance(const Duration(seconds: 5));
      expect(h.transports, hasLength(2));
    });

    test('reconnectNow est sans effet hors attente', () async {
      final StompHarness h = StompHarness();
      await h.connect();

      h.client.reconnectNow();
      await pumpEventQueue();

      expect(h.transports, hasLength(1));
    });

    test('stop : DISCONNECT, canal fermé, aucune reconnexion', () async {
      final StompHarness h = StompHarness();
      await h.connect();

      await h.client.stop();
      await h.clock.advance(const Duration(minutes: 2));

      expect(h.last.commands.last, 'DISCONNECT');
      expect(h.last.closed, isTrue);
      expect(h.transports, hasLength(1));
      expect(h.client.status, StompStatus.stopped);
      expect(h.client.stopReason, StompStopReason.requested);
    });

    test('start après stop : les abonnements sont renvoyés', () async {
      final StompHarness h = StompHarness();
      h.client.subscribe(statusTopic, (StompMessage m) {});
      await h.connect();
      await h.client.stop();

      await h.connect();

      expect(h.transports, hasLength(2));
      expect(h.last.commands, <String>['CONNECT', 'SUBSCRIBE']);
      expect(h.client.stopReason, isNull);
    });

    test('start est sans effet quand la connexion tourne déjà', () async {
      final StompHarness h = StompHarness();
      await h.connect();

      h.client.start();
      await pumpEventQueue();

      expect(h.transports, hasLength(1));
    });
  });

  group('trames ERROR (section 5, étape 3)', () {
    test('TOKEN_EXPIRED : jeton renouvelé, puis reconnexion avec le nouveau jeton', () async {
      final StompHarness h = StompHarness();
      await h.connect();

      await h.serverError('TOKEN_EXPIRED');

      expect(h.auth.calls, <String>['credentials', 'renew', 'credentials']);
      expect(h.transports, hasLength(2));
      expect(h.last.frames.single.headers['Authorization'], 'Bearer jeton-2');
      expect(h.client.status, StompStatus.connecting);
    });

    test('TOKEN_EXPIRED, renouvellement refusé : session expirée, aucune reconnexion', () async {
      final StompHarness h = StompHarness(auth: FakeAuth()..renewResult = false);
      await h.connect();

      await h.serverError('TOKEN_EXPIRED');
      await h.clock.advance(const Duration(minutes: 2));

      expect(h.transports, hasLength(1));
      expect(h.client.status, StompStatus.stopped);
      expect(h.client.stopReason, StompStopReason.sessionExpired);
    });

    test('TOKEN_EXPIRED, renouvellement en panne passagère : nouvelle tentative plus tard', () async {
      final StompHarness h = StompHarness(auth: FakeAuth()..renewError = StateError('réseau'));
      await h.connect();

      await h.serverError('TOKEN_EXPIRED');
      expect(h.client.status, StompStatus.waiting);
      expect(h.client.stopReason, isNull);

      h.auth.renewError = null;
      await h.clock.advance(const Duration(seconds: 1));
      expect(h.transports.length, 2);
    });

    test('UNAUTHENTICATED : renouvelé une fois, puis session expirée au second refus', () async {
      final StompHarness h = StompHarness();
      await h.start();

      await h.serverError('UNAUTHENTICATED');
      expect(h.auth.calls, <String>['credentials', 'renew', 'credentials']);
      expect(h.transports, hasLength(2));
      expect(h.last.frames.single.headers['Authorization'], 'Bearer jeton-2');

      await h.serverError('UNAUTHENTICATED');
      await h.clock.advance(const Duration(minutes: 2));

      expect(h.auth.calls.last, 'refused');
      expect(h.auth.calls.where((String c) => c == 'renew'), hasLength(1));
      expect(h.transports, hasLength(2));
      expect(h.client.stopReason, StompStopReason.sessionExpired);
    });

    test('ACCOUNT_DISABLED : compte désactivé, aucune reconnexion ni renouvellement', () async {
      final StompHarness h = StompHarness();
      await h.connect();

      await h.serverError('ACCOUNT_DISABLED');
      await h.clock.advance(const Duration(minutes: 2));

      expect(h.auth.calls, <String>['credentials', 'disabled']);
      expect(h.transports, hasLength(1));
      expect(h.client.status, StompStatus.stopped);
      expect(h.client.stopReason, StompStopReason.accountDisabled);
    });

    test('TABLET_REVOKED et TABLET_IDENTITY_REQUIRED : arrêt sans reconnexion, motif transmis une fois', () async {
      for (final (String code, String call) in <(String, String)>[
        ('TABLET_REVOKED', 'tablet:tabletRevoked'),
        ('TABLET_IDENTITY_REQUIRED', 'tablet:tabletIdentityRequired'),
      ]) {
        final StompHarness h = StompHarness();
        await h.connect();

        await h.serverError(code);
        await h.clock.advance(const Duration(minutes: 2));

        expect(h.client.status, StompStatus.stopped, reason: code);
        expect(h.client.stopReason, StompStopReason.refused, reason: code);
        expect(h.auth.calls, <String>['credentials', call], reason: code);
        expect(h.transports, hasLength(1), reason: code);
      }
    });

    test('FORBIDDEN : reconnexion avec délai croissant, arrêt au plafond de refus consécutifs', () async {
      final StompHarness h = StompHarness();
      await h.connect();

      await h.serverError('FORBIDDEN');
      expect(h.client.status, StompStatus.waiting);
      await h.clock.advance(const Duration(seconds: 1));
      await h.serverSends(const StompFrame('CONNECTED'));
      await h.serverError('FORBIDDEN');
      expect(h.client.status, StompStatus.waiting);
      await h.clock.advance(const Duration(seconds: 2));
      await h.serverSends(const StompFrame('CONNECTED'));
      await h.serverError('FORBIDDEN');

      expect(h.client.status, StompStatus.stopped);
      expect(h.client.stopReason, StompStopReason.refused);
      expect(h.auth.calls.where((String c) => c != 'credentials'), isEmpty);
    });

    test('un message reçu remet à zéro le compte des refus', () async {
      final StompHarness h = StompHarness();
      final StompSubscription sub = h.client.subscribe(statusTopic, (StompMessage m) {});
      await h.connect();

      for (int i = 0; i < 2; i++) {
        await h.serverError('FORBIDDEN');
        await h.clock.advance(const Duration(seconds: 30));
        await h.serverSends(const StompFrame('CONNECTED'));
      }
      await h.serverMessage(sub);
      await h.serverError('FORBIDDEN');

      expect(h.client.status, StompStatus.waiting);
      expect(h.client.stopReason, isNull);
    });

    test('TOKEN_EXPIRED, panne passagère du renouvellement : la tentative suivante renouvelle avant CONNECT et ne présente jamais l\'ancien jeton', () async {
      final StompHarness h = StompHarness(auth: FakeAuth()..renewError = StateError('réseau'));
      await h.connect();

      await h.serverError('TOKEN_EXPIRED');
      expect(h.client.status, StompStatus.waiting);
      h.auth.renewError = null;
      await h.clock.advance(const Duration(seconds: 1));

      expect(h.auth.calls.where((String c) => c == 'renew'), hasLength(2));
      expect(h.transports, hasLength(2));
      expect(h.last.frames.single.headers['Authorization'], 'Bearer jeton-2');
    });

    test('TOKEN_EXPIRED puis arrêt et redémarrage : le jeton refusé n\'est jamais représenté', () async {
      final StompHarness h = StompHarness(auth: FakeAuth()..renewError = StateError('réseau'));
      await h.connect();
      await h.serverError('TOKEN_EXPIRED');
      await h.client.stop();
      h.auth.renewError = null;

      await h.start();

      expect(h.auth.calls.where((String c) => c == 'renew'), hasLength(2));
      expect(h.transports, hasLength(2));
      expect(h.last.frames.single.headers['Authorization'], 'Bearer jeton-2');
    });

    test('TOKEN_EXPIRED dans une session non stable, arrêt pendant l\'attente, redémarrage : renouvellement avant CONNECT, ancien jeton jamais représenté', () async {
      final StompHarness h = StompHarness();
      await h.connect();
      await h.serverError('TOKEN_EXPIRED');
      await h.serverError('TOKEN_EXPIRED');
      expect(h.client.status, StompStatus.waiting);
      await h.client.stop();

      await h.start();

      expect(h.auth.calls.where((String c) => c == 'renew'), hasLength(2));
      expect(h.transports, hasLength(3));
      expect(h.last.frames.single.headers['Authorization'], 'Bearer jeton-3');
    });

    test('TOKEN_EXPIRED répété sans CONNECTED : pas de renouvellement immédiat en chaîne', () async {
      final StompHarness h = StompHarness();
      await h.connect();

      await h.serverError('TOKEN_EXPIRED');
      expect(h.auth.calls.where((String c) => c == 'renew'), hasLength(1));
      expect(h.transports, hasLength(2));

      await h.serverError('TOKEN_EXPIRED');
      expect(h.auth.calls.where((String c) => c == 'renew'), hasLength(1));
      expect(h.transports, hasLength(2));
      expect(h.client.status, StompStatus.waiting);
      expect(h.clock.pending.single, const Duration(seconds: 2));

      await h.clock.advance(const Duration(seconds: 2));
      expect(h.auth.calls.where((String c) => c == 'renew'), hasLength(2));
      expect(h.transports, hasLength(3));
      expect(h.last.frames.single.headers['Authorization'], 'Bearer jeton-3');
    });

    test('TOKEN_EXPIRED juste après chaque CONNECTED : le délai croissant est gardé', () async {
      final StompHarness h = StompHarness();
      await h.connect();
      await h.serverError('TOKEN_EXPIRED');
      await h.serverSends(const StompFrame('CONNECTED'));

      await h.serverError('TOKEN_EXPIRED');

      expect(h.auth.calls.where((String c) => c == 'renew'), hasLength(1));
      expect(h.client.status, StompStatus.waiting);
      expect(h.clock.pending.single, const Duration(seconds: 2));
    });

    test('TOKEN_EXPIRED après une session stable : renouvellement immédiat', () async {
      final StompHarness h = StompHarness();
      await h.connect();
      await h.serverError('TOKEN_EXPIRED');
      await h.serverSends(const StompFrame('CONNECTED'));
      await h.clock.advance(const Duration(seconds: 30));

      await h.serverError('TOKEN_EXPIRED');

      expect(h.auth.calls.where((String c) => c == 'renew'), hasLength(2));
      expect(h.transports, hasLength(3));
    });

    test('RATE_LIMITED et erreur inconnue : délai croissant', () async {
      for (final String code in <String>['RATE_LIMITED', 'INTERNAL']) {
        final StompHarness h = StompHarness();
        await h.connect();

        await h.serverError(code);

        expect(h.client.status, StompStatus.waiting, reason: code);
        expect(h.clock.pending.single, const Duration(seconds: 1), reason: code);
      }
    });
  });

  group('garde-fous', () {
    test('un canal rendu après le délai de connexion est fermé', () async {
      final StompHarness h = StompHarness(
        config: const StompConfig(connectTimeout: Duration(milliseconds: 20)),
      );
      final Completer<StompTransport> gate = Completer<StompTransport>();
      h.gate = gate;
      await h.start();
      await Future<void>.delayed(const Duration(milliseconds: 80));
      expect(h.client.status, StompStatus.waiting);

      final FakeTransport abandoned = FakeTransport();
      gate.complete(abandoned);
      await pumpEventQueue();

      expect(abandoned.closed, isTrue);
      expect(abandoned.sent, isEmpty, reason: 'aucun CONNECT sur un canal abandonné');
    });

    test('url non sécurisée refusée, sauf ws vers un hôte local en debug', () {
      StompClient build(String url, {bool debug = false}) => StompClient(
        url: Uri.parse(url),
        auth: FakeAuth(),
        connect: (Uri u) async => FakeTransport(),
        debug: debug,
      );

      expect(() => build('ws://api.test/ws', debug: true), throwsArgumentError);
      expect(() => build('https://api.test/ws'), throwsArgumentError);
      expect(() => build('ws://10.0.2.2:8080/ws'), throwsArgumentError);
      expect(build('wss://api.test/ws'), isA<StompClient>());
      expect(build('ws://10.0.2.2:8080/ws', debug: true), isA<StompClient>());
    });

    test('un jeton qui casserait la trame n\'est jamais envoyé', () async {
      for (final String token in <String>['a\nb', 'a\rb', 'a\u0000b']) {
        final StompHarness h = StompHarness(auth: FakeAuth()..token = token);

        await h.start();

        expect(h.transports, isEmpty, reason: token);
        expect(h.client.status, StompStatus.stopped);
        expect(h.client.stopReason, StompStopReason.refused);
      }
    });

    test('tampon dépassé : connexion fermée puis rétablie', () async {
      final StompHarness h = StompHarness(config: const StompConfig(maxFrameLength: 100));
      await h.connect();

      h.last.serverSendsRaw('MESSAGE\n${'x' * 200}');
      await pumpEventQueue();

      expect(h.client.status, StompStatus.waiting);
      expect(h.transports.first.closed, isTrue);
      await h.clock.advance(const Duration(seconds: 1));
      expect(h.transports, hasLength(2));
    });
  });

  test('dispose : plus d\'événement ni de minuteur', () async {
    final StompHarness h = StompHarness();
    await h.connect(heartBeat: '10000,10000');

    await h.client.dispose();

    expect(h.clock.pending, isEmpty);
    expect(h.last.closed, isTrue);
  });
}
