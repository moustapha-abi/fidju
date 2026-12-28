import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:passager/features/alert/alert_controller.dart';
import 'package:passager/features/alert/alert_gateway.dart';
import 'package:passager/features/alert/alert_models.dart';
import 'package:passager/features/alert/alert_queue.dart';
import 'package:passager/features/alert/alert_state.dart';

import '../ride/order/support.dart' show FakeSession, signedInSession;
import 'alert_fakes.dart';

/// Alerte de sécurité du passager avec la file locale ouverte (L1-SAF-01, partie passager 2),
/// contrôleur seul, sur une fausse file.
void main() {
  late FakeAlertGateway gateway;
  late FakeAlertQueue queue;
  late FakeNetworkStatus network;
  late FakeSession session;
  late ProviderContainer container;

  AlertController controller() => container.read(alertControllerProvider.notifier);
  AlertState state() => container.read(alertControllerProvider);
  /// Laisse passer les événements des flux et le tour de boucle qu'attend la sortie de la file.
  Future<void> settle() async {
    for (int i = 0; i < 3; i++) {
      await Future<void>.delayed(Duration.zero);
    }
  }

  /// Le suivi est vivant (comme `AlertHost`) : la file est suivie dès le démarrage.
  Future<void> start() async {
    container = alertContainer(gateway, network: network, session: session, queue: queue);
    container.listen(alertControllerProvider, (AlertState? _, AlertState _) {});
    await container.read(sessionControllerProvider.future);
    await settle();
  }

  setUp(() {
    gateway = FakeAlertGateway();
    queue = FakeAlertQueue();
    network = FakeNetworkStatus();
    session = FakeSession(signedInSession());
  });

  group('geste du passager', () {
    setUp(start);

    test('sans réseau : le bouton reste actif, l\'alerte est gardée, jamais « envoyée »', () async {
      network.online = false;
      controller().open(rideId);
      await settle();

      expect(state().keepsOffline, isTrue);
      expect(state().offline, isTrue);
      expect(state().canSend, isTrue);

      await controller().send();

      expect(queue.sent, <String>[rideId]);
      expect(state().phase, AlertPhase.queued);
      expect(state().phase, isNot(AlertPhase.sent));
      expect(gateway.sent, isEmpty, reason: 'aucun envoi direct à côté de la file');
    });

    test('réponse 201 au premier essai : « envoyée »', () async {
      queue.answer = () => const AlertSent();
      controller().open(rideId);
      await settle();

      await controller().send();

      expect(state().phase, AlertPhase.sent);
    });

    test('un double toucher n\'enregistre qu\'une alerte', () async {
      queue.gate = Completer<void>();
      controller().open(rideId);
      await settle();

      final Future<void> first = controller().send();
      expect(state().phase, AlertPhase.sending);
      await controller().send();
      queue.gate!.complete();
      await first;

      expect(queue.sent, hasLength(1));
      expect(state().phase, AlertPhase.queued);
    });

    test('refaire le geste retrouve l\'alerte gardée au lieu d\'en créer une autre', () async {
      controller().open(rideId);
      await settle();
      await controller().send();
      controller().close();
      expect(state().phase, AlertPhase.queued);
      queue.setPending(<PendingAlert>[pendingAlert(rideId)]);
      await settle();

      controller().open(rideId);
      await settle();

      expect(state().phase, AlertPhase.queued);
      expect(state().canSend, isFalse);
      expect(queue.sent, hasLength(1));
      expect(queue.retries, greaterThan(0), reason: 'relancée tout de suite, avec sa clé');
      await controller().send();
      expect(queue.sent, hasLength(1));
    });

    test('une alerte gardée pour la course est retrouvée à l\'ouverture de la confirmation', () async {
      queue.setPending(<PendingAlert>[pendingAlert('autre-course')]);
      await settle();
      controller().open(rideId);
      await settle();
      expect(state().phase, AlertPhase.confirm);

      queue.setPending(<PendingAlert>[pendingAlert(rideId)]);
      await settle();

      expect(state().phase, AlertPhase.queued);
      expect(state().rideId, rideId);
    });

    test('la file publie le 201 : l\'alerte gardée devient « envoyée » (écran fermé)', () async {
      controller().open(rideId);
      await settle();
      await controller().send();
      queue.setPending(<PendingAlert>[pendingAlert(rideId)]);
      controller().close();
      await settle();
      expect(state().showsNotice, isTrue);
      expect(state().phase, AlertPhase.queued);

      queue.emit(FakeAlertQueue.keyOf(rideId), const AlertSent());
      queue.setPending(<PendingAlert>[]);
      await settle();

      expect(state().phase, AlertPhase.sent);
      expect(state().showsNotice, isTrue);
      controller().acknowledge();
      expect(state().showsNotice, isFalse);
      expect(state().rideId, isNull);
    });

    test('le résultat d\'une autre alerte ne change rien', () async {
      controller().open(rideId);
      await settle();
      await controller().send();

      queue.emit('une-autre-cle', const AlertSent());
      await settle();

      expect(state().phase, AlertPhase.queued);
    });

    for (final AlertFailure refusal in <AlertFailure>[
      AlertFailure.notActive,
      AlertFailure.forbidden,
      AlertFailure.notFound,
      AlertFailure.refused,
    ]) {
      test('refus définitif ($refusal) : « non envoyée », lisible sur le suivi, sans renvoi', () async {
        controller().open(rideId);
        await settle();
        await controller().send();
        queue.setPending(<PendingAlert>[pendingAlert(rideId)]);
        controller().close();
        await settle();

        queue.emit(FakeAlertQueue.keyOf(rideId), AlertRefused(refusal));
        queue.setPending(<PendingAlert>[]);
        await settle();

        expect(state().phase, AlertPhase.failed);
        expect(state().failure, refusal);
        expect(state().showsNotice, isTrue);
        expect(state().canSend, isFalse);
      });
    }

    test('refus lu dans la fenêtre : il reste lisible sur le suivi jusqu\'à « Compris »', () async {
      queue.answer = () => const AlertRefused(AlertFailure.notActive);
      controller().open(rideId);
      await settle();
      await controller().send();
      expect(state().phase, AlertPhase.failed);

      controller().close();

      expect(state().showsNotice, isTrue);
      expect(state().failure, AlertFailure.notActive);
      controller().acknowledge();
      expect(state().showsNotice, isFalse);
    });

    test('« envoyée » lue dans la fenêtre : rien à relire sur le suivi', () async {
      queue.answer = () => const AlertSent();
      controller().open(rideId);
      await settle();
      await controller().send();

      controller().close();

      expect(state().showsNotice, isFalse);
      expect(state().rideId, isNull);
    });

    test('la confirmation fermée sans rien envoyer revient au repos', () async {
      controller().open(rideId);
      await settle();

      controller().close();

      expect(state().rideId, isNull);
      expect(state().keepsOffline, isTrue);
      expect(queue.sent, isEmpty);
    });

    test('erreur de la file : « non confirmé », renvoi possible', () async {
      queue.error = StateError('base illisible');
      controller().open(rideId);
      await settle();

      await controller().send();

      expect(state().phase, AlertPhase.failed);
      expect(state().failure, AlertFailure.unexpected);
      expect(state().canSend, isTrue);
      queue.error = null;
      await controller().send();
      expect(state().phase, AlertPhase.queued);
      expect(queue.sent, hasLength(2));
    });

    test('succès hors 201 : « non confirmé », jamais « envoyée »', () async {
      queue.answer = () => const AlertUnconfirmed();
      controller().open(rideId);
      await settle();

      await controller().send();

      expect(state().phase, AlertPhase.failed);
      expect(state().failure, AlertFailure.unexpected);
    });

    test('sans session ouverte à l\'enregistrement : « non envoyée », rien n\'est promis', () async {
      queue.answer = () => const AlertRefused(AlertFailure.sessionRequired);
      controller().open(rideId);
      await settle();

      await controller().send();

      expect(state().failure, AlertFailure.sessionRequired);
      expect(state().canSend, isFalse);
    });

    test('l\'alerte gardée quitte la file sans résultat : « non confirmé », pas « envoyée »', () async {
      controller().open(rideId);
      await settle();
      await controller().send();
      queue.setPending(<PendingAlert>[pendingAlert(rideId)]);
      await settle();

      queue.setPending(<PendingAlert>[]);
      await settle();

      expect(state().phase, AlertPhase.failed);
      expect(state().failure, AlertFailure.unexpected);
    });

    test('un résultat tardif après la sortie de la file corrige l\'état', () async {
      controller().open(rideId);
      await settle();
      await controller().send();
      queue.setPending(<PendingAlert>[pendingAlert(rideId)]);
      await settle();
      queue.setPending(<PendingAlert>[]);
      await settle();
      expect(state().failure, AlertFailure.unexpected);

      queue.emit(FakeAlertQueue.keyOf(rideId), const AlertSent());
      await settle();

      expect(state().phase, AlertPhase.sent);
    });

    test('le texte « en attente » suit le réseau tant que la fenêtre est ouverte', () async {
      network.online = false;
      controller().open(rideId);
      await settle();
      await controller().send();
      expect(state().offline, isTrue);

      network.changes.add(true);
      await settle();

      expect(state().phase, AlertPhase.queued);
      expect(state().offline, isFalse);
    });
  });

  group('redémarrage', () {
    test('une alerte restée dans la file est retrouvée au démarrage, avant tout geste', () async {
      queue.setPending(<PendingAlert>[pendingAlert(rideId)]);
      await start();

      expect(state().phase, AlertPhase.queued);
      expect(state().rideId, rideId);
      expect(state().showsNotice, isTrue);
    });

    test('la plus récente est reprise quand plusieurs sont gardées', () async {
      queue.setPending(<PendingAlert>[
        pendingAlert('ancienne', createdAt: DateTime.utc(2026, 12, 18, 8)),
        pendingAlert(rideId, createdAt: DateTime.utc(2026, 12, 18, 10)),
      ]);
      await start();

      expect(state().rideId, rideId);
    });

    test('au-delà de l\'âge maximal : « non envoyée », jamais « en attente »', () async {
      queue.expiredBefore = DateTime.utc(2026, 12, 19);
      queue.setPending(<PendingAlert>[pendingAlert(rideId)]);
      await start();

      expect(state().phase, AlertPhase.failed);
      expect(state().failure, AlertFailure.expired);
      expect(state().failure!.canRetry, isFalse);
      expect(state().showsNotice, isTrue);
    });

    test('purgée à l\'âge maximal pendant l\'attente : « non envoyée »', () async {
      queue.setPending(<PendingAlert>[pendingAlert(rideId)]);
      await start();
      expect(state().phase, AlertPhase.queued);

      queue.expiredBefore = DateTime.utc(2026, 12, 19);
      queue.setPending(<PendingAlert>[]);
      await settle();

      expect(state().phase, AlertPhase.failed);
      expect(state().failure, AlertFailure.expired);
    });
  });

  group('session perdue avec une alerte en attente', () {
    setUp(() async {
      queue.setPending(<PendingAlert>[pendingAlert(rideId)]);
      await start();
      expect(state().phase, AlertPhase.queued);
      session.endsSession = true;
    });

    test('compte désactivé, fenêtre fermée : « non envoyée », lisible jusqu\'à la connexion suivante', () async {
      await session.endBecause(SessionEndReason.accountDisabled);
      await settle();

      expect(state().phase, AlertPhase.failed);
      expect(state().failure, AlertFailure.accountDisabled);
      expect(state().showsNotice, isTrue);
      expect(state().canSend, isFalse);

      queue.setPending(<PendingAlert>[]);
      session.openSession(userId: 'u-2');
      await settle();

      expect(state().rideId, isNull);
      expect(state().showsNotice, isFalse);
    });

    test('compte désactivé, fenêtre ouverte : la fenêtre garde la course et dit « non envoyée »', () async {
      controller().open(rideId);
      await settle();

      await session.endBecause(SessionEndReason.accountDisabled);
      await settle();

      expect(state().rideId, rideId);
      expect(state().screenOpen, isTrue);
      expect(state().failure, AlertFailure.accountDisabled);
    });

    test('session expirée : « en attente de reconnexion », et l\'alerte revient au même compte', () async {
      await session.endBecause(SessionEndReason.refreshRejected);
      await settle();

      expect(state().phase, AlertPhase.queued);
      expect(state().session, AlertSessionStatus.awaitingLogin);
      expect(state().showsNotice, isTrue);
      expect(state().canSend, isFalse);

      session.openSession();
      await settle();

      expect(state().phase, AlertPhase.queued);
      expect(state().session, AlertSessionStatus.open);
    });

    test('session expirée puis autre compte : rien n\'est montré', () async {
      await session.endBecause(SessionEndReason.refreshRejected);
      await settle();
      queue.setPending(<PendingAlert>[]);
      session.openSession(userId: 'u-2');
      await settle();

      expect(state().rideId, isNull);
      expect(state().showsNotice, isFalse);
    });

    test('déconnexion volontaire : rien n\'est dit', () async {
      session.closeSession();
      await settle();

      expect(state().showsNotice, isFalse);
    });
  });

  group('fin de session et changement de compte', () {
    setUp(() async {
      queue.setPending(<PendingAlert>[pendingAlert(rideId)]);
      await start();
      expect(state().phase, AlertPhase.queued);
    });

    test('la session se ferme pendant l\'attente : état vidé, rien n\'est promis ni affiché', () async {
      session.closeSession();
      await settle();

      expect(state().rideId, isNull);
      expect(state().showsNotice, isFalse);
      expect(state().canSend, isFalse);
    });

    test('un autre compte ne voit pas l\'alerte du premier et part d\'une confirmation', () async {
      session.closeSession();
      await settle();
      // La vraie file ne rend jamais l'alerte d'un autre compte (purgée, ou mise à l'écart).
      queue.setPending(<PendingAlert>[]);
      session.openSession(userId: 'u-2');
      await settle();

      expect(state().rideId, isNull);
      expect(state().showsNotice, isFalse);
      controller().open(rideId);
      await settle();
      expect(state().phase, AlertPhase.confirm, reason: 'l\'alerte de l\'autre compte n\'est pas reprise');
    });

    test('un autre compte sans déconnexion vide aussi l\'état et relit la file du nouveau compte', () async {
      final int before = queue.watchers;
      queue.setPending(<PendingAlert>[]);
      session.openSession(userId: 'u-2');
      await settle();

      expect(state().rideId, isNull);
      expect(queue.watchers, greaterThan(before), reason: 'la file est relue pour le compte connecté');
      expect(state().showsNotice, isFalse);
    });

    test('le renouvellement des jetons du même compte ne vide rien', () async {
      session.openSession();
      await settle();

      expect(state().phase, AlertPhase.queued);
      expect(state().rideId, rideId);
    });

    test('après la reconnexion du même compte, l\'alerte libérée est retrouvée', () async {
      session.closeSession();
      await settle();
      session.openSession();
      await settle();

      expect(state().phase, AlertPhase.queued);
      expect(state().rideId, rideId);
    });

    test('une réponse de la file arrivée après la fin de session n\'est pas appliquée', () async {
      session.closeSession();
      await settle();

      queue.emit(FakeAlertQueue.keyOf(rideId), const AlertSent());
      await settle();

      expect(state().rideId, isNull);
      expect(state().phase, AlertPhase.confirm);
    });
  });

  group('sans file locale (la base ne s\'est pas ouverte)', () {
    setUp(() async {
      container = alertContainer(gateway, network: network, session: session);
      container.listen(alertControllerProvider, (AlertState? _, AlertState _) {});
      await container.read(sessionControllerProvider.future);
      await settle();
    });

    test('envoi direct : sans réseau, le bouton est inactif, rien n\'est gardé', () async {
      network.online = false;
      controller().open(rideId);
      await settle();

      expect(state().keepsOffline, isFalse);
      expect(state().canSend, isFalse);
      await controller().send();
      expect(gateway.sent, isEmpty);
      expect(state().showsNotice, isFalse);
    });

    test('envoi direct : le 201 dit « envoyée », avec une clé générée', () async {
      controller().open(rideId);
      await settle();

      await controller().send();

      expect(state().phase, AlertPhase.sent);
      expect(gateway.sent, hasLength(1));
      expect(state().showsNotice, isFalse);
    });
  });
}
