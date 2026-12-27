import 'package:chauffeur/features/held/held_actions_report_gateway.dart';
import 'package:chauffeur/features/held/held_actions_reporter.dart';
import 'package:drift/drift.dart' show Value;
import 'package:drift/native.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_test/flutter_test.dart';

const String driverA = '11111111-1111-4111-8111-111111111111';
const String rideId = '44444444-4444-4444-8444-444444444444';

class _Gateway implements HeldActionsReportGateway {
  HeldReportResult answer = const HeldReportAccepted();
  final List<Map<String, Object?>> bodies = <Map<String, Object?>>[];
  final List<String> keys = <String>[];

  @override
  Future<HeldReportResult> send(Map<String, Object?> body, {required String idempotencyKey}) async {
    bodies.add(body);
    keys.add(idempotencyKey);
    return answer;
  }

  List<Map<String, Object?>> get drivers => bodies.last['drivers']! as List<Map<String, Object?>>;
}

void main() {
  late OutboxDatabase database;
  late OutboxStore store;
  late _Gateway gateway;
  late HeldActionsReporter reporter;
  late DateTime now;

  Future<void> add(String key, {String path = '/api/v1/payments/cash'}) => store.insert(
    OutboxActionsCompanion.insert(
      idempotencyKey: key,
      userId: driverA,
      method: 'POST',
      path: path,
      body: const Value<String?>('{"rideId":"secret","amountXof":500}'),
      createdAt: now,
    ),
  );

  Future<int> purge() => store.purgeCreatedBefore(now.subtract(const Duration(hours: 72)), countHeldAt: now);

  setUp(() {
    now = DateTime.utc(2026, 12, 27, 8);
    database = OutboxDatabase(NativeDatabase.memory());
    store = OutboxStore(database);
    gateway = _Gateway();
    reporter = HeldActionsReporter(store: store, purgeExpired: purge, gateway: gateway, now: () => now);
  });
  tearDown(() => database.close());

  test('une action en attente du réseau, jamais mise à l\'écart, n\'est pas signalée', () async {
    await add('k1');
    await reporter.send();
    expect(gateway.drivers, isEmpty);
  });

  test('une action gardée reste signalée après la reconnexion, jusqu\'à la réponse du cœur', () async {
    await add('k1');
    await store.isolate(driverA);
    await reporter.send();
    expect(gateway.drivers.single['driverId'], driverA);

    await store.release(driverA);
    await reporter.send();
    expect(gateway.drivers.single['heldActions'], <Map<String, Object?>>[
      <String, Object?>{'type': 'CASH_PAYMENT', 'count': 1},
    ]);

    // Réponse du cœur au renvoi : la file supprime l'action.
    await store.delete('k1');
    await reporter.send();
    expect(gateway.drivers, isEmpty);
  });

  test('suppression à 72 heures : comptée, gardée jusqu\'au 204, puis total conservé', () async {
    await add('k1', path: '/api/v1/rides/$rideId/start');
    await store.isolate(driverA);
    now = now.add(const Duration(hours: 73));
    gateway.answer = const HeldReportRetry();
    await reporter.send();
    const List<Map<String, Object?>> totals = <Map<String, Object?>>[
      <String, Object?>{'type': 'RIDE_STATUS', 'count': 1},
    ];
    expect(gateway.drivers.single['heldActions'], isEmpty);
    expect(gateway.drivers.single['expiredActionTotals'], totals);

    gateway.answer = const HeldReportAccepted();
    await reporter.send();
    expect(gateway.drivers.single['expiredActionTotals'], totals);
    await reporter.send();
    expect(gateway.drivers, isEmpty);

    // Nouvelle suppression : le total est cumulé depuis le même départ.
    await add('k2', path: '/api/v1/rides/$rideId/complete');
    await store.isolate(driverA);
    now = now.add(const Duration(hours: 73));
    await reporter.send();
    expect(gateway.drivers.single['expiredActionTotals'], <Map<String, Object?>>[
      <String, Object?>{'type': 'RIDE_STATUS', 'count': 2},
    ]);
    expect(gateway.bodies.last['countersStartedAt'], gateway.bodies.first['countersStartedAt']);
  });

  test('une action libérée puis supprimée pour son âge par la file est comptée une fois', () async {
    await add('k1');
    await store.isolate(driverA);
    await store.release(driverA);
    final OutboxEntry entry = (await store.all()).single;
    await store.expire(entry, countHeldAt: now);
    await store.expire(entry, countHeldAt: now);
    expect((await store.heldSnapshot(now: now)).expired.single.total, 1);
  });

  test('une action jamais gardée supprimée pour son âge n\'est pas comptée', () async {
    await add('k1');
    now = now.add(const Duration(hours: 73));
    await reporter.send();
    expect(gateway.drivers, isEmpty);
    expect((await store.heldSnapshot(now: now)).expired, isEmpty);
  });

  test('même contenu sans réponse : même clé et même corps ; contenu changé : nouvelle clé', () async {
    await add('k1');
    await store.isolate(driverA);
    gateway.answer = const HeldReportRetry();
    await reporter.send();
    now = now.add(const Duration(minutes: 5));
    await reporter.send();
    expect(gateway.keys[1], gateway.keys[0]);
    expect(gateway.bodies[1], gateway.bodies[0]);

    await add('k2');
    await store.isolate(driverA);
    await reporter.send();
    expect(gateway.keys[2], isNot(gateway.keys[0]));
  });

  test('sans réponse depuis 72 heures : un signalement à jour sous une nouvelle clé', () async {
    gateway.answer = const HeldReportRetry();
    await reporter.send();
    now = now.add(const Duration(hours: 72));
    await reporter.send();
    expect(gateway.keys[1], isNot(gateway.keys[0]));
  });

  test('le corps des actions gardées n\'apparaît jamais dans le signalement', () async {
    await add('k1');
    await store.isolate(driverA);
    await reporter.send();
    expect(gateway.bodies.single.toString(), isNot(contains('secret')));
    expect(gateway.bodies.single.toString(), isNot(contains('500')));
  });
}
