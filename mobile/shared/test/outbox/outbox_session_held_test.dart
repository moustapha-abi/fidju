import 'dart:async';

import 'package:drift/native.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';

import '../session/support.dart';
import 'outbox_harness.dart';

const String _userA = 'aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa';
const String _userB = 'bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb';

/// Le branchement de l'app chauffeur (`OutboxUserScopeListener`) : la session prévient
/// la file des changements de compte et des expirations.
class _OutboxScope implements UserScopeListener {
  _OutboxScope(this.repository);

  final OutboxRepository repository;

  @override
  Future<void> onUserChanged() => repository.onUserChanged(null);

  @override
  Future<void> onSessionExpired() => repository.onCurrentSessionExpired();
}

/// La vraie session, la vraie file locale (base en mémoire) et un faux serveur.
/// Une deuxième instance sur la même base et le même stockage de jetons représente
/// un redémarrage de l'app.
class _Rig {
  _Rig({required FakeSecureStore store, required DateTime start, OutboxDatabase? database})
    : session = SessionHarness(store: store, start: start),
      database = database ?? OutboxDatabase(NativeDatabase.memory()) {
    outboxStore = OutboxStore(this.database);
    final CurrentUserSource users = session.container.read(sessionCurrentUserSourceProvider);
    final ApiClient client = ApiClient(
      config: ApiConfig(baseUrl: Uri.parse('https://api.exemple.test')),
      httpClient: MockClient((http.Request request) async {
        final SeenRequest seen = SeenRequest(request);
        requests.add(seen);
        return reply(seen);
      }),
      tokens: SessionAccessTokenSource(session.controller),
    );
    final OutboxProcessor processor = OutboxProcessor(
      store: outboxStore,
      client: client,
      users: users,
      config: testConfig,
      now: session.clock.call,
    );
    repository = OutboxRepository(store: outboxStore, processor: processor, users: users, now: session.clock.call);
    session.listeners.add(_OutboxScope(repository));
    _processor = processor;
  }

  final SessionHarness session;
  final OutboxDatabase database;
  late final OutboxStore outboxStore;
  late final OutboxRepository repository;
  late final OutboxProcessor _processor;
  final List<SeenRequest> requests = <SeenRequest>[];
  ServerReply reply = (SeenRequest _) => ok();

  Future<List<OutboxEntry>> rows() => outboxStore.all();

  /// Ce que fait `outboxLifecycleProvider` de l'app chauffeur à chaque connexion :
  /// libère les actions de l'auteur puis lance un envoi.
  Future<List<OutboxOutcome>> releaseAndSend(String userId) async {
    await repository.onUserChanged(userId);
    return repository.process(force: true);
  }

  /// Arrête la session et le processeur ; la base reste ouverte si [closeDatabase] est faux.
  Future<void> close({bool closeDatabase = true}) async {
    session.dispose();
    await _processor.dispose();
    if (closeDatabase) await database.close();
  }
}

