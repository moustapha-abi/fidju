import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:passager/features/alert/alert_controller.dart';
import 'package:passager/features/alert/alert_gateway.dart';
import 'package:passager/features/alert/alert_models.dart';
import 'package:passager/features/alert/alert_state.dart';

import '../ride/order/support.dart' show FakeSession, signedInSession;
import 'alert_fakes.dart';

void main() {
  late FakeAlertGateway gateway;
  late FakeNetworkStatus network;
  late FakeSession session;
  late ProviderContainer container;

  AlertController controller() => container.read(alertControllerProvider.notifier);
  AlertState state() => container.read(alertControllerProvider);

  /// Laisse les lectures asynchrones (état du réseau) se terminer.
  Future<void> settle() => Future<void>.delayed(Duration.zero);

  setUp(() async {
    gateway = FakeAlertGateway();
    network = FakeNetworkStatus();
    session = FakeSession(signedInSession());
    container = alertContainer(gateway, network: network, session: session);
    // Le provider est gardé en vie pendant le test.
    container.listen(alertControllerProvider, (AlertState? _, AlertState _) {});
    // La session est connue avant le premier geste.
    await container.read(sessionControllerProvider.future);
    await settle();
  });

  test('à l\'ouverture : confirmation, rien n\'est envoyé', () async {
    controller().open(rideId);
    await settle();

    expect(state().phase, AlertPhase.confirm);
    expect(state().rideId, rideId);
    expect(state().offline, isFalse);
    expect(gateway.sent, isEmpty);
  });

  test('« Oui, envoyer l\'alerte » : le cœur répond 201, l\'alerte est envoyée', () async {
    controller().open(rideId);
    await settle();

    await controller().send();

    expect(state().phase, AlertPhase.sent);
    expect(gateway.sent, hasLength(1));
    expect(gateway.sent.single.$1, rideId);
    expect(IdempotencyKey.isValid(gateway.sent.single.$2), isTrue);
  });

  test('un double toucher n\'envoie qu\'une alerte (même clé, un seul appel)', () async {
    gateway.gate = Completer<void>();
    controller().open(rideId);
    await settle();

    final Future<void> first = controller().send();
    expect(state().phase, AlertPhase.sending);
    final Future<void> second = controller().send();
    await second;
    gateway.gate!.complete();
    await first;

    expect(gateway.sent, hasLength(1));
    expect(state().phase, AlertPhase.sent);
  });

  test('un changement du fournisseur pendant l\'envoi ne remet pas l\'état à zéro', () async {
    gateway.gate = Completer<void>();
    controller().open(rideId);
    await settle();

    final Future<void> sending = controller().send();
    container.invalidate(alertGatewayProvider);
    await settle();

    expect(state().rideId, rideId);
    expect(state().phase, AlertPhase.sending);

    gateway.gate!.complete();
    await sending;

    expect(state().phase, AlertPhase.sent);
    expect(gateway.sent, hasLength(1));
  });

  test('après « envoyée », un nouveau toucher n\'envoie rien', () async {
    controller().open(rideId);
    await settle();
    await controller().send();

    await controller().send();

    expect(gateway.sent, hasLength(1));
  });

  test('aucune réponse du cœur : jamais « envoyée », la clé est gardée au renvoi', () async {
    gateway.answer = () => const AlertRetry(AlertFailure.network);
    controller().open(rideId);
    await settle();

    await controller().send();

    expect(state().phase, AlertPhase.failed);
    expect(state().failure, AlertFailure.network);
    expect(state().canSend, isTrue);

    gateway.answer = null;
    await controller().send();

    expect(gateway.sent, hasLength(2));
    expect(gateway.sent[1].$2, gateway.sent[0].$2, reason: 'même clé : une seule alerte côté cœur');
    expect(state().phase, AlertPhase.sent);
  });

  test('aucun renvoi automatique après un échec', () async {
    gateway.answer = () => const AlertRetry(AlertFailure.serverBusy);
    controller().open(rideId);
    await settle();
    await controller().send();

    await Future<void>.delayed(const Duration(milliseconds: 50));

    expect(gateway.sent, hasLength(1));
    expect(state().phase, AlertPhase.failed);
  });

  test('409 RIDE_NOT_ACTIVE : refusée, jamais « envoyée », pas de renvoi', () async {
    gateway.answer = () => const AlertRefused(AlertFailure.notActive);
    controller().open(rideId);
    await settle();

    await controller().send();

    expect(state().phase, AlertPhase.failed);
    expect(state().failure, AlertFailure.notActive);
    expect(state().canSend, isFalse);

    await controller().send();
    expect(gateway.sent, hasLength(1));
  });

  test('un refus définitif épuise la clé : un nouvel essai en génère une autre', () async {
    gateway.answer = () => const AlertRefused(AlertFailure.forbidden);
    controller().open(rideId);
    await settle();
    await controller().send();

    gateway.answer = null;
    controller().open(rideId);
    await settle();
    await controller().send();

    expect(gateway.sent, hasLength(2));
    expect(gateway.sent[1].$2, isNot(gateway.sent[0].$2));
  });

  test('une seconde alerte après « envoyée » part avec une nouvelle clé', () async {
    controller().open(rideId);
    await settle();
    await controller().send();

    controller().open(rideId);
    await settle();
    expect(state().phase, AlertPhase.confirm);
    await controller().send();

    expect(gateway.sent, hasLength(2));
    expect(gateway.sent[1].$2, isNot(gateway.sent[0].$2));
    expect(state().phase, AlertPhase.sent);
  });

  test('fermer puis rouvrir après un échec sans réponse : la même clé est rejouée', () async {
    gateway.answer = () => const AlertRetry(AlertFailure.network);
    controller().open(rideId);
    await settle();
    await controller().send();
    controller().close();

    gateway.answer = null;
    controller().open(rideId);
    await settle();
    expect(state().phase, AlertPhase.confirm);
    await controller().send();

    expect(gateway.sent[1].$2, gateway.sent[0].$2);
  });

  test('une autre course n\'hérite jamais de la clé de la précédente', () async {
    gateway.answer = () => const AlertRetry(AlertFailure.network);
    controller().open(rideId);
    await settle();
    await controller().send();

    gateway.answer = null;
    controller().open('11111111-2222-4333-8444-555555555555');
    await settle();
    await controller().send();

    expect(gateway.sent[1].$2, isNot(gateway.sent[0].$2));
    expect(gateway.sent[1].$1, '11111111-2222-4333-8444-555555555555');
  });

  test('erreur interne : rien n\'est affirmé, la clé est gardée', () async {
    gateway.error = StateError('boum');
    controller().open(rideId);
    await settle();

    await controller().send();

    expect(state().phase, AlertPhase.failed);
    expect(state().failure, AlertFailure.unexpected);
    expect(state().canSend, isTrue);

    gateway.error = null;
    await controller().send();
    expect(gateway.sent[1].$2, gateway.sent[0].$2);
    expect(state().phase, AlertPhase.sent);
  });

  test('un succès autre que 201 n\'est pas « envoyée »', () async {
    gateway.answer = () => const AlertUnconfirmed();
    controller().open(rideId);
    await settle();

    await controller().send();

    expect(state().phase, AlertPhase.failed);
    expect(state().failure, AlertFailure.unexpected);
  });

  test('sans réseau : l\'envoi est inactif et rien ne part', () async {
    network.online = false;
    controller().open(rideId);
    await settle();

    expect(state().offline, isTrue);
    expect(state().canSend, isFalse);
    await controller().send();

    expect(gateway.sent, isEmpty);
    expect(state().phase, AlertPhase.confirm);
  });

  test('le retour du réseau réactive l\'envoi, sa perte le désactive', () async {
    network.online = false;
    controller().open(rideId);
    await settle();

    network.changes.add(true);
    await settle();
    expect(state().offline, isFalse);
    expect(state().canSend, isTrue);

    network.changes.add(false);
    await settle();
    expect(state().offline, isTrue);
  });

  test('réseau perdu pendant l\'envoi puis échec : le renvoi est inactif, avec sa raison', () async {
    gateway.gate = Completer<void>();
    gateway.answer = () => const AlertRetry(AlertFailure.network);
    controller().open(rideId);
    await settle();

    final Future<void> sending = controller().send();
    await settle();
    network.changes.add(false);
    await settle();

    // L'état affiché ne bouge pas pendant l'envoi.
    expect(state().phase, AlertPhase.sending);
    expect(state().offline, isFalse);

    gateway.gate!.complete();
    await sending;

    expect(state().phase, AlertPhase.failed);
    expect(state().failure, AlertFailure.network);
    expect(state().offline, isTrue);
    expect(state().canSend, isFalse);
    await controller().send();
    expect(gateway.sent, hasLength(1), reason: 'aucun renvoi sans réseau');

    // Le retour du réseau réactive le renvoi, avec la même clé.
    network.changes.add(true);
    await settle();
    expect(state().canSend, isTrue);
  });

  test('réseau perdu puis revenu pendant l\'envoi : le renvoi reste possible', () async {
    gateway.gate = Completer<void>();
    gateway.answer = () => const AlertRetry(AlertFailure.network);
    controller().open(rideId);
    await settle();

    final Future<void> sending = controller().send();
    await settle();
    network.changes.add(false);
    await settle();
    network.changes.add(true);
    await settle();

    gateway.gate!.complete();
    await sending;

    expect(state().phase, AlertPhase.failed);
    expect(state().offline, isFalse);
    expect(state().canSend, isTrue);
  });

  test('état du réseau illisible : le passager n\'est pas bloqué', () async {
    network.error = StateError('illisible');
    controller().open(rideId);
    await settle();

    expect(state().offline, isFalse);
    await controller().send();
    expect(state().phase, AlertPhase.sent);
  });

  group('compte désactivé pendant l\'envoi direct', () {
    /// Lance un envoi retenu, puis désactive le compte. L'envoi est rendu dans un
    /// enregistrement : une fonction `async` ne peut pas rendre un futur sans l'attendre.
    Future<({Future<void> sending})> sendThenDisable() async {
      gateway.gate = Completer<void>();
      controller().open(rideId);
      await settle();
      final Future<void> sending = controller().send();
      session.endsSession = true;
      await session.endBecause(SessionEndReason.accountDisabled);
      return (sending: sending);
    }

    test('refus du cœur : « non envoyée », lisible, sans renvoi ; effacé au compte suivant', () async {
      gateway.answer = () => const AlertRefused(AlertFailure.forbidden);
      final Future<void> sending = (await sendThenDisable()).sending;
      gateway.gate!.complete();
      await sending;

      expect(state().phase, AlertPhase.failed);
      expect(state().failure, AlertFailure.accountDisabled);
      expect(state().canSend, isFalse);
      controller().close();
      expect(state().showsNotice, isTrue);

      session.openSession(userId: 'u-2');
      await settle();

      expect(state().rideId, isNull);
      expect(state().showsNotice, isFalse);
    });

    test('201 arrivé malgré tout : « envoyée », jamais « non envoyée »', () async {
      final Future<void> sending = (await sendThenDisable()).sending;
      gateway.gate!.complete();
      await sending;

      expect(state().phase, AlertPhase.sent);
    });

    test('aucune réponse : rien n\'est affirmé', () async {
      gateway.answer = () => const AlertRetry(AlertFailure.network);
      final Future<void> sending = (await sendThenDisable()).sending;
      gateway.gate!.complete();
      await sending;

      expect(state().failure, AlertFailure.unexpected);
      expect(state().canSend, isFalse);
    });
  });

  group('fin de session et changement de compte', () {
    test('la session se ferme : course, clé et état sont oubliés, aucun renvoi', () async {
      gateway.answer = () => const AlertRetry(AlertFailure.network);
      controller().open(rideId);
      await settle();
      await controller().send();
      expect(state().canSend, isTrue);

      session.closeSession();
      await settle();

      expect(state().rideId, isNull);
      expect(state().phase, AlertPhase.confirm);
      expect(state().failure, isNull);
      expect(state().canSend, isFalse);
      await controller().send();
      expect(gateway.sent, hasLength(1), reason: 'aucun renvoi sans course ouverte');
    });

    test('la clé d\'un compte ne sert pas au suivant, même pour la même course', () async {
      gateway.answer = () => const AlertRetry(AlertFailure.network);
      controller().open(rideId);
      await settle();
      await controller().send();

      session.closeSession();
      await settle();
      session.openSession(userId: 'u-2');
      await settle();
      gateway.answer = null;
      controller().open(rideId);
      await settle();
      await controller().send();

      expect(gateway.sent, hasLength(2));
      expect(gateway.sent[1].$2, isNot(gateway.sent[0].$2));
    });

    test('un autre compte sans passer par la déconnexion vide aussi l\'état', () async {
      gateway.answer = () => const AlertRetry(AlertFailure.network);
      controller().open(rideId);
      await settle();
      await controller().send();

      session.openSession(userId: 'u-2');
      await settle();

      expect(state().rideId, isNull);
      expect(state().canSend, isFalse);
      await controller().send();
      expect(gateway.sent, hasLength(1));
    });

    test('le renouvellement des jetons du même compte ne vide rien', () async {
      controller().open(rideId);
      await settle();

      session.openSession();
      await settle();

      expect(state().rideId, rideId);
      expect(state().canSend, isTrue);
    });

    test('une réponse tardive après la fin de session ne réécrit pas l\'état', () async {
      gateway.gate = Completer<void>();
      controller().open(rideId);
      await settle();
      final Future<void> sending = controller().send();
      expect(state().phase, AlertPhase.sending);

      session.closeSession();
      await settle();
      expect(state().rideId, isNull);

      gateway.gate!.complete();
      await sending;

      expect(state().rideId, isNull);
      expect(state().phase, AlertPhase.confirm);
    });

    test('une erreur tardive après la fin de session ne réécrit pas l\'état', () async {
      gateway.gate = Completer<void>();
      gateway.error = StateError('boum');
      controller().open(rideId);
      await settle();
      final Future<void> sending = controller().send();

      session.closeSession();
      await settle();
      gateway.gate!.complete();
      await sending;

      expect(state().rideId, isNull);
      expect(state().phase, AlertPhase.confirm);
      expect(state().failure, isNull);
    });

    test('SessionChanged : l\'essai prend fin, aucun renvoi proposé, clé oubliée', () async {
      gateway.error = const SessionChanged();
      controller().open(rideId);
      await settle();

      await controller().send();

      expect(state().phase, AlertPhase.failed);
      expect(state().failure, AlertFailure.sessionRequired);
      expect(state().canSend, isFalse);
      await controller().send();
      expect(gateway.sent, hasLength(1));

      gateway.error = null;
      controller().open(rideId);
      await settle();
      await controller().send();
      expect(gateway.sent[1].$2, isNot(gateway.sent[0].$2));
    });
  });

  test('sans course ouverte, rien ne part', () async {
    await controller().send();

    expect(gateway.sent, isEmpty);
  });
}
