import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';

import 'outbox_harness.dart';

void main() {
  late OutboxHarness h;
  late ProviderContainer container;
  late FakeNetwork network;

  setUp(() {
    h = OutboxHarness();
    network = FakeNetwork();
    container = ProviderContainer(
      overrides: [
        outboxDatabaseProvider.overrideWithValue(h.database),
        outboxApiClientProvider.overrideWithValue(h.client),
        currentUserSourceProvider.overrideWithValue(h.users),
        outboxConfigProvider.overrideWithValue(testConfig),
        networkStatusProvider.overrideWithValue(network),
        outboxClockProvider.overrideWithValue(() => h.now),
      ],
    );
  });

  tearDown(() async {
    container.dispose();
    await h.database.close();
  });

  Future<void> settle() => Future<void>.delayed(const Duration(milliseconds: 20));

  test('l’état expose les actions en attente et les actions refusées', () async {
    // Le fournisseur se libère sans écouteur (comme dans l'interface) : on en garde un.
    container.listen(outboxStateProvider, (_, _) {});
    final OutboxStatus initial = await container.read(outboxStateProvider.future);
    expect(initial.pending, 0);
    expect(initial.refused, 0);

    final OutboxRepository repository = container.read(outboxRepositoryProvider);
    await repository.enqueue(operation: collectPayment, body: <String, Object?>{});
    await settle();
    expect(container.read(outboxStateProvider).requireValue.pending, 1);

    // Le cœur refuse définitivement l'action : elle quitte la file, le refus est compté.
    h.reply = (SeenRequest _) => problem(422, 'VALIDATION_FAILED');
    h.now = h.now.add(const Duration(minutes: 5));
    await repository.process(force: true);
    await settle();
    final OutboxStatus afterRefusal = container.read(outboxStateProvider).requireValue;
    expect(afterRefusal.pending, 0);
    expect(afterRefusal.refused, 1);

    container.read(outboxStateProvider.notifier).acknowledgeRefused();
    expect(container.read(outboxStateProvider).requireValue.refused, 0);
  });

  test('le retour du réseau relance l’envoi sans attendre les attentes croissantes', () async {
    final OutboxRepository repository = container.read(outboxRepositoryProvider);
    await repository.enqueue(operation: collectPayment, body: <String, Object?>{});
    expect(await repository.pendingCount(), 1);

    container.read(outboxRunnerProvider);
    h.online();
    network.set(true);
    await settle();

    expect(await repository.pendingCount(), 0);
    expect(h.requests.last.key, isNotNull);
  });
}
