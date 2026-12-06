import 'package:drift/drift.dart' show Value;
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_test/flutter_test.dart';

import 'outbox_harness.dart';

/// Lecture des actions gardées (écran « En attente d'envoi ») : lecture seule,
/// limitée au compte courant, sans action isolée.
void main() {
  late OutboxHarness h;

  setUp(() => h = OutboxHarness());
  tearDown(() => h.dispose());

  Future<void> settle() => Future<void>.delayed(const Duration(milliseconds: 20));

  test('rend les actions gardées dans l’ordre, avec clé, chemin, heure et corps', () async {
    await h.repository.enqueue(operation: collectPayment, body: <String, Object?>{'amountXof': 500});
    h.now = h.now.add(const Duration(minutes: 3));
    await h.repository.enqueue(
      operation: closeShift,
      path: '/api/v1/driver/shifts/s-1/close',
      body: <String, Object?>{'odometerKm': 120},
    );

    final List<OutboxPendingAction> actions = await h.repository.pendingActions();

    expect(actions, hasLength(2));
    expect(actions[0].path, collectPayment.path);
    expect(actions[0].method, 'POST');
    expect(actions[0].body, <String, Object?>{'amountXof': 500});
    expect(actions[0].createdAt, DateTime.utc(2026, 11, 22, 10));
    expect(actions[0].createdAt.isUtc, isTrue);
    expect(IdempotencyKey.isValid(actions[0].idempotencyKey), isTrue);
    expect(actions[1].path, '/api/v1/driver/shifts/s-1/close');
    expect(actions[1].createdAt, DateTime.utc(2026, 11, 22, 10, 3));
    expect(actions[0].attempts, greaterThanOrEqualTo(1));
    expect(actions[0].lastErrorCode, 'NETWORK');
  });

  test('ne rend ni les actions d’un autre compte ni les actions isolées', () async {
    await h.repository.enqueue(operation: collectPayment, body: <String, Object?>{'amountXof': 500});
    await h.store.insert(
      OutboxActionsCompanion.insert(
        idempotencyKey: IdempotencyKey.generate(),
        userId: 'chauffeur-b',
        method: 'POST',
        path: '/api/v1/test/autre',
        createdAt: h.now,
      ),
    );
    expect(await h.repository.pendingActions(), hasLength(1));

    await h.repository.onSessionExpired('chauffeur-a');
    expect(await h.repository.pendingActions(), isEmpty);
  });

  test('sans session : liste vide', () async {
    await h.repository.enqueue(operation: collectPayment, body: <String, Object?>{'amountXof': 500});
    h.users.userId = null;
    expect(await h.repository.pendingActions(), isEmpty);
  });

  test('un corps illisible donne un corps nul, sans lever', () async {
    await h.store.insert(
      OutboxActionsCompanion.insert(
        idempotencyKey: IdempotencyKey.generate(),
        userId: 'chauffeur-a',
        method: 'POST',
        path: '/api/v1/test/encaissements',
        body: const Value<String?>('{pas du json'),
        createdAt: h.now,
      ),
    );
    final List<OutboxPendingAction> actions = await h.repository.pendingActions();
    expect(actions.single.body, isNull);
  });

  test('lire la liste ne supprime rien', () async {
    await h.repository.enqueue(operation: collectPayment, body: <String, Object?>{'amountXof': 500});
    await h.repository.pendingActions();
    await h.repository.pendingActions();
    expect(await h.store.all(), hasLength(1));
  });

  test('le flux envoie la liste aussitôt, puis à chaque changement de la file', () async {
    final List<List<String>> seen = <List<String>>[];
    final sub = h.repository.watchPendingActions().listen(
      (List<OutboxPendingAction> list) => seen.add(list.map((OutboxPendingAction a) => a.path).toList()),
    );

    // Chaque étape est bornée : une attente qui ne se termine pas échoue en
    // nommant l'étape, au lieu d'atteindre le délai global du test.
    Future<T> step<T>(String name, Future<T> future) =>
        future.timeout(const Duration(seconds: 5), onTimeout: () => fail('étape bloquée : $name'));
    Future<void> until(String name, bool Function() done) async {
      final DateTime limit = DateTime.now().add(const Duration(seconds: 5));
      while (!done()) {
        if (DateTime.now().isAfter(limit)) fail('liste attendue jamais reçue : $name (reçu : $seen)');
        await settle();
      }
    }

    await until('liste vide à l’abonnement', () => seen.isNotEmpty);
    expect(seen.last, isEmpty);

    await step(
      'enqueue',
      h.repository.enqueue(operation: collectPayment, body: <String, Object?>{'amountXof': 500}),
    );
    await until('action gardée', () => seen.isNotEmpty && seen.last.length == 1);
    expect(seen.last, <String>[collectPayment.path]);

    // Retour du réseau : l'action part, la liste se vide.
    h.online();
    await step('process', h.repository.process(force: true));
    await until('liste vidée après l’envoi', () => seen.last.isEmpty);
    expect(seen.last, isEmpty);
    await step('cancel', sub.cancel());
  });
}
