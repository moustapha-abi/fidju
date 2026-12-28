import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support.dart';

const String statusTopic = '/topic/rides/0192b6f0-7777-7000-8000-000000000007/status';
const String offersQueue = '/user/queue/dispatch/offers';

/// Abonnement « à l'essai » (`subscribe(onRefused:)`, section 5, étape 8) : son refus ne coupe
/// jamais les autres abonnements du client.
void main() {
  /// Laisse échoir exactement le délai de reconnexion, puis répond `CONNECTED`. Avancer plus
  /// loin ferait aussi échoir le délai d'attente du `CONNECTED` (10 s) et relancerait l'attente.
  Future<void> reconnect(StompHarness h) async {
    await h.clock.advance(h.clock.pending.single);
    await h.serverSends(const StompFrame('CONNECTED'));
  }

  test('refus de l\'abonnement à l\'essai : reconnexion, la file des propositions reste abonnée', () async {
    final StompHarness h = StompHarness();
    h.client.subscribe(offersQueue, (StompMessage m) {});
    int refused = 0;
    h.client.subscribe(statusTopic, (StompMessage m) {}, onRefused: () => refused++);
    await h.connect();

    await h.serverError('FORBIDDEN');

    expect(h.client.status, StompStatus.waiting);
    expect(h.client.stopReason, isNull);
    expect(refused, 0);
    await reconnect(h);
    expect(h.client.status, StompStatus.connected);
    expect(
      h.last.framesOf('SUBSCRIBE').map((StompFrame f) => f.headers['destination']),
      <String?>[offersQueue, statusTopic],
    );
  });

  test('plafond atteint : l\'abonnement à l\'essai est abandonné, reconnexion sans lui, propositions en direct', () async {
    final StompHarness h = StompHarness();
    h.client.subscribe(offersQueue, (StompMessage m) {});
    int refused = 0;
    final StompSubscription trial = h.client.subscribe(
      statusTopic,
      (StompMessage m) {},
      onRefused: () => refused++,
    );
    await h.connect();

    for (int i = 0; i < 3; i++) {
      await h.serverError('FORBIDDEN');
      expect(h.client.status, StompStatus.waiting, reason: 'refus ${i + 1}');
      await reconnect(h);
    }

    expect(refused, 1);
    expect(trial.isActive, isFalse);
    expect(h.client.stopReason, isNull);
    expect(h.client.status, StompStatus.connected);
    expect(
      h.last.framesOf('SUBSCRIBE').map((StompFrame f) => f.headers['destination']),
      <String?>[offersQueue],
    );
  });

  test('après l\'abandon de l\'abonnement à l\'essai, les FORBIDDEN suivants suivent le traitement ordinaire : arrêt au plafond', () async {
    final StompHarness h = StompHarness();
    h.client.subscribe(offersQueue, (StompMessage m) {});
    h.client.subscribe(statusTopic, (StompMessage m) {}, onRefused: () {});
    await h.connect();
    for (int i = 0; i < 3; i++) {
      await h.serverError('FORBIDDEN');
      await reconnect(h);
    }
    expect(h.client.status, StompStatus.connected);

    // Plus d'abonnement à l'essai : trois refus consécutifs arrêtent la session.
    await h.serverError('FORBIDDEN');
    expect(h.client.status, StompStatus.waiting);
    await reconnect(h);
    await h.serverError('FORBIDDEN');
    expect(h.client.status, StompStatus.waiting);
    await reconnect(h);
    await h.serverError('FORBIDDEN');

    expect(h.client.status, StompStatus.stopped);
    expect(h.client.stopReason, StompStopReason.refused);
  });

  test('un message reçu sur l\'abonnement remet son compte de refus à zéro', () async {
    final StompHarness h = StompHarness();
    int refused = 0;
    final StompSubscription trial = h.client.subscribe(
      statusTopic,
      (StompMessage m) {},
      onRefused: () => refused++,
    );
    await h.connect();

    for (int i = 0; i < 2; i++) {
      await h.serverError('FORBIDDEN');
      await reconnect(h);
    }
    await h.serverMessage(trial);
    await h.serverError('FORBIDDEN');

    expect(refused, 0);
    expect(trial.isActive, isTrue);
    expect(h.client.status, StompStatus.waiting);
  });

  test('refus du CONNECT (avant CONNECTED) : traitement ordinaire, arrêt au plafond, abonnement non en cause', () async {
    final StompHarness h = StompHarness();
    int refused = 0;
    h.client.subscribe(statusTopic, (StompMessage m) {}, onRefused: () => refused++);
    await h.start();

    for (int i = 0; i < 2; i++) {
      await h.serverError('FORBIDDEN');
      expect(h.client.status, StompStatus.waiting);
      await h.clock.advance(h.clock.pending.single);
    }
    await h.serverError('FORBIDDEN');

    expect(h.client.status, StompStatus.stopped);
    expect(h.client.stopReason, StompStopReason.refused);
    expect(refused, 0);
  });

  test('TABLET_REVOKED reste un arrêt de session, même avec un abonnement à l\'essai', () async {
    final StompHarness h = StompHarness();
    h.client.subscribe(statusTopic, (StompMessage m) {}, onRefused: () {});
    await h.connect();

    await h.serverError('TABLET_REVOKED');

    expect(h.client.status, StompStatus.stopped);
    expect(h.client.stopReason, StompStopReason.refused);
  });
}
