import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_test/flutter_test.dart';

import 'outbox_harness.dart';

/// L1-MOB-00f, premier critère : un refus `403 ACCOUNT_DISABLED` ou
/// `403 TABLET_REVOKED` du cœur ne supprime jamais l'action. Ces refus ne sont pas
/// mémorisés par le cœur (contrat, section « Sécurité et rôles ») : l'ADR 0014
/// (point 7) ne supprime que les refus mémorisés. L'action est gardée à l'écart,
/// avec sa clé d'origine, dans la limite de 72 heures, et repart à la reconnexion
/// de son auteur.
void main() {
  late OutboxHarness h;

  setUp(() => h = OutboxHarness());
  tearDown(() => h.dispose());

  Future<List<OutboxEntry>> rows() => h.store.all();

  const List<String> codes = <String>['ACCOUNT_DISABLED', 'TABLET_REVOKED', 'TABLET_IDENTITY_REQUIRED'];

  for (final String code in codes) {
    group('403 $code', () {
      test('l’action est gardée à l’écart avec sa clé, ni supprimée ni renvoyée en boucle', () async {
        final List<OutboxOutcome> published = <OutboxOutcome>[];
        final sub = h.repository.outcomes.listen(published.add);
        addTearDown(sub.cancel);
        h.reply = (SeenRequest _) => problem(403, code);

        final EnqueueResult result = await h.repository.enqueue(
          operation: collectPayment,
          body: <String, Object?>{'amountXof': 1500},
        );
        await Future<void>.delayed(Duration.zero);

        expect(result, isA<Queued>(), reason: 'ni refus définitif ni succès annoncé');
        final String key = (result as Queued).idempotencyKey!;
        final List<OutboxEntry> stored = await rows();
        expect(stored, hasLength(1));
        expect(stored.single.idempotencyKey, key, reason: 'clé d’origine gardée');
        expect(stored.single.isolated, isTrue);
        expect(stored.single.lastErrorCode, code);
        expect(stored.single.attempts, 1);
        expect(published, isEmpty, reason: 'aucun résultat définitif publié');

        // Pas de boucle : ni au cycle suivant, ni au retour du réseau, ni plus tard.
        h.now = h.now.add(const Duration(hours: 1));
        expect(await h.repository.process(force: true), isEmpty);
        expect(await h.repository.process(), isEmpty);
        expect(h.requests, hasLength(1));
        expect(await rows(), hasLength(1));
        expect(await h.repository.pendingCount(), 0, reason: 'isolée : non affichée');
        expect(await h.repository.pendingActions(), isEmpty);
      });

      test('une action ajoutée après la mise à l’écart, session encore ouverte : jamais supprimée', () async {
        h.reply = (SeenRequest _) => problem(403, code);
        final EnqueueResult first = await h.repository.enqueue(operation: collectPayment, body: <String, Object?>{'n': 1});
        final EnqueueResult later = await h.repository.enqueue(operation: collectPayment, body: <String, Object?>{'n': 2});

        expect(later, isA<Queued>());
        final List<OutboxEntry> stored = await rows();
        expect(stored.map((OutboxEntry e) => e.idempotencyKey), <String>[
          (first as Queued).idempotencyKey!,
          (later as Queued).idempotencyKey!,
        ]);
        expect(stored.every((OutboxEntry e) => e.isolated), isTrue);
        expect(stored.last.lastErrorCode, code);

        // Retour de l'auteur : les deux repartent, dans l'ordre, avec leurs clés.
        h.requests.clear();
        h.online();
        await h.repository.onUserChanged('chauffeur-a');
        final List<OutboxOutcome> outcomes = await h.repository.process(force: true);
        expect(outcomes, hasLength(2));
        expect(h.requests.map((SeenRequest r) => r.key), stored.map((OutboxEntry e) => e.idempotencyKey));
        expect(await rows(), isEmpty);
      });

      test('l’action suivante dans la file n’est ni envoyée ni supprimée', () async {
        final EnqueueResult first = await h.repository.enqueue(
          operation: collectPayment,
          body: <String, Object?>{'n': 1},
        );
        final EnqueueResult second = await h.repository.enqueue(
          operation: closeShift,
          body: <String, Object?>{'n': 2},
        );
        expect(first, isA<Queued>());
        expect(second, isA<Queued>());
        final String firstKey = (first as Queued).idempotencyKey!;
        final String secondKey = (second as Queued).idempotencyKey!;

        h.requests.clear();
        h.reply = (SeenRequest _) => problem(403, code);
        h.now = h.now.add(const Duration(minutes: 5));
        expect(await h.repository.process(), isEmpty);

        expect(h.requests, hasLength(1), reason: 'la suivante ne passe pas devant la première');
        final List<OutboxEntry> stored = await rows();
        expect(stored.map((OutboxEntry e) => e.idempotencyKey), <String>[firstKey, secondKey]);
        expect(stored.every((OutboxEntry e) => e.isolated), isTrue);
        expect(stored.first.lastErrorCode, code);
        expect(stored.last.attempts, 0, reason: 'jamais tentée');

        h.requests.clear();
        h.online();
        expect(await h.repository.process(force: true), isEmpty);
        expect(h.requests, isEmpty);
      });

      test('après un redémarrage de l’app : toujours gardée, pas de boucle', () async {
        h.reply = (SeenRequest _) => problem(403, code);
        final EnqueueResult result = await h.repository.enqueue(operation: collectPayment, body: <String, Object?>{});
        final String key = (result as Queued).idempotencyKey!;

        // Redémarrage : plus rien en mémoire (attentes, comptes expirés), même base.
        final OutboxStore store = OutboxStore(h.database);
        final OutboxProcessor processor = OutboxProcessor(
          store: store,
          client: h.client,
          users: h.users,
          config: testConfig,
          now: () => h.now,
        );
        addTearDown(processor.dispose);
        final OutboxRepository restarted = OutboxRepository(
          store: store,
          processor: processor,
          users: h.users,
          now: () => h.now,
        );
        h.requests.clear();
        h.online();

        expect(await restarted.process(force: true), isEmpty);
        expect(await restarted.process(), isEmpty);
        expect(h.requests, isEmpty, reason: 'jamais renvoyée sans reconnexion de son auteur');
        expect(await rows(), hasLength(1));
        expect(await restarted.pendingCount(), 0);

        // Nouvelle session du même compte : elle repart, avec sa clé d’origine.
        await restarted.onUserChanged('chauffeur-a');
        final List<OutboxOutcome> outcomes = await restarted.process(force: true);
        expect(outcomes.single.idempotencyKey, key);
        expect(outcomes.single.result, isA<Sent>());
        expect(h.requests.single.key, key);
        expect(h.requests.single.authorization, 'Bearer jeton-de-chauffeur-a');
        expect(await rows(), isEmpty);
      });

      test('nouvelle session du même compte : renvoyée avec sa clé d’origine', () async {
        h.reply = (SeenRequest _) => problem(403, code);
        final EnqueueResult result = await h.repository.enqueue(
          operation: collectPayment,
          body: <String, Object?>{'amountXof': 1500},
        );
        final String key = (result as Queued).idempotencyKey!;
        h.users.userId = null;
        h.requests.clear();
        h.online();
        expect(await h.repository.process(force: true), isEmpty);
        expect(h.requests, isEmpty);

        h.users.userId = 'chauffeur-a';
        await h.repository.onUserChanged('chauffeur-a');
        final List<OutboxOutcome> outcomes = await h.repository.process(force: true);

        expect(outcomes.single.result, isA<Sent>());
        expect(h.requests.single.key, key);
        expect(h.requests.single.body, <String, Object?>{'amountXof': 1500});
        expect(await rows(), isEmpty);
      });

      test('refus persistant à la reconnexion : de nouveau gardée, une seule tentative par session', () async {
        h.reply = (SeenRequest _) => problem(403, code);
        await h.repository.enqueue(operation: collectPayment, body: <String, Object?>{});
        h.requests.clear();

        await h.repository.onUserChanged('chauffeur-a');
        await h.repository.process(force: true);
        await h.repository.process(force: true);
        await h.repository.process();

        expect(h.requests, hasLength(1));
        final List<OutboxEntry> stored = await rows();
        expect(stored.single.isolated, isTrue);
        expect(stored.single.attempts, 2);
      });

      test('à 72 heures : purgée sans renvoi, même à la reconnexion de son auteur', () async {
        h.reply = (SeenRequest _) => problem(403, code);
        await h.repository.enqueue(operation: collectPayment, body: <String, Object?>{});
        h.requests.clear();
        h.online();

        h.now = h.now.add(const Duration(hours: 72, seconds: 1));
        await h.repository.onUserChanged('chauffeur-a');
        expect(await h.repository.process(force: true), isEmpty);

        expect(h.requests, isEmpty);
        expect(await rows(), isEmpty);
      });

      test('juste avant 72 heures : encore renvoyée à la reconnexion de son auteur', () async {
        h.reply = (SeenRequest _) => problem(403, code);
        await h.repository.enqueue(operation: collectPayment, body: <String, Object?>{});
        h.requests.clear();
        h.online();

        h.now = h.now.add(const Duration(hours: 71, minutes: 59));
        await h.repository.onUserChanged('chauffeur-a');
        final List<OutboxOutcome> outcomes = await h.repository.process(force: true);

        expect(outcomes.single.result, isA<Sent>());
        expect(await rows(), isEmpty);
      });

      test('un autre chauffeur se connecte : l’action reste isolée, jamais envoyée sous son jeton', () async {
        h.reply = (SeenRequest _) => problem(403, code);
        final EnqueueResult result = await h.repository.enqueue(operation: collectPayment, body: <String, Object?>{});
        final String key = (result as Queued).idempotencyKey!;
        h.requests.clear();
        h.online();

        h.users.userId = 'chauffeur-b';
        await h.repository.onUserChanged('chauffeur-b');
        expect(await h.repository.process(force: true), isEmpty);
        expect(h.requests, isEmpty);
        expect(await rows(), hasLength(1), reason: 'la connexion de B ne purge pas une action isolée');
        expect(await h.repository.pendingCount(), 0);
        expect(await h.repository.pendingActions(), isEmpty);

        // Le travail de B ne touche pas à l’action de A.
        await h.repository.enqueue(operation: collectPayment, body: <String, Object?>{'n': 'b'});
        expect(h.requests.single.authorization, 'Bearer jeton-de-chauffeur-b');
        expect(h.requests.single.key, isNot(key));
        await h.repository.onUserChanged(null);
        expect((await rows()).single.idempotencyKey, key);

        // Retour de son auteur.
        h.requests.clear();
        h.users.userId = 'chauffeur-a';
        await h.repository.onUserChanged('chauffeur-a');
        final List<OutboxOutcome> outcomes = await h.repository.process(force: true);
        expect(outcomes.single.result, isA<Sent>());
        expect(h.requests.single.key, key);
        expect(h.requests.single.authorization, 'Bearer jeton-de-chauffeur-a');
      });
    });
  }

  group('les autres refus gardent leur comportement', () {
    test('403 FORBIDDEN (rôle) : refus définitif, action supprimée, résultat publié', () async {
      final List<OutboxOutcome> published = <OutboxOutcome>[];
      final sub = h.repository.outcomes.listen(published.add);
      addTearDown(sub.cancel);
      h.reply = (SeenRequest _) => problem(403, 'FORBIDDEN');

      final EnqueueResult result = await h.repository.enqueue(operation: collectPayment, body: <String, Object?>{});
      await Future<void>.delayed(Duration.zero);

      expect(result, isA<Rejected>());
      expect((result as Rejected).problem.code, 'FORBIDDEN');
      expect(await rows(), isEmpty);
      expect(published.single.result, isA<Rejected>());
    });

    test('un autre code 403 : refus définitif, action supprimée', () async {
      h.reply = (SeenRequest _) => problem(403, 'AUTRE_REFUS');
      final EnqueueResult result = await h.repository.enqueue(operation: collectPayment, body: <String, Object?>{});
      expect(result, isA<Rejected>());
      expect(await rows(), isEmpty);
    });

    test('un code de compte ou de téléphone sous un autre statut n’isole rien', () async {
      h.reply = (SeenRequest _) => problem(404, 'ACCOUNT_DISABLED');
      final EnqueueResult result = await h.repository.enqueue(operation: collectPayment, body: <String, Object?>{});
      expect(result, isA<Rejected>());
      expect(await rows(), isEmpty);
    });

    test('ApiProblem.isAccessRefusal : seulement 403 ACCOUNT_DISABLED, TABLET_REVOKED et TABLET_IDENTITY_REQUIRED', () {
      expect(const ApiProblem(status: 403, code: 'ACCOUNT_DISABLED').isAccessRefusal, isTrue);
      expect(const ApiProblem(status: 403, code: 'TABLET_REVOKED').isAccessRefusal, isTrue);
      expect(const ApiProblem(status: 403, code: 'FORBIDDEN').isAccessRefusal, isFalse);
      expect(const ApiProblem(status: 403, code: 'TABLET_IDENTITY_REQUIRED').isAccessRefusal, isTrue);
      expect(const ApiProblem(status: 403).isAccessRefusal, isFalse);
      expect(const ApiProblem(status: 409, code: 'ACCOUNT_DISABLED').isAccessRefusal, isFalse);
    });
  });

  group('refus reçu en retard, après une nouvelle session du même compte', () {
    /// Source dont la réponse à `refusalStillApplies` est réglée par le test.
    OutboxRepository withAnswers(List<bool> answers) {
      final _ScriptedUsers users = _ScriptedUsers('chauffeur-a', answers);
      final OutboxProcessor processor = OutboxProcessor(
        store: h.store,
        client: h.client,
        users: users,
        config: testConfig,
        now: () => h.now,
      );
      addTearDown(processor.dispose);
      return OutboxRepository(store: h.store, processor: processor, users: users, now: () => h.now);
    }

    test('déjà remplacée avant l’écriture : rien n’est isolé, l’action reste en file avec sa clé', () async {
      final OutboxRepository repository = withAnswers(<bool>[false]);
      h.reply = (SeenRequest _) => problem(403, 'ACCOUNT_DISABLED');

      final EnqueueResult result = await repository.enqueue(operation: collectPayment, body: <String, Object?>{'n': 1});

      final String key = (result as Queued).idempotencyKey!;
      final List<OutboxEntry> stored = await rows();
      expect(stored.single.idempotencyKey, key);
      expect(stored.single.isolated, isFalse);
      expect(h.requests, hasLength(1), reason: 'pas de boucle dans le cycle');
      expect(await repository.pendingCount(), 1);

      h.online();
      final List<OutboxOutcome> outcomes = await repository.process(force: true);
      expect(outcomes.single.result, isA<Sent>());
      expect(h.requests.last.key, key);
    });

    test('remplacée pendant l’écriture : ce qui vient d’être isolé est aussitôt libéré', () async {
      final OutboxRepository repository = withAnswers(<bool>[true, false]);
      h.reply = (SeenRequest _) => problem(403, 'TABLET_REVOKED');

      final EnqueueResult result = await repository.enqueue(operation: collectPayment, body: <String, Object?>{'n': 1});

      final String key = (result as Queued).idempotencyKey!;
      final List<OutboxEntry> stored = await rows();
      expect(stored.single.idempotencyKey, key);
      expect(stored.single.isolated, isFalse);
      expect(stored.single.lastErrorCode, 'TABLET_REVOKED');

      h.online();
      expect((await repository.process(force: true)).single.result, isA<Sent>());
      expect(h.requests.last.key, key);
    });
  });
}

class _ScriptedUsers extends FakeUsers {
  _ScriptedUsers(super.userId, this._answers);

  final List<bool> _answers;

  @override
  bool refusalStillApplies(String userId, Object? mark) => _answers.isEmpty ? true : _answers.removeAt(0);
}