void main() {
  final DateTime start = DateTime.utc(2026, 11, 22, 10);
  _Rig? rig;

  tearDown(() async {
    await rig?.close();
    rig = null;
  });

  Future<_Rig> signedInAs(String userId) async {
    final _Rig created = _Rig(store: storeWithSession(userId, start: start), start: start);
    await created.session.loaded();
    return rig = created;
  }

  const Map<String, SessionEndReason> reasons = <String, SessionEndReason>{
    'ACCOUNT_DISABLED': SessionEndReason.accountDisabled,
    'TABLET_REVOKED': SessionEndReason.tabletRevoked,
    'TABLET_IDENTITY_REQUIRED': SessionEndReason.tabletIdentityRequired,
  };

  for (final MapEntry<String, SessionEndReason> refusal in reasons.entries) {
    group('encaissement refusé par ${refusal.key}', () {
      test('la session se termine, l’action est gardée, puis repart à la reconnexion du même chauffeur', () async {
        final _Rig r = await signedInAs(_userA);
        r.reply = (SeenRequest _) => problem(403, refusal.key);

        final EnqueueResult result = await r.repository.enqueue(
          operation: collectPayment,
          body: <String, Object?>{'amountXof': 2000},
        );

        expect(result, isA<Queued>());
        expect(r.session.current, SessionExpired(refusal.value));
        final String key = (result as Queued).idempotencyKey!;
        final List<OutboxEntry> stored = await r.rows();
        expect(stored.single.idempotencyKey, key);
        expect(stored.single.isolated, isTrue);

        // Pas de boucle, session finie ou non.
        expect(await r.repository.process(force: true), isEmpty);
        expect(r.requests, hasLength(1));

        // Nouvelle session du même compte.
        r.reply = (SeenRequest _) => ok();
        await r.session.controller.signIn(grantFor(_userA, marker: 'c'));
        final List<OutboxOutcome> outcomes = await r.releaseAndSend(_userA);

        expect(outcomes.single.result, isA<Sent>());
        expect(r.requests.last.key, key, reason: 'clé d’idempotence d’origine');
        expect(r.requests.last.body, <String, Object?>{'amountXof': 2000});
        expect(r.requests.last.authorization, 'Bearer ${grantFor(_userA, marker: 'c').accessToken}');
        expect(await r.rows(), isEmpty);
      });

      test('un autre chauffeur se connecte : l’action reste isolée, invisible, jamais envoyée sous son jeton', () async {
        final _Rig r = await signedInAs(_userA);
        r.reply = (SeenRequest _) => problem(403, refusal.key);
        final EnqueueResult result = await r.repository.enqueue(operation: collectPayment, body: <String, Object?>{});
        final String key = (result as Queued).idempotencyKey!;
        r.requests.clear();
        r.reply = (SeenRequest _) => ok();

        await r.session.controller.signIn(grantFor(_userB));
        expect(await r.releaseAndSend(_userB), isEmpty);

        expect(r.requests, isEmpty);
        expect((await r.rows()).single.idempotencyKey, key);
        expect(await r.repository.pendingCount(), 0);
        expect(await r.repository.pendingActions(), isEmpty);

        // B travaille puis se déconnecte (purge de l'ADR 0014 pour B seulement).
        await r.repository.enqueue(operation: collectPayment, body: <String, Object?>{'n': 'b'});
        expect(r.requests.single.authorization, 'Bearer ${grantFor(_userB).accessToken}');
        await r.session.controller.signOut();
        expect((await r.rows()).single.idempotencyKey, key);

        // A revient.
        r.requests.clear();
        await r.session.controller.signIn(grantFor(_userA, marker: 'd'));
        final List<OutboxOutcome> outcomes = await r.releaseAndSend(_userA);
        expect(outcomes.single.result, isA<Sent>());
        expect(r.requests.single.key, key);
        expect(await r.rows(), isEmpty);
      });

      test('après un jeton renouvelé : le refus du second essai garde l’action, même clé', () async {
        final _Rig r = await signedInAs(_userA);
        r.session.refresher.grantFor = (int call) => grantFor(_userA, marker: 'b');
        final String renewed = grantFor(_userA, marker: 'b').accessToken;
        r.reply = (SeenRequest request) =>
            (request.authorization ?? '').contains(renewed) ? problem(403, refusal.key) : problem(401, 'UNAUTHENTICATED');

        final EnqueueResult result = await r.repository.enqueue(operation: collectPayment, body: <String, Object?>{});

        expect(result, isA<Queued>());
        expect(r.requests, hasLength(2), reason: 'un seul renouvellement, un seul nouvel essai');
        expect(r.requests.map((SeenRequest s) => s.key).toSet(), hasLength(1));
        expect(r.session.current, SessionExpired(refusal.value));
        expect((await r.rows()).single.isolated, isTrue);
      });
    });
  }

  group('jetons renouvelés avec succès', () {
    test('un 401 suivi d’un succès n’isole rien : l’action part et est supprimée', () async {
      final _Rig r = await signedInAs(_userA);
      r.session.refresher.grantFor = (int call) => grantFor(_userA, marker: 'b');
      final String renewed = grantFor(_userA, marker: 'b').accessToken;
      r.reply = (SeenRequest request) =>
          (request.authorization ?? '').contains(renewed) ? ok() : problem(401, 'UNAUTHENTICATED');

      final EnqueueResult result = await r.repository.enqueue(operation: collectPayment, body: <String, Object?>{});

      expect(result, isA<Sent>());
      expect(await r.rows(), isEmpty);
      expect(r.session.current, isA<SessionSignedIn>());
    });
  });

  for (final String code in reasons.keys) {
    group('refus $code reçu en retard, après la fin de la session qui l\'a provoqué', () {
      /// A a une action en vol ; le serveur ne répond qu'à la demande du test. Pendant ce
      /// temps la session de A se termine (`endBecause`), et la réponse arrive ensuite.
      Future<(_Rig, Completer<http.Response>, String, Future<EnqueueResult>)> inFlightThenSessionEnded() async {
        final _Rig r = await signedInAs(_userA);
        final Completer<http.Response> response = Completer<http.Response>();
        final Completer<void> arrived = Completer<void>();
        r.reply = (SeenRequest _) {
          if (arrived.isCompleted) return ok();
          arrived.complete();
          return response.future;
        };
        final Future<EnqueueResult> first = r.repository.enqueue(
          operation: collectPayment,
          body: <String, Object?>{'n': 1},
        );
        await arrived.future;
        final String key = (await r.rows()).single.idempotencyKey;
        await r.session.controller.endBecause(SessionEndReason.refreshRejected);
        expect((await r.rows()).single.isolated, isTrue, reason: 'isolée à la fin de la session');
        return (r, response, key, first);
      }

      test('même chauffeur reconnecté, nouvelle action en file : les deux partent, dans l\'ordre, avec leurs clés', () async {
        final (_Rig r, Completer<http.Response> lateReply, String firstKey, Future<EnqueueResult> first) = await inFlightThenSessionEnded();

        await r.session.controller.signIn(grantFor(_userA, marker: 'c'));
        await r.repository.onUserChanged(_userA);
        final Future<EnqueueResult> second = r.repository.enqueue(
          operation: collectPayment,
          body: <String, Object?>{'n': 2},
        );
        final Future<List<OutboxOutcome>> cycle = r.repository.process(force: true);

        lateReply.complete(problem(403, code));
        await first;
        await second;
        await cycle;
        await r.repository.process(force: true);

        expect(r.session.current, isA<SessionSignedIn>(), reason: 'la nouvelle session n\'est pas touchée');
        expect(r.requests, hasLength(3), reason: 'la requête en retard, puis une seule fois chacune');
        expect(r.requests[1].key, firstKey, reason: 'clé d\'origine');
        expect(r.requests[1].body, <String, Object?>{'n': 1});
        expect(r.requests[2].body, <String, Object?>{'n': 2});
        expect(r.requests[2].key, isNot(firstKey));
        final String renewed = 'Bearer ${grantFor(_userA, marker: 'c').accessToken}';
        expect(r.requests[1].authorization, renewed);
        expect(r.requests[2].authorization, renewed);
        expect(await r.rows(), isEmpty);
      });

      test('même chauffeur reconnecté : l\'action n\'est ni isolée ni supprimée, sans boucle', () async {
        final (_Rig r, Completer<http.Response> lateReply, String firstKey, Future<EnqueueResult> first) = await inFlightThenSessionEnded();

        await r.session.controller.signIn(grantFor(_userA, marker: 'c'));
        await r.repository.onUserChanged(_userA);
        lateReply.complete(problem(403, code));
        expect(await first, isA<Queued>());

        final List<OutboxEntry> stored = await r.rows();
        expect(stored.single.idempotencyKey, firstKey);
        expect(stored.single.isolated, isFalse);
        expect(stored.single.lastErrorCode, code);
        expect(await r.repository.pendingCount(), 1);
        expect(r.requests, hasLength(1), reason: 'aucun renvoi tant qu\'aucun cycle n\'est lancé');
      });

      test('un autre chauffeur se connecte : l\'action reste isolée, jamais envoyée sous son jeton', () async {
        final (_Rig r, Completer<http.Response> lateReply, String firstKey, Future<EnqueueResult> first) = await inFlightThenSessionEnded();

        await r.session.controller.signIn(grantFor(_userB));
        final Future<List<OutboxOutcome>> cycle = r.releaseAndSend(_userB);
        lateReply.complete(problem(403, code));

        expect(await cycle, isEmpty);
        await first;
        expect(r.requests, hasLength(1), reason: 'seulement la requête de A');
        final List<OutboxEntry> stored = await r.rows();
        expect(stored.single.idempotencyKey, firstKey);
        expect(stored.single.isolated, isTrue);
        expect(await r.repository.pendingCount(), 0);
        expect(await r.repository.pendingActions(), isEmpty);
        expect(r.session.current, isA<SessionSignedIn>());
      });

      test('fin de session sans reconnexion : l\'action reste isolée, rien n\'est renvoyé', () async {
        final (_Rig r, Completer<http.Response> lateReply, String firstKey, Future<EnqueueResult> first) = await inFlightThenSessionEnded();

        lateReply.complete(problem(403, code));
        expect(await first, isA<Queued>());

        expect(r.session.current, const SessionExpired(SessionEndReason.refreshRejected));
        final List<OutboxEntry> stored = await r.rows();
        expect(stored.single.idempotencyKey, firstKey);
        expect(stored.single.isolated, isTrue);
        expect(stored.single.lastErrorCode, code);
        expect(await r.repository.process(force: true), isEmpty);
        expect(r.requests, hasLength(1));
        expect(await r.repository.pendingCount(), 0);
      });
    });
  }

  group('jetons illisibles au démarrage', () {
    /// Un chauffeur A a une action en file (réseau coupé), puis l'app redémarre avec
    /// des jetons illisibles.
    Future<(_Rig, FakeSecureStore, String)> restartWithUnreadableTokens() async {
      final FakeSecureStore store = storeWithSession(_userA, start: start);
      final _Rig before = _Rig(store: store, start: start)..reply = (SeenRequest _) => throw http.ClientException('coupure');
      await before.session.loaded();
      final EnqueueResult queued = await before.repository.enqueue(
        operation: collectPayment,
        body: <String, Object?>{'amountXof': 3000},
      );
      expect(queued, isA<Queued>());
      final String key = (queued as Queued).idempotencyKey!;
      expect((await before.rows()).single.isolated, isFalse);
      await before.close(closeDatabase: false);

      store.failReads = true;
      final _Rig after = _Rig(store: store, start: start, database: before.database);
      rig = after;
      expect(await after.session.loaded(), isA<SessionExpired>(), reason: 'session expirée, pas déconnecté');
      store.failReads = false;
      return (after, store, key);
    }

    test('les actions du chauffeur sont mises à l’écart dès le démarrage', () async {
      final (_Rig after, _, String key) = await restartWithUnreadableTokens();

      final List<OutboxEntry> stored = await after.rows();
      expect(stored.single.idempotencyKey, key);
      expect(stored.single.isolated, isTrue);
      expect(await after.repository.pendingCount(), 0);
      expect(await after.repository.process(force: true), isEmpty);
      expect(after.requests, isEmpty);
    });

    test('un autre chauffeur se connecte : les actions du premier ne sont ni envoyées, ni montrées, ni supprimées', () async {
      final (_Rig after, _, String key) = await restartWithUnreadableTokens();

      await after.session.controller.signIn(grantFor(_userB));
      expect(await after.releaseAndSend(_userB), isEmpty);

      expect(after.requests, isEmpty);
      expect((await after.rows()).single.idempotencyKey, key);
      expect(await after.repository.pendingCount(), 0);
      expect(await after.repository.pendingActions(), isEmpty);

      // Sa propre action part sous son jeton, sans toucher à celle du premier.
      await after.repository.enqueue(operation: collectPayment, body: <String, Object?>{'n': 'b'});
      expect(after.requests.single.authorization, 'Bearer ${grantFor(_userB).accessToken}');
      expect(after.requests.single.key, isNot(key));
      expect((await after.rows()).single.idempotencyKey, key);
    });

    test('le même chauffeur se reconnecte : il retrouve ses actions, envoyées avec leur clé d’origine', () async {
      final (_Rig after, _, String key) = await restartWithUnreadableTokens();

      await after.session.controller.signIn(grantFor(_userA, marker: 'c'));
      final List<OutboxOutcome> outcomes = await after.releaseAndSend(_userA);

      expect(outcomes.single.result, isA<Sent>());
      expect(after.requests.single.key, key);
      expect(after.requests.single.body, <String, Object?>{'amountXof': 3000});
      expect(after.requests.single.authorization, 'Bearer ${grantFor(_userA, marker: 'c').accessToken}');
      expect(await after.rows(), isEmpty);
    });

    test('à 72 heures : l’action isolée est purgée sans être envoyée, même à la reconnexion de son auteur', () async {
      final (_Rig after, _, _) = await restartWithUnreadableTokens();

      after.session.clock.now = after.session.clock.now.add(const Duration(hours: 72, seconds: 1));
      await after.session.controller.signIn(grantFor(_userA, marker: 'c'));
      expect(await after.releaseAndSend(_userA), isEmpty);

      expect(after.requests, isEmpty);
      expect(await after.rows(), isEmpty);
    });
  });

  group('app arrêtée entre l’effacement des jetons et la mise à l’écart (L1-MOB-00f, R1)', () {
    Future<(_Rig, String)> restartWithoutTokens() async {
      final FakeSecureStore store = storeWithSession(_userA, start: start);
      final _Rig before = _Rig(store: store, start: start)..reply = (SeenRequest _) => throw http.ClientException('coupure');
      await before.session.loaded();
      final EnqueueResult queued = await before.repository.enqueue(
        operation: collectPayment,
        body: <String, Object?>{'amountXof': 4000},
      );
      final String key = (queued as Queued).idempotencyKey!;
      await before.close(closeDatabase: false);

      // Jetons déjà effacés, compte connu gardé, action pas encore isolée.
      store.values.remove(SecureTokenStore.tokensKey);
      expect(store.values[SecureTokenStore.lastUserKey], _userA);
      final _Rig after = rig = _Rig(store: store, start: start, database: before.database);
      expect(await after.session.loaded(), isA<SessionSignedOut>());
      return (after, key);
    }

    test('au redémarrage, l’action est mise à l’écart ; un autre chauffeur ne la purge pas', () async {
      final (_Rig after, String key) = await restartWithoutTokens();
      expect((await after.rows()).single.isolated, isTrue);

      await after.session.controller.signIn(grantFor(_userB));
      expect(await after.releaseAndSend(_userB), isEmpty);

      expect(after.requests, isEmpty);
      expect((await after.rows()).single.idempotencyKey, key);
      expect(await after.repository.pendingCount(), 0);
    });

    test('le même chauffeur retrouve son action, envoyée avec sa clé d’origine', () async {
      final (_Rig after, String key) = await restartWithoutTokens();

      await after.session.controller.signIn(grantFor(_userA, marker: 'c'));
      final List<OutboxOutcome> outcomes = await after.releaseAndSend(_userA);

      expect(outcomes.single.result, isA<Sent>());
      expect(after.requests.single.key, key);
      expect(await after.rows(), isEmpty);
    });
  });

  group('démarrage normal et déconnexion volontaire : comportement inchangé', () {
    test('jetons lisibles au redémarrage : les actions restent ordinaires et partent', () async {
      final FakeSecureStore store = storeWithSession(_userA, start: start);
      final _Rig before = _Rig(store: store, start: start)..reply = (SeenRequest _) => throw http.ClientException('coupure');
      await before.session.loaded();
      await before.repository.enqueue(operation: collectPayment, body: <String, Object?>{});
      await before.close(closeDatabase: false);

      final _Rig after = rig = _Rig(store: store, start: start, database: before.database);
      expect(await after.session.loaded(), isA<SessionSignedIn>());
      expect((await after.rows()).single.isolated, isFalse);
      expect(await after.repository.pendingCount(), 1);
      expect((await after.repository.process(force: true)).single.result, isA<Sent>());
    });

    test('déconnexion volontaire puis connexion d’un autre chauffeur : la file du premier est purgée', () async {
      final _Rig r = await signedInAs(_userA);
      r.reply = (SeenRequest _) => throw http.ClientException('coupure');
      await r.repository.enqueue(operation: collectPayment, body: <String, Object?>{});
      expect((await r.rows()).single.isolated, isFalse);

      await r.session.controller.signOut();
      expect(await r.rows(), isEmpty, reason: 'purge de l’ADR 0014 (point 7)');

      r.reply = (SeenRequest _) => ok();
      await r.session.controller.signIn(grantFor(_userB));
      expect(await r.releaseAndSend(_userB), isEmpty);
      expect(r.requests, hasLength(1), reason: 'seule la tentative de A : rien n’est renvoyé sous le jeton de B');
    });
  });
}
