import 'dart:async';

import 'package:chauffeur/features/alert/alert_controller.dart';
import 'package:chauffeur/features/alert/alert_gateway.dart';
import 'package:chauffeur/features/alert/alert_models.dart';
import 'package:chauffeur/features/alert/alert_state.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';

import 'alert_fakes.dart';

/// L'alerte du chauffeur par la file locale (L1-SAF-01, partie chauffeur 2).
void main() {
  late FakeAlertGateway gateway;
  late FakeNetworkStatus network;
  late ProviderContainer container;

  const String otherRideId = '11111111-2222-4333-8444-555555555555';

  AlertController controller() => container.read(alertControllerProvider.notifier);
  AlertState state() => container.read(alertControllerProvider);

  /// Laisse les lectures asynchrones (réseau, file) et les flux se terminer.
  Future<void> settle() async {
    for (int i = 0; i < 5; i++) {
      await Future<void>.delayed(Duration.zero);
    }
  }

  /// Fait vivre le contrôleur comme `AlertHost` : il lit la file dès le démarrage.
  Future<void> start() async {
    container.listen(alertControllerProvider, (AlertState? _, AlertState _) {});
    container.read(alertControllerProvider);
    await settle();
  }

  setUp(() async {
    gateway = FakeAlertGateway();
    network = FakeNetworkStatus();
    container = alertContainer(gateway, network: network);
    await start();
  });

  group('envoi avec réseau', () {
    test('à l\'ouverture : confirmation, rien n\'est demandé', () async {
      controller().open(demoRideId);
      await settle();

      expect(state().phase, AlertPhase.confirm);
      expect(state().rideId, demoRideId);
      expect(state().offline, isFalse);
      expect(state().screenOpen, isTrue);
      expect(gateway.sent, isEmpty);
    });

    test('le cœur répond 201 : l\'alerte est envoyée', () async {
      controller().open(demoRideId);
      await settle();

      await controller().send();

      expect(state().phase, AlertPhase.sent);
      expect(gateway.sent, <String>[demoRideId]);
      expect(gateway.inQueue, isEmpty);
    });

    test('un double toucher ne crée qu\'une alerte', () async {
      gateway.gate = Completer<void>();
      controller().open(demoRideId);
      await settle();

      final Future<void> first = controller().send();
      expect(state().phase, AlertPhase.sending);
      await controller().send();
      gateway.gate!.complete();
      await first;

      expect(gateway.sent, hasLength(1));
      expect(state().phase, AlertPhase.sent);
    });

    test('un changement du fournisseur pendant l\'envoi ne remet pas l\'état à zéro', () async {
      gateway.gate = Completer<void>();
      controller().open(demoRideId);
      await settle();

      final Future<void> sending = controller().send();
      container.invalidate(alertGatewayProvider);
      await settle();

      expect(state().rideId, demoRideId);
      expect(state().phase, AlertPhase.sending);

      gateway.gate!.complete();
      await sending;

      expect(state().phase, AlertPhase.sent);
      expect(gateway.sent, hasLength(1));
    });

    test('après « envoyée », un nouveau toucher n\'envoie rien', () async {
      controller().open(demoRideId);
      await settle();
      await controller().send();

      await controller().send();

      expect(gateway.sent, hasLength(1));
    });

    test('sans course ouverte, rien ne part', () async {
      await controller().send();

      expect(gateway.sent, isEmpty);
    });

    test('une seconde alerte après « envoyée » est une nouvelle demande', () async {
      controller().open(demoRideId);
      await settle();
      await controller().send();
      controller().leave();

      controller().open(demoRideId);
      await settle();
      expect(state().phase, AlertPhase.confirm);
      await controller().send();

      expect(gateway.sent, hasLength(2));
      expect(state().phase, AlertPhase.sent);
    });
  });

  group('sans réseau : l\'alerte est gardée dans la file', () {
    test('le bouton reste actif et la confirmation le dit', () async {
      network.online = false;
      controller().open(demoRideId);
      await settle();

      expect(state().offline, isTrue);
      expect(state().canSend, isTrue);
    });

    test('envoi sans réseau : « en attente d\'envoi », jamais « envoyée »', () async {
      network.online = false;
      gateway.answer = () => const AlertQueued('cle-1');
      controller().open(demoRideId);
      await settle();

      await controller().send();

      expect(state().phase, AlertPhase.queued);
      expect(state().phase, isNot(AlertPhase.sent));
      expect(gateway.inQueue.single.idempotencyKey, 'cle-1');
      expect(gateway.created, hasLength(1));
      expect(state().canSend, isFalse);
    });

    test('au retour du réseau, la file envoie seule : « envoyée » seulement sur la réponse', () async {
      gateway.answer = () => const AlertQueued('cle-1');
      controller().open(demoRideId);
      await settle();
      await controller().send();
      expect(state().phase, AlertPhase.queued);

      gateway.finish('cle-1', const AlertSent());
      await settle();

      expect(state().phase, AlertPhase.sent);
      expect(gateway.created, hasLength(1), reason: 'aucun second envoi : la clé d\'origine part seule');
      expect(gateway.sent, hasLength(1));
    });

    test('toucher de nouveau « Alerte » : l\'état est retrouvé, aucune seconde alerte', () async {
      gateway.answer = () => const AlertQueued('cle-1');
      controller().open(demoRideId);
      await settle();
      await controller().send();
      controller().leave();
      expect(state().phase, AlertPhase.queued);
      expect(state().screenOpen, isFalse);

      controller().open(demoRideId);
      await settle();

      expect(state().phase, AlertPhase.queued);
      expect(state().screenOpen, isTrue);
      await controller().send();
      expect(gateway.created, hasLength(1));
      expect(gateway.inQueue, hasLength(1));
    });

    test('alerte déjà gardée sans état en mémoire (redémarrage) : retrouvée à l\'ouverture', () async {
      gateway.keep(demoRideId, 'cle-1');
      await settle();
      // L'alerte gardée est reprise dès le démarrage, avant tout geste du chauffeur.
      expect(state().phase, AlertPhase.queued);
      expect(state().rideId, demoRideId);
      expect(state().showsNotice, isTrue);

      controller().open(demoRideId);
      await settle();

      expect(state().phase, AlertPhase.queued);
      expect(state().canSend, isFalse);
      expect(gateway.created, isEmpty);
    });

    test('rouvrir l\'écran d\'une alerte gardée relance l\'envoi tout de suite', () async {
      gateway.keep(demoRideId, 'cle-1');
      await settle();
      final int before = gateway.retries;

      controller().open(demoRideId);
      await settle();
      controller().leave();
      controller().open(demoRideId);
      await settle();

      expect(gateway.retries, before + 2, reason: 'une relance à chaque ouverture, sans plafond ajouté');
      expect(gateway.created, isEmpty, reason: 'même alerte, même clé : rien de recréé');
    });

    test('ouvrir l\'écran sans alerte gardée ne relance rien', () async {
      controller().open(demoRideId);
      await settle();

      expect(gateway.retries, 0);
    });

    test('alerte gardée avant le démarrage : l\'état est lu depuis la file au démarrage', () async {
      final FakeAlertGateway restarted = FakeAlertGateway()..keep(demoRideId, 'cle-9');
      container = alertContainer(restarted);
      await start();

      expect(state().phase, AlertPhase.queued);
      expect(state().rideId, demoRideId);
      expect(state().showsNotice, isTrue);
    });

    test('confirmation ouverte pendant qu\'une alerte de la course est lue dans la file : reprise', () async {
      controller().open(demoRideId);
      await settle();
      expect(state().phase, AlertPhase.confirm);

      gateway.keep(demoRideId, 'cle-1');
      await settle();

      expect(state().phase, AlertPhase.queued);
      expect(state().canSend, isFalse);
    });

    test('une alerte gardée pour une autre course ne se mélange pas à la nouvelle confirmation', () async {
      gateway.keep(otherRideId, 'cle-autre');
      await settle();

      controller().open(demoRideId);
      await settle();

      expect(state().rideId, demoRideId);
      expect(state().phase, AlertPhase.confirm);
      await controller().send();
      expect(gateway.created.map(((String, String) c) => c.$1), <String>[demoRideId]);
    });

    test('la perte du réseau change le texte, sans rien bloquer', () async {
      gateway.answer = () => const AlertQueued('cle-1');
      controller().open(demoRideId);
      await settle();
      await controller().send();

      network.changes.add(false);
      await settle();
      expect(state().offline, isTrue);
      network.changes.add(true);
      await settle();
      expect(state().offline, isFalse);
    });
  });

  group('résultat tardif, écran d\'alerte fermé', () {
    Future<void> queueThenLeave() async {
      gateway.answer = () => const AlertQueued('cle-1');
      controller().open(demoRideId);
      await settle();
      await controller().send();
      controller().leave();
    }

    test('gardée : visible sur la course, écran fermé', () async {
      await queueThenLeave();

      expect(state().showsNotice, isTrue);
      expect(state().phase, AlertPhase.queued);
    });

    test('envoyée plus tard : « envoyée » à la réponse du cœur, visible jusqu\'à « Compris »', () async {
      await queueThenLeave();

      gateway.finish('cle-1', const AlertSent());
      await settle();

      expect(state().phase, AlertPhase.sent);
      expect(state().showsNotice, isTrue);

      controller().acknowledge();

      expect(state().showsNotice, isFalse);
      expect(state().rideId, isNull);
    });

    test('refus définitif (course terminée) : « non envoyée », visible même écran fermé', () async {
      await queueThenLeave();

      gateway.finish('cle-1', const AlertRefused(AlertFailure.notActive, traceId: 'tr-9'));
      await settle();

      expect(state().phase, AlertPhase.failed);
      expect(state().failure, AlertFailure.notActive);
      expect(state().traceId, 'tr-9');
      expect(state().showsNotice, isTrue);
      expect(state().canSend, isFalse);
    });

    test('le résultat d\'une autre action de la file ne touche pas l\'alerte', () async {
      await queueThenLeave();

      gateway.finish('une-autre-cle', const AlertSent());
      await settle();

      expect(state().phase, AlertPhase.queued);
    });

    test('un refus ne revient jamais en « envoyée »', () async {
      await queueThenLeave();
      gateway.finish('cle-1', const AlertRefused(AlertFailure.notActive));
      await settle();

      gateway.finish('cle-1', const AlertSent());
      await settle();

      expect(state().phase, AlertPhase.failed);
    });

    test('alerte sortie de la file sans résultat : rien n\'est affirmé, l\'envoi n\'est pas confirmé', () async {
      await queueThenLeave();

      gateway.vanish('cle-1');
      await settle();

      expect(state().phase, AlertPhase.failed);
      expect(state().failure, AlertFailure.unexpected);
    });

    test('le résultat qui arrive juste après la sortie de la file l\'emporte', () async {
      await queueThenLeave();

      gateway.vanish('cle-1');
      gateway.publish(const AlertOutcome('cle-1', AlertSent()));
      await settle();

      expect(state().phase, AlertPhase.sent);
    });

    test('écran ouvert à l\'arrivée du résultat : l\'écran le dit, pas de bandeau', () async {
      gateway.answer = () => const AlertQueued('cle-1');
      controller().open(demoRideId);
      await settle();
      await controller().send();

      gateway.finish('cle-1', const AlertSent());
      await settle();

      expect(state().phase, AlertPhase.sent);
      expect(state().showsNotice, isFalse);
    });

    test('fermer l\'écran après avoir lu « envoyée » rend l\'état de repos', () async {
      controller().open(demoRideId);
      await settle();
      await controller().send();

      controller().leave();

      expect(state().rideId, isNull);
      expect(state().showsNotice, isFalse);
    });

    test('fermer la confirmation sans rien envoyer rend l\'état de repos', () async {
      controller().open(demoRideId);
      await settle();

      controller().leave();

      expect(state().rideId, isNull);
      expect(gateway.sent, isEmpty);
    });
  });

  group('refus et incertitudes', () {
    test('409 RIDE_NOT_ACTIVE : refusée, jamais « envoyée », pas de renvoi', () async {
      gateway.answer = () => const AlertRefused(AlertFailure.notActive, traceId: 'tr-9');
      controller().open(demoRideId);
      await settle();

      await controller().send();

      expect(state().phase, AlertPhase.failed);
      expect(state().failure, AlertFailure.notActive);
      expect(state().traceId, 'tr-9');
      expect(state().canSend, isFalse);

      await controller().send();
      expect(gateway.sent, hasLength(1));
    });

    test('après un refus, rouvrir l\'alerte repart de la confirmation', () async {
      gateway.answer = () => const AlertRefused(AlertFailure.forbidden);
      controller().open(demoRideId);
      await settle();
      await controller().send();
      controller().leave();

      gateway.answer = null;
      controller().open(demoRideId);
      await settle();
      expect(state().phase, AlertPhase.confirm);
      await controller().send();

      expect(gateway.sent, hasLength(2));
      expect(state().phase, AlertPhase.sent);
    });

    test('erreur interne : rien n\'est affirmé, le renvoi retrouve l\'alerte gardée', () async {
      gateway.error = StateError('boum');
      controller().open(demoRideId);
      await settle();

      await controller().send();

      expect(state().phase, AlertPhase.failed);
      expect(state().failure, AlertFailure.unexpected);
      expect(state().canSend, isTrue);

      // L'alerte avait été gardée malgré l'erreur : le renvoi la retrouve, sans en créer une seconde.
      gateway.error = null;
      gateway.keep(demoRideId, 'cle-1');
      await settle();
      await controller().send();

      expect(gateway.created, isEmpty);
      expect(state().phase, AlertPhase.queued);
    });

    test('un succès autre que 201 n\'est pas « envoyée »', () async {
      gateway.answer = () => const AlertUnconfirmed();
      controller().open(demoRideId);
      await settle();

      await controller().send();

      expect(state().phase, AlertPhase.failed);
      expect(state().failure, AlertFailure.unexpected);
      expect(state().canSend, isTrue);
    });

    test('un résultat « non confirmé » de la file n\'est pas « envoyée »', () async {
      gateway.answer = () => const AlertQueued('cle-1');
      controller().open(demoRideId);
      await settle();
      await controller().send();

      gateway.finish('cle-1', const AlertUnconfirmed());
      await settle();

      expect(state().phase, AlertPhase.failed);
      expect(state().failure, AlertFailure.unexpected);
    });

    test('état du réseau illisible : le chauffeur n\'est pas bloqué', () async {
      network.error = StateError('illisible');
      controller().open(demoRideId);
      await settle();

      expect(state().offline, isFalse);
      await controller().send();
      expect(state().phase, AlertPhase.sent);
    });
  });

  group('fin de session et changement de compte', () {
    test('la fin de session vide l\'état suivi : rien du chauffeur d\'avant ne reste', () async {
      gateway.answer = () => const AlertQueued('cle-1');
      controller().open(demoRideId);
      await settle();
      await controller().send();
      expect(state().phase, AlertPhase.queued);

      // Ce que fait `ServiceScopeListener` : l'état est remis à zéro et relu aussitôt ; la file
      // du compte ne se lit plus (purgée ou mise à l'écart par `OutboxUserScopeListener`).
      gateway.clearForSessionEnd();
      container.invalidate(alertControllerProvider);
      container.read(alertControllerProvider);

      expect(state().rideId, isNull);
      expect(state().phase, AlertPhase.confirm);
      expect(state().showsNotice, isFalse);
    });

    test('un résultat arrivé après la fin de session n\'écrit pas dans l\'état purgé', () async {
      gateway.answer = () => const AlertQueued('cle-1');
      controller().open(demoRideId);
      await settle();
      await controller().send();
      gateway.clearForSessionEnd();
      container.invalidate(alertControllerProvider);
      container.read(alertControllerProvider);

      gateway.finish('cle-1', const AlertSent());
      await settle();

      expect(state().phase, AlertPhase.confirm);
      expect(state().rideId, isNull);
    });

    test('la clé d\'une alerte gardée n\'est pas reprise par le chauffeur suivant', () async {
      gateway.answer = () => const AlertQueued('cle-1');
      controller().open(demoRideId);
      await settle();
      await controller().send();
      // Le nouveau compte ne voit rien dans la file (la file est filtrée par compte).
      gateway.clearForSessionEnd();
      container.invalidate(alertControllerProvider);
      container.read(alertControllerProvider);

      gateway.answer = null;
      controller().open(demoRideId);
      await settle();
      await controller().send();

      expect(state().phase, AlertPhase.sent);
      expect(gateway.created, hasLength(2));
      expect(gateway.created[1].$2, isNot('cle-1'));
    });
  });
}
