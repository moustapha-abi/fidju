import 'package:drift/drift.dart' show QueryExecutor, QueryInterceptor;
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;

import 'outbox_harness.dart';

/// Note les lectures faites dans la base.
class _Selects extends QueryInterceptor {
  final List<String> statements = <String>[];

  @override
  Future<List<Map<String, Object?>>> runSelect(QueryExecutor executor, String statement, List<Object?> args) {
    statements.add(statement);
    return executor.runSelect(statement, args);
  }
}

/// Délai demandé par le cœur (`Retry-After`) : sauté par la relance au retour du réseau, gardé
/// d'un compte à l'autre tant que l'action est dans la base (L1-MOB-00f).
void main() {
  late OutboxHarness h;

  setUp(() => h = OutboxHarness());
  tearDown(() => h.dispose());

  Future<void> settle() => Future<void>.delayed(const Duration(milliseconds: 20));

  http.Response rateLimited() =>
      problem(429, 'RATE_LIMITED', headers: <String, String>{'retry-after': '120'});

  /// Met un encaissement en file sur un 429 `Retry-After: 120`, puis rend le cœur disponible.
  Future<String> queue() async {
    h.reply = (SeenRequest _) => rateLimited();
    final EnqueueResult result = await h.repository.enqueue(operation: collectPayment, body: <String, Object?>{});
    h.online();
    return (result as Queued).idempotencyKey!;
  }

  /// Le délai de l'action [key] tient encore à 10 s, puis elle part avec sa clé à son terme.
  Future<void> expectDelayKept(String key) async {
    h.now = h.now.add(const Duration(seconds: 10));
    expect(await h.repository.process(), isEmpty);
    expect(h.requests, hasLength(1));

    h.now = h.now.add(const Duration(seconds: 111));
    expect((await h.repository.process()).single.result, isA<Sent>());
    expect(h.requests, hasLength(2));
    expect(h.requests.last.key, key);
  }

  test('retour du réseau : relance immédiate malgré le Retry-After, avec la même clé', () async {
    final String key = await queue();
    final FakeNetwork network = FakeNetwork();
    final OutboxRunner runner = OutboxRunner(repository: h.repository, network: network, config: testConfig)..start();
    addTearDown(runner.dispose);
    await settle();
    expect(h.requests, hasLength(1), reason: 'le cycle du démarrage attend le Retry-After');

    h.now = h.now.add(const Duration(seconds: 10));
    network.set(true);
    await settle();

    expect(h.requests, hasLength(2));
    expect(h.requests.last.key, key);
    expect(await h.repository.pendingCount(), 0);
  });

  test('cycle d\'un autre compte : le délai de l\'action mise à l\'écart n\'est pas effacé', () async {
    final String key = await queue();
    await h.repository.onSessionExpired('chauffeur-a');
    h.users.userId = 'chauffeur-b';
    await h.repository.onUserChanged('chauffeur-b');
    await h.repository.process();
    h.users.userId = 'chauffeur-a';
    await h.repository.onUserChanged('chauffeur-a');

    await expectDelayKept(key);
  });

  test('cycle pendant la mise à l\'écart, même compte : le délai n\'est pas effacé', () async {
    final String key = await queue();
    await h.repository.onSessionExpired('chauffeur-a');
    await h.repository.process();
    await h.repository.onUserChanged('chauffeur-a');

    await expectDelayKept(key);
  });

  test('action sortie de la base : son délai est oublié au cycle suivant', () async {
    final String key = await queue();
    final OutboxEntry row = (await h.store.all()).single;
    await h.store.delete(key);
    await h.repository.process();

    // La même clé remise en base ne traîne plus l'ancienne attente.
    await h.store.insert(
      OutboxActionsCompanion.insert(
        idempotencyKey: key,
        userId: row.userId,
        method: row.method,
        path: row.path,
        createdAt: row.createdAt,
      ),
    );
    expect((await h.repository.process()).single.result, isA<Sent>());
    expect(h.requests.last.key, key);
  });

  test('cycle : des actions d\'un autre compte, seule la clé est lue', () async {
    final _Selects selects = _Selects();
    final OutboxHarness spied = OutboxHarness(interceptor: selects);
    addTearDown(spied.dispose);
    await spied.repository.enqueue(operation: collectPayment, body: <String, Object?>{});
    await spied.repository.onSessionExpired('chauffeur-a');
    spied.users.userId = 'chauffeur-b';
    selects.statements.clear();

    await spied.repository.process();

    // Les lectures sans filtre portent sur toute la base, tous comptes compris.
    final List<String> unfiltered = selects.statements.where((String s) => !s.contains('WHERE')).toList();
    expect(unfiltered, isNotEmpty);
    for (final String statement in unfiltered) {
      expect(statement, contains('idempotency_key'));
      expect(statement, isNot(contains('*')));
      expect(statement, isNot(contains('body')));
      expect(statement, isNot(contains('user_id')));
    }
  });
}
