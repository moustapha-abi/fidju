import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_test/flutter_test.dart';

import 'outbox_harness.dart';

const ApiOperation _sendSms = ApiOperation(
  operationId: 'testSendSms',
  method: 'POST',
  path: '/api/v1/test/courses/{rideId}/sms',
);

const OutboxConfig _config = OutboxConfig(
  baseBackoff: Duration(seconds: 10),
  maxBackoff: Duration(minutes: 2),
  defaultRetryAfter: Duration(seconds: 30),
  cycleInterval: Duration(seconds: 60),
  finalOnRateLimit: <ApiOperation>[_sendSms],
);

/// `OutboxConfig.finalOnRateLimit` : un `429` définitif pour les opérations déclarées seulement.
void main() {
  late OutboxHarness h;

  setUp(() => h = OutboxHarness(config: _config));
  tearDown(() => h.dispose());

  test('opération déclarée : Rejected, action supprimée, aucun renvoi', () async {
    h.online(() => problem(429, 'RATE_LIMITED'));

    final EnqueueResult result = await h.repository.enqueue(
      operation: _sendSms,
      path: '/api/v1/test/courses/abc/sms',
    );

    expect((result as Rejected).problem.status, 429);
    expect(await h.repository.pendingCount(), 0);
    h.now = h.now.add(const Duration(minutes: 5));
    await h.repository.process(force: true);
    expect(h.requests, hasLength(1));
  });

  test('autre opération : le 429 garde l\'action, renvoyée avec la même clé', () async {
    h.online(() => problem(429, 'RATE_LIMITED'));

    final EnqueueResult result = await h.repository.enqueue(
      operation: collectPayment,
      body: <String, Object?>{},
    );

    expect(result, isA<Queued>());
    h.online();
    h.now = h.now.add(const Duration(seconds: 31));
    await h.repository.process();
    expect(h.requests, hasLength(2));
    expect(h.requests.last.key, h.requests.first.key);
  });
}
