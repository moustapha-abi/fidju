import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support.dart';

const String statusTopic = '/topic/rides/0192b6f0-7777-7000-8000-000000000007/status';
const String positionTopic = '/topic/rides/0192b6f0-7777-7000-8000-000000000007/driver-position';

/// Abonnement facultatif (`subscribeOptional`, `docs/api/websocket.md`, sections 3.5 et 5) :
/// il ne part que sur une connexion ouverte, ne survit pas à la connexion et son refus ne
/// coupe jamais durablement les autres abonnements.
void main() {
  /// Laisse échoir exactement le délai de reconnexion, puis répond `CONNECTED`.
  Future<void> reconnect(StompHarness h) async {
    await h.clock.advance(h.clock.pending.single);
    await h.serverSends(const StompFrame('CONNECTED'));
  }

  test('sans connexion ouverte, rien n\'est enregistré ni envoyé', () async {
    final StompHarness h = StompHarness();

    final StompSubscription? idle = h.client.subscribeOptional(
      positionTopic,
      (StompMessage m) {},
      onRefused: () {},
    );
    expect(idle, isNull);

    await h.start();
    final StompSubscription? connecting = h.client.subscribeOptional(
      positionTopic,
      (StompMessage m) {},
      onRefused: () {},
    );
    expect(connecting, isNull);

    await h.serverSends(const StompFrame('CONNECTED'));
    expect(h.last.framesOf('SUBSCRIBE'), isEmpty);
  });

  test('connexion ouverte : SUBSCRIBE tout de suite, messages remis', () async {
    final StompHarness h = StompHarness();
    await h.connect();
    final List<String> received = <String>[];

    final StompSubscription? position = h.client.subscribeOptional(
      positionTopic,
      (StompMessage m) => received.add(m.envelope.type),
      onRefused: () {},
    );

    expect(position, isNotNull);
    expect(position!.isActive, isTrue);
    expect(
      h.last.framesOf('SUBSCRIBE').map((StompFrame f) => f.headers['destination']),
      <String?>[positionTopic],
    );
    await h.serverMessage(position, type: 'DRIVER_POSITION');
    expect(received, <String>['DRIVER_POSITION']);
  });

  test('perte de la connexion : résilié, jamais renvoyé à CONNECTED ; les autres le sont', () async {
    final StompHarness h = StompHarness();
    h.client.subscribe(statusTopic, (StompMessage m) {});
    await h.connect();
    final StompSubscription position = h.client.subscribeOptional(
      positionTopic,
      (StompMessage m) {},
      onRefused: () {},
    )!;

    h.last.serverCloses();
    await pumpEventQueue();
    expect(h.client.status, StompStatus.waiting);
    expect(position.isActive, isFalse);

    await reconnect(h);
    expect(h.client.status, StompStatus.connected);
    expect(
      h.last.framesOf('SUBSCRIBE').map((StompFrame f) => f.headers['destination']),
      <String?>[statusTopic],
      reason: 'la position ne repart qu\'après la resynchronisation, à l\'initiative de l\'appelant',
    );
  });

  test('désabonnement : UNSUBSCRIBE envoyé, abonnement inactif', () async {
    final StompHarness h = StompHarness();
    await h.connect();
    final StompSubscription position = h.client.subscribeOptional(
      positionTopic,
      (StompMessage m) {},
      onRefused: () {},
    )!;

    h.client.unsubscribe(position);

    expect(position.isActive, isFalse);
    expect(h.last.commands, contains('UNSUBSCRIBE'));
  });

  test('FORBIDDEN : le refus est attribué à l\'abonnement facultatif, reconnexion, statut toujours abonné', () async {
    final StompHarness h = StompHarness();
    h.client.subscribe(statusTopic, (StompMessage m) {});
    await h.connect();
    int refused = 0;
    final StompSubscription position = h.client.subscribeOptional(
      positionTopic,
      (StompMessage m) {},
      onRefused: () => refused++,
    )!;

    await h.serverError('FORBIDDEN');

    expect(refused, 1);
    expect(position.isActive, isFalse);
    expect(h.client.status, StompStatus.waiting);
    expect(h.client.stopReason, isNull);
    await reconnect(h);
    expect(h.client.status, StompStatus.connected);
    expect(
      h.last.framesOf('SUBSCRIBE').map((StompFrame f) => f.headers['destination']),
      <String?>[statusTopic],
    );
  });

  test('refus répétés de l\'abonnement facultatif : jamais d\'arrêt de la session', () async {
    final StompHarness h = StompHarness();
    h.client.subscribe(statusTopic, (StompMessage m) {});
    await h.connect();
    int refused = 0;

    for (int i = 0; i < h.client.maxConsecutiveRefusals + 2; i++) {
      h.client.subscribeOptional(
        positionTopic,
        (StompMessage m) {},
        onRefused: () => refused++,
      );
      await h.serverError('FORBIDDEN');
      expect(h.client.status, StompStatus.waiting, reason: 'refus ${i + 1}');
      await reconnect(h);
    }

    expect(refused, h.client.maxConsecutiveRefusals + 2);
    expect(h.client.stopReason, isNull);
    expect(h.client.status, StompStatus.connected);
  });

  test('FORBIDDEN sans abonnement facultatif : traitement ordinaire inchangé', () async {
    final StompHarness h = StompHarness();
    h.client.subscribe(statusTopic, (StompMessage m) {});
    await h.connect();

    for (int i = 0; i < 2; i++) {
      await h.serverError('FORBIDDEN');
      await reconnect(h);
    }
    await h.serverError('FORBIDDEN');

    expect(h.client.status, StompStatus.stopped);
    expect(h.client.stopReason, StompStopReason.refused);
  });

  test('arrêt du client : l\'abonnement facultatif est résilié', () async {
    final StompHarness h = StompHarness();
    await h.connect();
    final StompSubscription position = h.client.subscribeOptional(
      positionTopic,
      (StompMessage m) {},
      onRefused: () {},
    )!;

    await h.client.stop();

    expect(position.isActive, isFalse);
  });
}
