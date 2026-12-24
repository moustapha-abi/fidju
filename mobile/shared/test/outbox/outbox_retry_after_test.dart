import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;

import 'outbox_harness.dart';

/// Relances automatiques (retour du réseau, connexion) : l'attente croissante locale est
/// sautée, jamais le délai demandé par le cœur (L1-MOB-00f).
void main() {
  late OutboxHarness h;

  setUp(() => h = OutboxHarness());
  tearDown(() => h.dispose());

  Future<void> settle() => Future<void>.delayed(const Duration(milliseconds: 20));

  http.Response rateLimited() =>
      problem(429, 'RATE_LIMITED', headers: <String, String>{'retry-after': '120'});

  /// Met un encaissement en file avec la réponse [held] du cœur, puis rend le cœur disponible.
  Future<String> queue(http.Response Function() held) async {
    h.reply = (SeenRequest _) => held();
    final EnqueueResult result = await h.repository.enqueue(operation: collectPayment, body: <String, Object?>{});
    h.online();
    return (result as Queued).idempotencyKey!;
  }

  /// Lanceur démarré sur un faux réseau ; rend le geste « retour du réseau ».
  Future<Future<void> Function()> startRunner() async {
    final FakeNetwork network = FakeNetwork();
    final OutboxRunner runner = OutboxRunner(repository: h.repository, network: network, config: testConfig)..start();
    addTearDown(runner.dispose);
    await settle();
    return () async {
      network.set(true);
      await settle();
    };
  }

  test('retour du réseau : aucune requête avant le Retry-After, puis relance avec la même clé', () async {
    final String key = await queue(rateLimited);
    final Future<void> Function() networkBack = await startRunner();

    h.now = h.now.add(const Duration(seconds: 10));
    await networkBack();
    expect(h.requests, hasLength(1));
    expect(await h.repository.pendingCount(), 1);

    h.now = h.now.add(const Duration(seconds: 111));
    await networkBack();
    expect(h.requests, hasLength(2));
    expect(h.requests.last.key, key);
    expect(await h.repository.pendingCount(), 0);
  });

  test('connexion : aucune requête avant le Retry-After, puis relance avec la même clé', () async {
    final String key = await queue(rateLimited);
    // Fin de session, puis un autre chauffeur passe avant la reconnexion de l'auteur.
    await h.repository.onSessionExpired('chauffeur-a');
    h.users.userId = 'chauffeur-b';
    await h.repository.onUserChanged('chauffeur-b');
    await h.repository.retryBackoffNow();
    h.users.userId = 'chauffeur-a';
    await h.repository.onUserChanged('chauffeur-a');

    h.now = h.now.add(const Duration(seconds: 10));
    expect(await h.repository.retryBackoffNow(), isEmpty);
    expect(h.requests, hasLength(1));

    h.now = h.now.add(const Duration(seconds: 111));
    expect((await h.repository.retryBackoffNow()).single.result, isA<Sent>());
    expect(h.requests.last.key, key);
  });

  for (final (String label, http.Response Function()? held) in <(String, http.Response Function()?)>[
    ('une coupure', null),
    ('un 503', () => problem(503, 'SERVICE_UNAVAILABLE')),
  ]) {
    test('après $label : relancée tout de suite au retour du réseau', () async {
      if (held != null) h.reply = (SeenRequest _) => held();
      final EnqueueResult first = await h.repository.enqueue(operation: collectPayment, body: <String, Object?>{});
      final String key = (first as Queued).idempotencyKey!;
      h.online();
      final Future<void> Function() networkBack = await startRunner();
      expect(h.requests, hasLength(1), reason: 'attente croissante au démarrage');

      await networkBack();

      expect(h.requests, hasLength(2));
      expect(h.requests.last.key, key);
      expect(await h.repository.pendingCount(), 0);
    });
  }

  test('409 clé en cours sans Retry-After : defaultRetryAfter respecté au retour du réseau', () async {
    final String key = await queue(() => problem(409, 'IDEMPOTENCY_REQUEST_IN_PROGRESS'));
    final Future<void> Function() networkBack = await startRunner();

    h.now = h.now.add(testConfig.defaultRetryAfter - const Duration(seconds: 1));
    await networkBack();
    expect(h.requests, hasLength(1));

    h.now = h.now.add(const Duration(seconds: 1));
    await networkBack();
    expect(h.requests, hasLength(2));
    expect(h.requests.last.key, key);
  });

  test('action sortie de la base : son délai est oublié au cycle suivant', () async {
    final String key = await queue(rateLimited);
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

  test('geste explicite (force) : le Retry-After est sauté, même clé', () async {
    final String key = await queue(rateLimited);

    expect((await h.repository.process(force: true)).single.result, isA<Sent>());
    expect(h.requests.last.key, key);
  });
}
