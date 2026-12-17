import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;

import 'outbox_harness.dart';

/// Opération déclarée indépendante par l'app (l'alerte de sécurité du chauffeur, par exemple) :
/// elle part en premier, sans attendre les actions retenues, et son échec ne retient pas les autres.
const ApiOperation urgent = ApiOperation(
  operationId: 'testUrgent',
  method: 'POST',
  path: '/api/v1/test/urgence',
);

const OutboxConfig independentConfig = OutboxConfig(
  baseBackoff: Duration(seconds: 10),
  maxBackoff: Duration(minutes: 2),
  defaultRetryAfter: Duration(seconds: 30),
  cycleInterval: Duration(seconds: 60),
  independentOperations: <ApiOperation>[urgent],
);

void main() {
  late OutboxHarness h;

  void start({OutboxConfig config = independentConfig}) => h = OutboxHarness(config: config);
  tearDown(() => h.dispose());

  Future<List<OutboxEntry>> rows() => h.store.all();
  List<String> paths() => h.requests.map((SeenRequest r) => r.path).toList();

  // Faux serveur : l'action ordinaire répond [ordinary], l'urgente répond [urgentReply].
  void server({
    required http.Response Function() ordinary,
    required http.Response Function() urgentReply,
  }) {
    h.reply = (SeenRequest r) => r.path == urgent.path ? urgentReply() : ordinary();
  }

  for (final (String label, http.Response Function() held) in <(String, http.Response Function())>[
    ('503', () => problem(503, 'SERVICE_UNAVAILABLE')),
    ('429 avec Retry-After', () => problem(429, 'RATE_LIMITED', headers: <String, String>{'retry-after': '120'})),
  ]) {
    test('action retenue par $label puis opération indépendante : celle-ci part tout de suite, l’autre garde sa place', () async {
      start();
      server(ordinary: held, urgentReply: ok);
      final EnqueueResult first = await h.repository.enqueue(operation: collectPayment, body: <String, Object?>{'n': 1});
      expect(first, isA<Queued>());
      final String heldKey = (first as Queued).idempotencyKey!;

      final EnqueueResult result = await h.repository.enqueue(operation: urgent, body: <String, Object?>{'rideId': 'r'});

      expect(result, isA<Sent>(), reason: 'partie sans attendre la fin de l’attente de l’autre');
      expect(paths(), <String>[collectPayment.path, urgent.path]);
      final List<OutboxEntry> left = await rows();
      expect(left.single.idempotencyKey, heldKey, reason: 'l’action retenue garde sa clé et sa place');
      expect(left.single.attempts, 1, reason: 'l’opération indépendante n’a pas compté comme un essai');
    });
  }

  test('l’opération indépendante part avant les actions en attente, même créée après, et l’ordre des autres est gardé', () async {
    start();
    h.offline();
    final List<String> keys = <String>[];
    for (int n = 1; n <= 3; n++) {
      keys.add(((await h.repository.enqueue(operation: collectPayment, body: <String, Object?>{'n': n})) as Queued).idempotencyKey!);
    }
    final EnqueueResult urgentQueued = await h.repository.enqueue(operation: urgent, body: <String, Object?>{});
    expect(urgentQueued, isA<Queued>());
    final String urgentKey = (urgentQueued as Queued).idempotencyKey!;
    h.requests.clear();

    h.online();
    h.now = h.now.add(const Duration(minutes: 5));
    final List<OutboxOutcome> outcomes = await h.repository.process();

    expect(outcomes.map((OutboxOutcome o) => o.idempotencyKey), <String>[urgentKey, ...keys]);
    expect(h.requests.first.path, urgent.path);
    expect(h.requests.skip(1).map((SeenRequest r) => (r.body! as Map<String, Object?>)['n']), <Object?>[1, 2, 3]);
    expect(await rows(), isEmpty);
  });

  test('opération indépendante en échec (503) : les autres actions partent, elle reste avec sa clé', () async {
    start();
    server(ordinary: ok, urgentReply: () => problem(503, 'SERVICE_UNAVAILABLE'));
    final EnqueueResult u = await h.repository.enqueue(operation: urgent, body: <String, Object?>{});
    expect(u, isA<Queued>());
    final String urgentKey = (u as Queued).idempotencyKey!;

    final EnqueueResult other = await h.repository.enqueue(operation: collectPayment, body: <String, Object?>{});

    expect(other, isA<Sent>(), reason: 'l’alerte en échec ne retient pas les autres');
    final List<OutboxEntry> left = await rows();
    expect(left.single.idempotencyKey, urgentKey);
  });

  test('opération indépendante en coupure réseau : gardée, les suivantes tentent leur envoi', () async {
    start();
    h.offline();
    await h.repository.enqueue(operation: urgent, body: <String, Object?>{});
    await h.repository.enqueue(operation: collectPayment, body: <String, Object?>{});
    expect(await rows(), hasLength(2));
    h.requests.clear();

    h.online();
    h.now = h.now.add(const Duration(minutes: 5));
    await h.repository.process();
    expect(await rows(), isEmpty);
    expect(paths(), <String>[urgent.path, collectPayment.path]);
  });

  test('l’opération indépendante garde son Retry-After : pas de renvoi avant, la clé est la même', () async {
    start();
    server(
      ordinary: ok,
      urgentReply: () => problem(429, 'RATE_LIMITED', headers: <String, String>{'retry-after': '90'}),
    );
    final String key = ((await h.repository.enqueue(operation: urgent, body: <String, Object?>{})) as Queued).idempotencyKey!;

    h.online();
    h.now = h.now.add(const Duration(seconds: 60));
    expect(await h.repository.process(), isEmpty);
    expect(h.requests.where((SeenRequest r) => r.path == urgent.path), hasLength(1));

    h.now = h.now.add(const Duration(seconds: 31));
    final List<OutboxOutcome> outcomes = await h.repository.process();
    expect(outcomes.single.idempotencyKey, key);
    expect(h.requests.last.key, key);
  });

  test('refus définitif de l’opération indépendante : supprimée, les autres partent', () async {
    start();
    server(ordinary: ok, urgentReply: () => problem(409, 'RIDE_NOT_ACTIVE'));
    final EnqueueResult u = await h.repository.enqueue(operation: urgent, body: <String, Object?>{});
    expect(u, isA<Rejected>());
    expect(await h.repository.enqueue(operation: collectPayment, body: <String, Object?>{}), isA<Sent>());
    expect(await rows(), isEmpty);
  });

  test('401 de l’opération indépendante : file en pause, les autres actions ne partent pas', () async {
    start();
    h.offline();
    await h.repository.enqueue(operation: collectPayment, body: <String, Object?>{});
    await h.repository.enqueue(operation: urgent, body: <String, Object?>{});
    h.requests.clear();

    h.reply = (SeenRequest r) => r.path == urgent.path ? problem(401, 'UNAUTHENTICATED') : ok();
    h.now = h.now.add(const Duration(minutes: 5));
    await h.repository.process();

    expect(paths(), <String>[urgent.path], reason: 'pause : rien d’autre n’est tenté');
    expect(await rows(), hasLength(2));
  });

  test('refus d’accès (403 ACCOUNT_DISABLED) de l’opération indépendante : file mise à l’écart, ordre gardé', () async {
    start();
    h.offline();
    final List<String> keys = <String>[
      ((await h.repository.enqueue(operation: collectPayment, body: <String, Object?>{'n': 1})) as Queued).idempotencyKey!,
      ((await h.repository.enqueue(operation: urgent, body: <String, Object?>{})) as Queued).idempotencyKey!,
      ((await h.repository.enqueue(operation: collectPayment, body: <String, Object?>{'n': 2})) as Queued).idempotencyKey!,
    ];
    h.requests.clear();

    h.reply = (SeenRequest _) => problem(403, 'ACCOUNT_DISABLED');
    h.now = h.now.add(const Duration(minutes: 5));
    await h.repository.process();

    expect(h.requests, hasLength(1), reason: 'aucune autre action tentée après le refus');
    final List<OutboxEntry> stored = await rows();
    expect(stored.map((OutboxEntry e) => e.idempotencyKey), keys, reason: 'ordre de création jamais changé');
    expect(stored.every((OutboxEntry e) => e.isolated), isTrue);
  });

  test('changement de compte : l’opération indépendante de l’ancien compte ne part pas sous le nouveau', () async {
    start();
    h.offline();
    await h.repository.enqueue(operation: urgent, body: <String, Object?>{});
    h.requests.clear();

    h.online();
    h.users.userId = 'chauffeur-b';
    h.now = h.now.add(const Duration(minutes: 5));
    expect(await h.repository.process(), isEmpty);
    expect(h.requests, isEmpty);
    expect(await rows(), hasLength(1));
  });

  test('âge maximal : une opération indépendante trop ancienne est purgée sans être envoyée', () async {
    start();
    h.offline();
    await h.repository.enqueue(operation: urgent, body: <String, Object?>{});
    h.requests.clear();

    h.online();
    h.now = h.now.add(const Duration(hours: 73));
    await h.repository.process();
    expect(h.requests, isEmpty);
    expect(await rows(), isEmpty);
  });

  test('sans déclaration : l’ordre strict est inchangé, l’action retenue retient celle qui suit', () async {
    start(config: testConfig);
    server(ordinary: () => problem(503, 'SERVICE_UNAVAILABLE'), urgentReply: ok);
    await h.repository.enqueue(operation: collectPayment, body: <String, Object?>{});
    final EnqueueResult second = await h.repository.enqueue(operation: urgent, body: <String, Object?>{});

    expect(second, isA<Queued>());
    expect(paths(), <String>[collectPayment.path], reason: 'l’opération non déclarée attend son tour');
    expect(await rows(), hasLength(2));
  });
}
