import 'dart:async';
import 'dart:io' show File;

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/foundation.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support.dart';

const String _userA = 'aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa';
const String _userB = 'bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb';

void main() {
  final DateTime start = DateTime.utc(2026, 11, 22, 10);
  late SessionHarness h;

  tearDown(() => h.dispose());

  group('démarrage', () {
    test('rétablit la session depuis le stockage sécurisé', () async {
      h = SessionHarness(store: storeWithSession(_userA, start: start), start: start);

      final SessionState state = await h.loaded();

      expect(state, isA<SessionSignedIn>());
      expect((state as SessionSignedIn).userId, _userA);
      expect(state.accessTokenExpiresAt, start.add(const Duration(seconds: 300)));
      expect(await h.controller.accessToken(), isNotNull);
      expect(h.refresher.received, isEmpty);
    });

    test('sans jetons enregistrés : déconnecté', () async {
      h = SessionHarness(start: start);
      expect(await h.loaded(), isA<SessionSignedOut>());
      expect(await h.controller.accessToken(), isNull);
    });

    test('stockage illisible : session expirée (et non déconnecté), actions mises à l’écart, sans erreur', () async {
      final FakeQueue queue = FakeQueue();
      final FakeSecureStore store = storeWithSession(_userA, start: start)..failReads = true;
      h = SessionHarness(store: store, listeners: <UserScopeListener>[queue], start: start);

      expect(await h.loaded(), const SessionExpired(SessionEndReason.refreshExpired));

      expect(await h.controller.accessToken(), isNull);
      expect(queue.expiredCalls, 1);
      expect(queue.userChangedCalls, 0);
      expect(queue.ordinary, isEmpty);
      expect(queue.isolated, <String>['a1', 'a2']);
    });

    test('jetons mal formés dans le stockage : même traitement que des jetons illisibles', () async {
      final FakeQueue queue = FakeQueue();
      final FakeSecureStore store = FakeSecureStore(<String, String>{
        SecureTokenStore.tokensKey: '{pas du json',
        SecureTokenStore.lastUserKey: _userA,
      });
      h = SessionHarness(store: store, listeners: <UserScopeListener>[queue], start: start);

      expect(await h.loaded(), const SessionExpired(SessionEndReason.refreshExpired));
      expect(queue.expiredCalls, 1);
      expect(queue.isolated, <String>['a1', 'a2']);
    });

    test('sans jetons enregistrés : déconnecté, aucune action mise à l’écart', () async {
      final FakeQueue queue = FakeQueue();
      h = SessionHarness(listeners: <UserScopeListener>[queue], start: start);

      expect(await h.loaded(), isA<SessionSignedOut>());
      expect(queue.expiredCalls, 0);
      expect(queue.ordinary, <String>['a1', 'a2']);
    });

    test('plus de jetons mais un dernier compte connu : actions mises à l’écart, déconnecté', () async {
      final FakeQueue queue = FakeQueue();
      final FakeSecureStore store = storeWithSession(_userA, start: start)..values.remove(SecureTokenStore.tokensKey);
      h = SessionHarness(store: store, listeners: <UserScopeListener>[queue], start: start);

      expect(await h.loaded(), isA<SessionSignedOut>());

      expect(queue.expiredCalls, 1);
      expect(queue.isolated, <String>['a1', 'a2']);
    });

    test('jeton échu avec mise à l’écart en échec, puis redémarrage : refaite, et l’autre chauffeur ne purge rien', () async {
      final FakeSecureStore store = storeWithSession(_userA, start: start, refreshExpiresIn: 10);
      final _FlakyQueue first = _FlakyQueue(expiredFailures: 99);
      h = SessionHarness(
        store: store,
        listeners: <UserScopeListener>[first],
        start: start.add(const Duration(hours: 1)),
      );
      expect(await h.loaded(), const SessionExpired(SessionEndReason.refreshExpired), reason: 'jeton échu au démarrage');
      expect(store.values.containsKey(SecureTokenStore.tokensKey), isFalse);
      expect(first.log, <String>['expired'], reason: 'mise à l’écart en échec');
      h.dispose();

      final FakeQueue queue = FakeQueue();
      h = SessionHarness(store: store, listeners: <UserScopeListener>[queue], start: start.add(const Duration(hours: 1)));
      expect(await h.loaded(), isA<SessionSignedOut>());
      expect(queue.expiredCalls, 1);

      await h.controller.signIn(grantFor(_userB));

      expect(queue.isolated, <String>['a1', 'a2']);
      expect(queue.userChangedCalls, 1);
    });

    test('déconnexion volontaire puis redémarrage : aucun compte connu, rien n’est mis à l’écart', () async {
      final FakeQueue queue = FakeQueue();
      h = SessionHarness(store: storeWithSession(_userA, start: start), listeners: <UserScopeListener>[queue], start: start);
      await h.loaded();
      await h.controller.signOut();
      expect(h.store.values.containsKey(SecureTokenStore.lastUserKey), isFalse);
      final FakeSecureStore store = h.store;
      h.dispose();

      final FakeQueue restarted = FakeQueue();
      h = SessionHarness(store: store, listeners: <UserScopeListener>[restarted], start: start);

      expect(await h.loaded(), isA<SessionSignedOut>());
      expect(restarted.expiredCalls, 0);
      expect(restarted.ordinary, <String>['a1', 'a2']);
    });

    test('déconnexion interrompue (purge en échec) puis redémarrage : actions mises à l’écart', () async {
      final FakeQueue failing = FakeQueue()..failure = StateError('base verrouillée');
      h = SessionHarness(store: storeWithSession(_userA, start: start), listeners: <UserScopeListener>[failing], start: start);
      await h.loaded();
      await h.controller.signOut();
      final FakeSecureStore store = h.store;
      expect(store.values.containsKey(SecureTokenStore.lastUserKey), isTrue, reason: 'compte non oublié : purge non faite');
      h.dispose();

      final FakeQueue restarted = FakeQueue();
      h = SessionHarness(store: store, listeners: <UserScopeListener>[restarted], start: start);
      await h.loaded();

      expect(restarted.expiredCalls, 1);
    });

    test('jetons illisibles puis un autre chauffeur se connecte : isolées d’abord, purge des autres ensuite', () async {
      final FakeQueue queue = FakeQueue();
      final FakeSecureStore store = storeWithSession(_userA, start: start)..failReads = true;
      h = SessionHarness(store: store, listeners: <UserScopeListener>[queue], start: start);
      await h.loaded();
      store.failReads = false;

      await h.controller.signIn(grantFor(_userB));

      expect(queue.isolated, <String>['a1', 'a2'], reason: 'les actions du premier chauffeur survivent');
      expect(queue.userChangedCalls, 1);
      expect((h.current as SessionSignedIn).userId, _userB);
    });

    test('jetons illisibles puis le même chauffeur se reconnecte : aucune purge', () async {
      final FakeQueue queue = FakeQueue();
      final FakeSecureStore store = storeWithSession(_userA, start: start)..failReads = true;
      h = SessionHarness(store: store, listeners: <UserScopeListener>[queue], start: start);
      await h.loaded();
      store.failReads = false;

      await h.controller.signIn(grantFor(_userA, marker: 'c'));

      expect(queue.userChangedCalls, 0);
      expect(queue.isolated, <String>['a1', 'a2']);
      expect((h.current as SessionSignedIn).userId, _userA);
    });

    test('mise à l’écart en échec au démarrage : refaite avant toute purge à la connexion d’un autre chauffeur', () async {
      final _FlakyQueue queue = _FlakyQueue(expiredFailures: 1);
      final FakeSecureStore store = storeWithSession(_userA, start: start)..failReads = true;
      h = SessionHarness(store: store, listeners: <UserScopeListener>[queue], start: start);
      await h.loaded();
      store.failReads = false;
      expect(queue.log, <String>['expired']);

      await h.controller.signIn(grantFor(_userB));

      expect(queue.log, <String>['expired', 'expired', 'changed']);
      expect((h.current as SessionSignedIn).userId, _userB);
    });

    test('mise à l’écart toujours en échec : la connexion d’un autre chauffeur est refusée, rien n’est purgé', () async {
      final _FlakyQueue queue = _FlakyQueue(expiredFailures: 99);
      final FakeSecureStore store = storeWithSession(_userA, start: start)..failReads = true;
      h = SessionHarness(store: store, listeners: <UserScopeListener>[queue], start: start);
      await h.loaded();
      store.failReads = false;

      await expectLater(h.controller.signIn(grantFor(_userB)), throwsA(isA<SessionException>()));

      expect(queue.log, <String>['expired', 'expired'], reason: 'onUserChanged (purge) n’est jamais appelé');
      expect(h.current, isA<SessionExpired>());
    });

    test('mise à l’écart en échec : le même chauffeur peut se reconnecter, sans purge', () async {
      final _FlakyQueue queue = _FlakyQueue(expiredFailures: 99);
      final FakeSecureStore store = storeWithSession(_userA, start: start)..failReads = true;
      h = SessionHarness(store: store, listeners: <UserScopeListener>[queue], start: start);
      await h.loaded();
      store.failReads = false;

      await h.controller.signIn(grantFor(_userA, marker: 'c'));

      expect(queue.log, <String>['expired']);
      expect((h.current as SessionSignedIn).userId, _userA);
    });

    test('jeton de renouvellement échu : session expirée, jetons effacés', () async {
      final FakeQueue queue = FakeQueue();
      h = SessionHarness(
        store: storeWithSession(_userA, start: start),
        listeners: <UserScopeListener>[queue],
        start: start.add(const Duration(hours: 1)),
      );

      final SessionState state = await h.loaded();

      expect(state, const SessionExpired(SessionEndReason.refreshExpired));
      expect(h.store.values.containsKey(SecureTokenStore.tokensKey), isFalse);
      expect(queue.expiredCalls, 1);
      expect(queue.userChangedCalls, 0);
    });
  });

  group('signIn', () {
    test('enregistre les jetons dans le stockage sécurisé et ouvre la session', () async {
      h = SessionHarness(start: start);
      await h.loaded();

      await h.controller.signIn(grantFor(_userA));

      expect(h.current, SessionSignedIn(
        userId: _userA,
        accessTokenExpiresAt: start.add(const Duration(seconds: 300)),
      ));
      expect(h.store.values.keys, containsAll(<String>[
        SecureTokenStore.tokensKey,
        SecureTokenStore.lastUserKey,
      ]));
      expect(await h.controller.accessToken(), grantFor(_userA).accessToken);
    });

    test('seul le stockage sécurisé est écrit, et seulement sous ses deux clés', () async {
      h = SessionHarness(start: start);
      await h.loaded();
      await h.controller.signIn(grantFor(_userA));
      h.clock.now = start.add(const Duration(seconds: 280));
      h.refresher.grantFor = (int call) => grantFor(_userA, marker: 'b');
      await h.controller.accessToken();
      await h.controller.signOut();

      expect(h.store.writes.toSet(), <String>{
        SecureTokenStore.tokensKey,
        SecureTokenStore.lastUserKey,
      });
    });

    test('un autre utilisateur que le dernier connu : onUserChanged avant l’ouverture', () async {
      final FakeQueue queue = FakeQueue();
      h = SessionHarness(
        store: storeWithSession(_userA, start: start),
        listeners: <UserScopeListener>[queue],
        start: start,
      );
      await h.loaded();
      String? storedAtPurge;
      queue.onChanged = () => storedAtPurge = h.store.values[SecureTokenStore.tokensKey];

      await h.controller.signIn(grantFor(_userB, marker: 'b'));

      expect(queue.userChangedCalls, 1);
      expect(storedAtPurge, contains('refresh-a'), reason: 'la purge précède l’écriture des nouveaux jetons');
      expect(h.store.values[SecureTokenStore.tokensKey], contains('refresh-b'));
      expect((h.current as SessionSignedIn).userId, _userB);
    });

    test('le même utilisateur, ou le premier : aucune purge', () async {
      final FakeQueue queue = FakeQueue();
      h = SessionHarness(listeners: <UserScopeListener>[queue], start: start);
      await h.loaded();

      await h.controller.signIn(grantFor(_userA));
      await h.controller.signIn(grantFor(_userA, marker: 'b'));

      expect(queue.userChangedCalls, 0);
    });

    test('reconnexion d’un autre compte après une expiration : actions isolées non purgées', () async {
      final FakeQueue queue = FakeQueue();
      h = SessionHarness(
        store: storeWithSession(_userA, start: start),
        listeners: <UserScopeListener>[queue],
        start: start,
      );
      await h.loaded();
      h.refresher.failure = const TokenRefreshRejected();
      h.clock.now = start.add(const Duration(seconds: 290));
      await h.controller.accessToken();
      expect(h.current, const SessionExpired(SessionEndReason.refreshRejected));
      expect(queue.isolated, <String>['a1', 'a2']);

      await h.controller.signIn(grantFor(_userB));

      expect(queue.userChangedCalls, 1);
      expect(queue.isolated, <String>['a1', 'a2'], reason: 'les actions isolées survivent à onUserChanged');
      expect((h.current as SessionSignedIn).userId, _userB);
    });

    test('purge impossible : la connexion échoue, rien n’est enregistré', () async {
      final FakeQueue queue = FakeQueue()..failure = StateError('base verrouillée');
      h = SessionHarness(
        store: storeWithSession(_userA, start: start)..values.remove(SecureTokenStore.tokensKey),
        listeners: <UserScopeListener>[queue],
        start: start,
      );
      await h.loaded();

      await expectLater(h.controller.signIn(grantFor(_userB)), throwsA(isA<SessionException>()));

      expect(h.current, isA<SessionSignedOut>());
      expect(h.store.values.containsKey(SecureTokenStore.tokensKey), isFalse);
    });

    test('jetons inutilisables ou stockage en panne : SessionException à message fixe', () async {
      h = SessionHarness(start: start);
      await h.loaded();
      await expectLater(
        h.controller.signIn(const SessionGrant(
          accessToken: 'opaque', refreshToken: 'r', expiresIn: 1, refreshExpiresIn: 1,
        )),
        throwsA(isA<SessionException>()),
      );
      h.store.failWrites = true;
      final SessionGrant grant = grantFor(_userA, marker: 'secret');
      try {
        await h.controller.signIn(grant);
        fail('une SessionException était attendue');
      } on SessionException catch (e) {
        expect(e.toString(), isNot(contains(grant.accessToken)));
        expect(e.toString(), isNot(contains(grant.refreshToken)));
      }
      expect(h.current, isA<SessionSignedOut>());
    });
  });

  group('signOut', () {
    test('efface les jetons avant d’appeler Keycloak, puis prévient les écouteurs', () async {
      final FakeQueue queue = FakeQueue();
      h = SessionHarness(
        store: storeWithSession(_userA, start: start),
        listeners: <UserScopeListener>[queue],
        start: start,
      );
      await h.loaded();
      final List<String> order = <String>[];
      bool tokensGoneAtEnd = false;
      h.ender.onEnd = () {
        order.add('keycloak');
        tokensGoneAtEnd = !h.store.values.containsKey(SecureTokenStore.tokensKey);
      };
      h.store.onDelete = (String key) => order.add('efface $key');
      queue.onChanged = () => order.add('écouteurs');

      await h.controller.signOut();

      expect(tokensGoneAtEnd, isTrue);
      expect(order, <String>[
        'efface ${SecureTokenStore.tokensKey}',
        'keycloak',
        'écouteurs',
        'efface ${SecureTokenStore.lastUserKey}',
      ]);
      expect(h.ender.received, <String>['refresh-a']);
      expect(h.current, isA<SessionSignedOut>());
      expect(queue.userChangedCalls, 1);
      expect(queue.expiredCalls, 0);
      expect(await h.controller.accessToken(), isNull);
    });

    test('un échec de l’appel Keycloak ne bloque pas la déconnexion', () async {
      h = SessionHarness(store: storeWithSession(_userA, start: start), start: start);
      await h.loaded();
      h.ender.failure = const NetworkUnavailable(NetworkFailure.unreachable);

      await h.controller.signOut();

      expect(h.current, isA<SessionSignedOut>());
      expect(h.store.values, isEmpty);
    });

    test('effacement impossible : l’état est déconnecté et une erreur à message fixe remonte', () async {
      h = SessionHarness(store: storeWithSession(_userA, start: start), start: start);
      await h.loaded();
      h.store.failDeletes = true;

      await expectLater(h.controller.signOut(), throwsA(isA<SessionException>()));

      expect(h.current, isA<SessionSignedOut>());
      expect(await h.controller.accessToken(), isNull);
    });
  });

  group('renouvellement', () {
    test('un jeton loin de l’expiration n’est pas renouvelé', () async {
      h = SessionHarness(store: storeWithSession(_userA, start: start), start: start);
      await h.loaded();
      h.clock.now = start.add(const Duration(seconds: 200));

      expect(await h.controller.accessToken(), grantFor(_userA).accessToken);
      expect(h.refresher.received, isEmpty);
    });

    test('un jeton proche de l’expiration est renouvelé une seule fois malgré des appels simultanés', () async {
      h = SessionHarness(store: storeWithSession(_userA, start: start), start: start);
      await h.loaded();
      h.clock.now = start.add(const Duration(seconds: 250));
      h.refresher.gate = Completer<SessionGrant>();

      final List<Future<String?>> calls = <Future<String?>>[
        h.controller.accessToken(),
        h.controller.accessToken(),
        h.controller.accessToken(),
      ];
      await Future<void>.delayed(Duration.zero);
      h.refresher.gate!.complete(grantFor(_userA, marker: 'b'));

      final List<String?> tokens = await Future.wait(calls);
      expect(h.refresher.received, <String>['refresh-a']);
      expect(tokens, everyElement(grantFor(_userA, marker: 'b').accessToken));
      // Nouvelles échéances, stockées.
      expect((h.current as SessionSignedIn).accessTokenExpiresAt, h.clock.now.add(const Duration(seconds: 300)));
      expect(h.store.values[SecureTokenStore.tokensKey], contains('refresh-b'));
    });

    test('le nouveau jeton de renouvellement remplace l’ancien (rotation)', () async {
      h = SessionHarness(store: storeWithSession(_userA, start: start), start: start);
      await h.loaded();
      h.refresher.grantFor = (int call) => grantFor(_userA, marker: 'r$call');

      h.clock.now = start.add(const Duration(seconds: 250));
      await h.controller.accessToken();
      h.clock.now = start.add(const Duration(seconds: 520));
      await h.controller.accessToken();

      expect(h.refresher.received, <String>['refresh-a', 'refresh-r1']);
      expect(h.store.values[SecureTokenStore.tokensKey], isNot(contains('refresh-a')));
    });

    test('renouvellement refusé : session expirée, jetons effacés, écouteurs prévenus sans purge', () async {
      final FakeQueue queue = FakeQueue();
      h = SessionHarness(
        store: storeWithSession(_userA, start: start),
        listeners: <UserScopeListener>[queue],
        start: start,
      );
      await h.loaded();
      h.clock.now = start.add(const Duration(seconds: 250));
      h.refresher.failure = const TokenRefreshRejected();

      expect(await h.controller.accessToken(), isNull);

      expect(h.current, const SessionExpired(SessionEndReason.refreshRejected));
      expect(h.store.values.containsKey(SecureTokenStore.tokensKey), isFalse);
      expect(queue.expiredCalls, 1);
      expect(queue.userChangedCalls, 0);
      expect(queue.isolated, <String>['a1', 'a2']);
      expect(h.ender.received, isEmpty, reason: 'ce n’est pas une déconnexion volontaire');
    });

    test('jeton de renouvellement échu : expiration sans appel réseau', () async {
      h = SessionHarness(store: storeWithSession(_userA, start: start), start: start);
      await h.loaded();
      h.clock.now = start.add(const Duration(seconds: 1800));

      expect(await h.controller.accessToken(), isNull);

      expect(h.current, const SessionExpired(SessionEndReason.refreshExpired));
      expect(h.refresher.received, isEmpty);
    });

    test('panne passagère : session gardée, jeton encore valide renvoyé', () async {
      h = SessionHarness(store: storeWithSession(_userA, start: start), start: start);
      await h.loaded();
      h.clock.now = start.add(const Duration(seconds: 250));
      h.refresher.failure = const NetworkUnavailable(NetworkFailure.unreachable);

      expect(await h.controller.accessToken(), grantFor(_userA).accessToken);
      expect(h.current, isA<SessionSignedIn>());
      expect(h.store.values.containsKey(SecureTokenStore.tokensKey), isTrue);
    });

    test('panne passagère avec un jeton expiré : l’erreur remonte, session gardée', () async {
      h = SessionHarness(store: storeWithSession(_userA, start: start), start: start);
      await h.loaded();
      h.clock.now = start.add(const Duration(seconds: 400));
      h.refresher.failure = const NetworkUnavailable(NetworkFailure.timeout);

      await expectLater(h.controller.accessToken(), throwsA(isA<NetworkUnavailable>()));
      expect(h.current, isA<SessionSignedIn>());
    });

    test('déconnexion pendant un renouvellement : résultat écarté, rien n’est réécrit', () async {
      h = SessionHarness(store: storeWithSession(_userA, start: start), start: start);
      await h.loaded();
      h.clock.now = start.add(const Duration(seconds: 250));
      h.refresher.gate = Completer<SessionGrant>();
      final Future<String?> pending = h.controller.accessToken();
      await Future<void>.delayed(Duration.zero);

      await h.controller.signOut();
      h.refresher.gate!.complete(grantFor(_userA, marker: 'b'));

      expect(await pending, isNull);
      expect(h.current, isA<SessionSignedOut>());
      expect(h.store.values.containsKey(SecureTokenStore.tokensKey), isFalse);
    });
  });

  group('changement de session pendant un renouvellement', () {
    Future<(Future<String?>, Completer<void>)> pendingRenewal() async {
      h = SessionHarness(store: storeWithSession(_userA, start: start), start: start);
      await h.loaded();
      h.clock.now = start.add(const Duration(seconds: 250));
      h.refresher.grantFor = (int call) => grantFor(_userA, marker: 'b');
      final Completer<void> gate = Completer<void>();
      h.store.writeGate = gate;
      final Future<String?> token = h.controller.accessToken();
      await Future<void>.delayed(Duration.zero);
      expect(h.refresher.received, hasLength(1), reason: 'le renouvellement attend l’écriture');
      return (token, gate);
    }

    test('déconnexion pendant l’écriture : ni jeton rendu, ni session republiée, rien ne reste stocké', () async {
      final (Future<String?> token, Completer<void> gate) = await pendingRenewal();

      final Future<void> signingOut = h.controller.signOut();
      await Future<void>.delayed(Duration.zero);
      gate.complete();
      await signingOut;

      expect(await token, isNull);
      expect(h.current, isA<SessionSignedOut>());
      expect(await h.controller.accessToken(), isNull);
      expect(h.store.values.containsKey(SecureTokenStore.tokensKey), isFalse,
          reason: 'l’effacement passe après l’écriture des jetons renouvelés');
    });

    test('fin de session pendant l’écriture : même résultat', () async {
      final (Future<String?> token, Completer<void> gate) = await pendingRenewal();

      final Future<void> ending = h.controller.endBecause(SessionEndReason.accountDisabled);
      await Future<void>.delayed(Duration.zero);
      gate.complete();
      await ending;

      expect(await token, isNull);
      expect(h.current, const SessionExpired(SessionEndReason.accountDisabled));
      expect(h.store.values.containsKey(SecureTokenStore.tokensKey), isFalse);
    });

    test('accessToken d’une requête de l’ancienne session : SessionChanged, jamais le jeton du nouveau compte', () async {
      h = SessionHarness(store: storeWithSession(_userA, start: start), start: start);
      await h.loaded();
      final int epoch = h.controller.sessionEpoch;

      await h.controller.signOut();
      await h.controller.signIn(grantFor(_userB, marker: 'b'));

      expect(h.controller.sessionEpoch, isNot(epoch));
      await expectLater(
        h.controller.accessToken(expectedEpoch: epoch),
        throwsA(isA<SessionChanged>()),
      );
      expect(await h.controller.accessToken(expectedEpoch: h.controller.sessionEpoch), isNotNull);
    });

    test('un renouvellement ne change pas l’époque', () async {
      h = SessionHarness(store: storeWithSession(_userA, start: start), start: start);
      await h.loaded();
      final int epoch = h.controller.sessionEpoch;
      h.clock.now = start.add(const Duration(seconds: 250));
      h.refresher.grantFor = (int call) => grantFor(_userA, marker: 'b');

      await h.controller.accessToken(expectedEpoch: epoch);

      expect(h.controller.sessionEpoch, epoch);
      expect(h.refresher.received, hasLength(1));
    });
  });

  group('transitions concurrentes', () {
    test('connexion d’un autre compte pendant un renouvellement : la session ancienne est invalidée avant l’écriture', () async {
      h = SessionHarness(store: storeWithSession(_userA, start: start), start: start);
      await h.loaded();
      h.clock.now = start.add(const Duration(seconds: 250));
      h.refresher.gate = Completer<SessionGrant>();
      final Future<String?> renewing = h.controller.accessToken();
      await Future<void>.delayed(Duration.zero);

      // B se connecte : son écriture attend, puis le renouvellement de A se termine pendant l'attente.
      final Completer<void> writeGate = Completer<void>();
      h.store.writeGate = writeGate;
      final Future<void> signingIn = h.controller.signIn(grantFor(_userB, marker: 'b'));
      await Future<void>.delayed(Duration.zero);
      h.refresher.gate!.complete(grantFor(_userA, marker: 'a2'));
      await Future<void>.delayed(Duration.zero);
      writeGate.complete();
      await signingIn;

      expect(await renewing, isNull, reason: 'le renouvellement de A est écarté');
      expect((h.current as SessionSignedIn).userId, _userB);
      expect(h.store.values[SecureTokenStore.tokensKey], contains('refresh-b'));
      expect(h.store.values[SecureTokenStore.tokensKey], isNot(contains('refresh-a2')));
      expect(h.store.values[SecureTokenStore.lastUserKey], _userB);
      expect(await h.controller.accessToken(), grantFor(_userB, marker: 'b').accessToken);
    });

    test('Keycloak qui tarde : la connexion suivante attend le nettoyage de la déconnexion', () async {
      final FakeQueue queue = FakeQueue();
      h = SessionHarness(
        store: storeWithSession(_userA, start: start),
        listeners: <UserScopeListener>[queue],
        start: start,
      );
      await h.loaded();
      h.ender.gate = Completer<void>();

      final Future<void> signingOut = h.controller.signOut();
      await Future<void>.delayed(Duration.zero);
      expect(h.current, isA<SessionSignedOut>(), reason: 'l’interface bascule sans attendre Keycloak');
      final Future<void> signingIn = h.controller.signIn(grantFor(_userB, marker: 'b'));
      await Future<void>.delayed(Duration.zero);
      expect(h.current, isA<SessionSignedOut>(), reason: 'la connexion attend');
      expect(queue.userChangedCalls, 0);

      h.ender.gate!.complete();
      await signingOut;
      await signingIn;

      expect(queue.userChangedCalls, 1, reason: 'une seule purge, celle de A, avant la session de B');
      expect((h.current as SessionSignedIn).userId, _userB);
      expect(h.store.values[SecureTokenStore.lastUserKey], _userB,
          reason: 'le dernier utilisateur de B n’est pas effacé par le nettoyage de A');
      expect(h.store.values[SecureTokenStore.tokensKey], contains('refresh-b'));
    });

    test('fin de session visant une session déjà remplacée : sans effet', () async {
      h = SessionHarness(store: storeWithSession(_userA, start: start), start: start);
      await h.loaded();
      final int epoch = h.controller.sessionEpoch;
      await h.controller.signOut();
      await h.controller.signIn(grantFor(_userB, marker: 'b'));

      await h.controller.endBecause(SessionEndReason.accountDisabled, epoch: epoch);

      expect((h.current as SessionSignedIn).userId, _userB);
      expect(h.store.values.containsKey(SecureTokenStore.tokensKey), isTrue);
    });

    test('écriture impossible pendant la connexion : l’ancienne session est perdue, état déconnecté', () async {
      h = SessionHarness(store: storeWithSession(_userA, start: start), start: start);
      await h.loaded();
      h.store.failWrites = true;

      await expectLater(
        h.controller.signIn(grantFor(_userB, marker: 'b')),
        throwsA(isA<SessionException>()),
      );

      expect(h.current, isA<SessionSignedOut>());
      expect(await h.controller.accessToken(), isNull);
    });
  });

  group('aucune fuite de jeton', () {
    test('ni dans les journaux, ni dans les messages d’erreur', () async {
      final List<String> output = <String>[];
      final DebugPrintCallback previous = debugPrint;
      debugPrint = (String? message, {int? wrapWidth}) => output.add(message ?? '');
      addTearDown(() => debugPrint = previous);
      final List<String> secrets = <String>[];

      await runZoned(
        () async {
          h = SessionHarness(start: start);
          await h.loaded();
          final SessionGrant first = grantFor(_userA, marker: 'secret1');
          secrets.addAll(<String>[first.accessToken, first.refreshToken]);
          await h.controller.signIn(first);
          h.clock.now = start.add(const Duration(seconds: 250));
          final SessionGrant second = grantFor(_userA, marker: 'secret2');
          secrets.addAll(<String>[second.accessToken, second.refreshToken]);
          h.refresher.grantFor = (int call) => second;
          await h.controller.accessToken();
          h.refresher.failure = const TokenRefreshRejected();
          h.clock.now = start.add(const Duration(seconds: 600));
          await h.controller.accessToken();
          await h.controller.signIn(first);
          await h.controller.signOut();
          output.addAll(<String>[
            first.toString(),
            SessionTokens.fromGrant(first, now: start).toString(),
            const TokenRefreshRejected().toString(),
            const SessionException('Stockage sécurisé indisponible.').toString(),
            h.current.toString(),
          ]);
        },
        zoneSpecification: ZoneSpecification(
          print: (Zone self, ZoneDelegate parent, Zone zone, String line) => output.add(line),
        ),
      );

      final String all = output.join('\n');
      for (final String secret in secrets) {
        expect(all, isNot(contains(secret)));
      }
    });

    test('le code des jetons n’écrit que dans le stockage sécurisé', () {
      // ADR 0014, point 4 : jamais dans drift, shared_preferences ni un fichier.
      final Map<String, String> sources = <String, String>{
        for (final String name in <String>[
          'keycloak', 'session_controller', 'session_guard', 'session_request_runner',
          'session_state', 'session_tokens', 'token_store',
        ])
          name: File('lib/src/session/$name.dart').readAsStringSync(),
      };
      // Importations interdites (le code peut en parler dans ses commentaires),
      // écriture de fichier et journaux.
      final RegExp forbidden = RegExp(
        r"""import\s+['"][^'"]*(shared_preferences|drift|path_provider)|"""
        r"""import\s+['"]dart:io['"]\s*;|\bFile\(|\bprint\(|debugPrint|\blog\(""",
      );
      sources.forEach((String name, String code) {
        expect(forbidden.hasMatch(code), isFalse, reason: '$name.dart');
      });
    });
  });
}

/// Écouteur de la file dont la mise à l'écart échoue les [expiredFailures] premières fois.
class _FlakyQueue implements UserScopeListener {
  _FlakyQueue({required this.expiredFailures});

  int expiredFailures;
  final List<String> log = <String>[];

  @override
  Future<void> onUserChanged() async => log.add('changed');

  @override
  Future<void> onSessionExpired() async {
    log.add('expired');
    if (expiredFailures > 0) {
      expiredFailures--;
      throw StateError('base verrouillée');
    }
  }
}
