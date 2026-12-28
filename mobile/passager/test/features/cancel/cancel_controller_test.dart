import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:passager/features/cancel/cancel_controller.dart';
import 'package:passager/features/cancel/cancel_gateway.dart';
import 'package:passager/features/cancel/cancel_models.dart';
import 'package:passager/features/cancel/cancel_state.dart';
import 'package:passager/features/ride/tracking/ride_tracking.dart';

import 'cancel_fakes.dart';

/// Contrôleur d'annulation : états, clé d'idempotence, doute gardé et sa levée, compte,
/// réponse tardive. Aucun widget.
void main() {
  const String otherRide = '11111111-2222-4333-8444-555555555555';
  const String label = "L'attente est trop longue";
  const String otherLabel = "J'ai changé d'avis";

  late FakeCancelGateway gateway;
  late FakeNetworkStatus network;
  late FakeSession session;
  late FakeTracking tracking;
  late ProviderContainer container;

  setUp(() {
    gateway = FakeCancelGateway();
    network = FakeNetworkStatus();
    session = FakeSession(signedInSession());
    tracking = FakeTracking(trackedRide());
    container = cancelContainer(gateway, network: network, session: session, tracking: tracking);
    container.listen(cancelControllerProvider, (CancelState? _, CancelState _) {});
  });

  CancelController controller() => container.read(cancelControllerProvider.notifier);
  CancelState state() => container.read(cancelControllerProvider);

  /// Laisse passer les microtâches : lecture du réseau, session.
  Future<void> settle() async {
    await Future<void>.delayed(Duration.zero);
    await Future<void>.delayed(Duration.zero);
  }

  /// Ouvre l'annulation de [ride] et choisit une raison.
  Future<void> openAndChoose({String ride = rideId, String text = label}) async {
    controller().open(ride);
    await settle();
    controller().choose(CancelReason.waitTooLong, text);
  }

  group('envoi', () {
    test('ouverture : aucune raison, rien ne part, le bouton est inactif', () async {
      controller().open(rideId);
      await settle();

      expect(state().rideId, rideId);
      expect(state().reason, isNull);
      expect(state().phase, CancelPhase.choosing);
      expect(state().canConfirm, isFalse);
      await controller().confirm();
      expect(gateway.sent, isEmpty);
    });

    test('la raison choisie est envoyée telle quelle, avec une clé valide ; 200 : annulée', () async {
      await openAndChoose();

      await controller().confirm();

      expect(gateway.sent, hasLength(1));
      expect(gateway.sent.single.$1, rideId);
      expect(gateway.sent.single.$2, label);
      expect(IdempotencyKey.isValid(gateway.sent.single.$3), isTrue);
      expect(state().phase, CancelPhase.done);
      expect(state().doubt, isNull);
    });

    test('200 : la course rendue par le cœur est montrée au suivi', () async {
      gateway.answer = () => CancelDone(trackedRide(status: 'ANNULEE', revision: 9));
      await openAndChoose();

      await controller().confirm();

      expect(tracking.calls, <String>['apply']);
      expect(container.read(rideTrackingProvider).ride!.status, 'ANNULEE');
    });

    test('200 sans course lisible : le suivi relit la course', () async {
      await openAndChoose();

      await controller().confirm();

      expect(tracking.calls, <String>['refresh']);
    });

    test('un second toucher pendant l\'envoi est ignoré, la raison ne change plus', () async {
      gateway.gate = Completer<void>();
      await openAndChoose();

      final Future<void> sending = controller().confirm();
      await settle();
      await controller().confirm();
      controller().choose(CancelReason.other, 'Autre raison');

      expect(state().phase, CancelPhase.sending);
      expect(state().canConfirm, isFalse);
      expect(state().canGoBack, isFalse);
      expect(gateway.sent, hasLength(1));
      expect(state().reason, CancelReason.waitTooLong);

      gateway.gate!.complete();
      await sending;
      expect(state().phase, CancelPhase.done);
    });

    test('une raison vide ou non choisie ne part jamais', () async {
      controller().open(rideId);
      await settle();
      controller().choose(CancelReason.other, '   ');

      expect(state().reason, isNull);
      await controller().confirm();
      expect(gateway.sent, isEmpty);
    });

    test('chaque raison est envoyée avec son libellé', () async {
      for (final CancelReason reason in CancelReason.values) {
        controller().open(rideId);
        await settle();
        controller().choose(reason, 'libellé ${reason.name}');
        await controller().confirm();
        expect(gateway.sent.last.$2, 'libellé ${reason.name}');
      }
      expect(gateway.sent, hasLength(CancelReason.values.length));
    });
  });

  group('sans réseau', () {
    test('bouton inactif, rien ne part, rien n\'est gardé', () async {
      network.online = false;
      controller().open(rideId);
      await settle();
      controller().choose(CancelReason.waitTooLong, label);

      expect(state().offline, isTrue);
      expect(state().canConfirm, isFalse);
      await controller().confirm();

      expect(gateway.sent, isEmpty);
      expect(state().phase, CancelPhase.choosing);
      expect(state().doubt, isNull);
      // Rien n'a été gardé : la prochaine ouverture est neuve.
      controller().open(rideId);
      await settle();
      expect(state().reason, isNull);
    });

    test('le retour du réseau réactive le bouton, sa perte le désactive', () async {
      network.online = false;
      await openAndChoose();

      network.changes.add(true);
      await settle();
      expect(state().offline, isFalse);
      expect(state().canConfirm, isTrue);

      network.changes.add(false);
      await settle();
      expect(state().offline, isTrue);
      expect(state().canConfirm, isFalse);
    });

    test('état du réseau illisible : le passager n\'est pas bloqué', () async {
      network.error = StateError('illisible');
      await openAndChoose();

      expect(state().offline, isFalse);
      expect(state().canConfirm, isTrue);
    });

    test('réseau perdu pendant l\'envoi : l\'état affiché ne bouge pas, puis le renvoi est inactif', () async {
      gateway
        ..gate = Completer<void>()
        ..answer = () => const CancelUnconfirmed(CancelDoubtCause.network);
      await openAndChoose();

      final Future<void> sending = controller().confirm();
      await settle();
      network.changes.add(false);
      await settle();
      expect(state().phase, CancelPhase.sending);
      expect(state().offline, isFalse);

      gateway.gate!.complete();
      await sending;

      expect(state().doubt, CancelDoubtCause.network);
      expect(state().offline, isTrue);
      expect(state().canConfirm, isFalse);
      await controller().confirm();
      expect(gateway.sent, hasLength(1), reason: 'aucun renvoi sans réseau');

      network.changes.add(true);
      await settle();
      expect(state().canConfirm, isTrue);
    });
  });

  group('annulation non confirmée', () {
    for (final CancelDoubtCause cause in CancelDoubtCause.values) {
      test('${cause.name} : doute gardé, raison verrouillée, renvoi à l\'identique', () async {
        gateway.answer = () => CancelUnconfirmed(cause);
        await openAndChoose();

        await controller().confirm();

        expect(state().phase, CancelPhase.choosing);
        expect(state().doubt, cause);
        expect(state().uncertain, isTrue);
        expect(state().locked, isTrue);
        expect(state().canConfirm, isTrue, reason: '« Réessayer l\'envoi »');
        // La raison ne change plus.
        controller().choose(CancelReason.other, 'Autre raison');
        expect(state().reason, CancelReason.waitTooLong);

        gateway.answer = null;
        await controller().confirm();

        expect(gateway.sent, hasLength(2));
        expect(gateway.sent[1].$3, gateway.sent[0].$3, reason: 'même clé');
        expect(gateway.sent[1].$2, gateway.sent[0].$2, reason: 'même raison');
        expect(state().phase, CancelPhase.done);
        expect(state().doubt, isNull);
      });
    }

    test('une erreur interne ne dit rien : la demande a pu partir, la clé est gardée', () async {
      gateway.error = StateError('boum');
      await openAndChoose();

      await controller().confirm();

      expect(state().doubt, CancelDoubtCause.network);
      gateway.error = null;
      await controller().confirm();
      expect(gateway.sent[1].$3, gateway.sent[0].$3);
      expect(state().phase, CancelPhase.done);
    });

    test('plusieurs échecs de suite : la cause suit la dernière réponse, la clé reste', () async {
      gateway.answer = () => const CancelUnconfirmed(CancelDoubtCause.network);
      await openAndChoose();
      await controller().confirm();

      gateway.answer = () => const CancelUnconfirmed(CancelDoubtCause.inProgress);
      await controller().confirm();
      gateway.answer = () => const CancelUnconfirmed(CancelDoubtCause.serverBusy);
      await controller().confirm();

      expect(state().doubt, CancelDoubtCause.serverBusy);
      expect(gateway.sent.map(((String, String, String) s) => s.$3).toSet(), hasLength(1));
    });

    test('le doute survit à la fermeture de l\'écran : même raison, même clé à la réouverture', () async {
      gateway.answer = () => const CancelUnconfirmed(CancelDoubtCause.network);
      await openAndChoose();
      await controller().confirm();
      tracking.readSucceeds = false;
      await controller().leave();

      controller().open(rideId);
      await settle();

      expect(state().doubt, CancelDoubtCause.network);
      expect(state().reason, CancelReason.waitTooLong);
      expect(state().reasonLabel, label);
      gateway.answer = null;
      await controller().confirm();
      expect(gateway.sent[1].$3, gateway.sent[0].$3);
      expect(gateway.sent[1].$2, label);
    });
  });

  group('refus', () {
    test('409 RIDE_NOT_CANCELLABLE : « Annulation impossible », pas de doute, clé épuisée', () async {
      gateway.answer = () => const CancelNotCancellable();
      await openAndChoose();

      await controller().confirm();

      expect(state().phase, CancelPhase.notCancellable);
      expect(state().resent, isFalse);
      expect(state().doubt, isNull);
      await controller().leave();
      // Une nouvelle ouverture est vierge, avec une autre clé au prochain envoi.
      await openAndChoose();
      gateway.answer = null;
      await controller().confirm();
      expect(gateway.sent[1].$3, isNot(gateway.sent[0].$3));
    });

    for (final CancelRefusal refusal in CancelRefusal.values) {
      test('${refusal.name} au premier envoi : refus, aucun doute, clé épuisée', () async {
        gateway.answer = () => CancelRefused(refusal);
        await openAndChoose();

        await controller().confirm();

        expect(state().phase, CancelPhase.refused);
        expect(state().refusal, refusal);
        expect(state().resent, isFalse);
        expect(state().doubt, isNull);
        expect(state().canConfirm, isFalse);
        await controller().leave();
        await openAndChoose();
        gateway.answer = null;
        await controller().confirm();
        expect(gateway.sent[1].$3, isNot(gateway.sent[0].$3));
      });
    }

    test('SessionChanged pendant l\'envoi : refus « session terminée », aucun doute', () async {
      gateway.error = const SessionChanged();
      await openAndChoose();

      await controller().confirm();

      expect(state().phase, CancelPhase.refused);
      expect(state().refusal, CancelRefusal.sessionRequired);
      expect(state().doubt, isNull);
    });

    for (final CancelRefusal refusal in CancelRefusal.values) {
      test('${refusal.name} reçu au renvoi : ne lève pas le doute, même clé ensuite', () async {
        gateway.answer = () => const CancelUnconfirmed(CancelDoubtCause.network);
        await openAndChoose();
        await controller().confirm();

        gateway.answer = () => CancelRefused(refusal);
        await controller().confirm();

        expect(state().phase, CancelPhase.refused);
        expect(state().refusal, refusal);
        expect(state().resent, isTrue);
        // Sans relecture réussie, le doute reste.
        tracking.readSucceeds = false;
        await controller().leave();
        controller().open(rideId);
        await settle();
        expect(state().doubt, CancelDoubtCause.network);
        expect(state().phase, CancelPhase.choosing);
        gateway.answer = null;
        await controller().confirm();
        expect(gateway.sent.map(((String, String, String) s) => s.$3).toSet(), hasLength(1));
        expect(state().phase, CancelPhase.done);
      });
    }

    test('409 reçu au renvoi : ne lève pas le doute non plus', () async {
      gateway.answer = () => const CancelUnconfirmed(CancelDoubtCause.serverBusy);
      await openAndChoose();
      await controller().confirm();

      gateway.answer = () => const CancelNotCancellable();
      await controller().confirm();

      expect(state().phase, CancelPhase.notCancellable);
      expect(state().resent, isTrue);
      tracking.readSucceeds = false;
      await controller().leave();
      controller().open(rideId);
      await settle();
      expect(state().doubt, CancelDoubtCause.serverBusy);
    });

    test('401 au renvoi : la session expire, le doute du même compte est gardé', () async {
      gateway.answer = () => const CancelUnconfirmed(CancelDoubtCause.network);
      await openAndChoose();
      await controller().confirm();

      // Le `401` d'un renvoi termine la session avant que le refus arrive.
      gateway.answer = () {
        session.endsSession = true;
        unawaited(session.endBecause(SessionEndReason.unauthorized));
        return const CancelRefused(CancelRefusal.sessionRequired);
      };
      await controller().confirm();
      await settle();

      expect(state().phase, CancelPhase.refused);
      expect(state().refusal, CancelRefusal.sessionRequired);
      expect(state().resent, isTrue);

      tracking.readSucceeds = false;
      await controller().leave();
      // Reconnexion du même compte : le doute est là.
      session.openSession(userId: 'u-1');
      await settle();
      controller().open(rideId);
      await settle();
      expect(state().doubt, CancelDoubtCause.network);
      gateway.answer = null;
      await controller().confirm();
      expect(gateway.sent.map(((String, String, String) s) => s.$3).toSet(), hasLength(1));
    });
  });

  group('levée du doute', () {
    Future<void> doubtOpen() async {
      gateway.answer = () => const CancelUnconfirmed(CancelDoubtCause.network);
      await openAndChoose();
      await controller().confirm();
      gateway.answer = null;
    }

    test('« Retour au suivi » avec une relecture réussie : le doute est levé', () async {
      await doubtOpen();

      await controller().leave();

      expect(tracking.calls, <String>['reload']);
      controller().open(rideId);
      await settle();
      expect(state().doubt, isNull);
      expect(state().reason, isNull);
      await controller().confirm();
      expect(gateway.sent, hasLength(1), reason: 'raison vide : rien ne part');
      controller().choose(CancelReason.waitTooLong, label);
      await controller().confirm();
      expect(gateway.sent[1].$3, isNot(gateway.sent[0].$3), reason: 'autre clé');
    });

    test('« Retour au suivi » sans relecture réussie : le doute est gardé', () async {
      await doubtOpen();
      tracking.readSucceeds = false;

      await controller().leave();

      controller().open(rideId);
      await settle();
      expect(state().doubt, CancelDoubtCause.network);
      expect(state().reason, CancelReason.waitTooLong);
      await controller().confirm();
      expect(gateway.sent[1].$3, gateway.sent[0].$3);
    });

    test('puis une relecture réussie lève le doute gardé', () async {
      await doubtOpen();
      tracking.readSucceeds = false;
      await controller().leave();
      controller().open(rideId);
      await settle();
      expect(state().doubt, isNotNull);

      tracking.readSucceeds = true;
      await controller().leave();

      controller().open(rideId);
      await settle();
      expect(state().doubt, isNull);
    });

    test('la relecture d\'une autre course ne lève rien', () async {
      await doubtOpen();
      tracking.setRide(trackedRide(id: otherRide));

      await controller().leave();

      tracking.setRide(trackedRide());
      controller().open(rideId);
      await settle();
      expect(state().doubt, CancelDoubtCause.network);
    });

    test('la fin de la course lève le doute', () async {
      for (final String status in <String>['TERMINEE', 'PAYEE', 'ANNULEE']) {
        gateway.sent.clear();
        tracking.setRide(trackedRide());
        await doubtOpen();
        tracking.readSucceeds = false;
        await controller().leave();

        tracking.setRide(trackedRide(status: status, revision: 8));

        controller().open(rideId);
        await settle();
        expect(state().doubt, isNull, reason: status);
        expect(state().reason, isNull, reason: status);
      }
    });

    test('la fin d\'une autre course ne lève rien', () async {
      await doubtOpen();
      tracking.readSucceeds = false;
      await controller().leave();

      tracking.setRide(trackedRide(status: 'ANNULEE', id: otherRide, revision: 8));

      controller().open(rideId);
      await settle();
      expect(state().doubt, CancelDoubtCause.network);
    });

    test('« Retour au suivi » sans doute ni refus : rien n\'est relu', () async {
      await openAndChoose();

      await controller().leave();

      expect(tracking.calls, isEmpty);
      expect(gateway.sent, isEmpty);
    });

    test('« Retour au suivi » après un refus : la course est relue', () async {
      gateway.answer = () => const CancelNotCancellable();
      await openAndChoose();
      await controller().confirm();

      await controller().leave();

      expect(tracking.calls, <String>['reload']);
    });

    test('fermé pendant l\'envoi (le bouton est inactif, la course a fini) : pas de relecture, parcours libéré', () async {
      gateway.gate = Completer<void>();
      await openAndChoose();
      final Future<void> sending = controller().confirm();
      await settle();

      await controller().leave();

      expect(tracking.calls, isEmpty);
      expect(controller().isOpen, isFalse);
      gateway.gate!.complete();
      await sending;
    });
  });

  group('une course, un compte', () {
    Future<void> doubtOpen() async {
      gateway.answer = () => const CancelUnconfirmed(CancelDoubtCause.network);
      await openAndChoose();
      await controller().confirm();
      gateway.answer = null;
      tracking.readSucceeds = false;
      await controller().leave();
    }

    test('le doute est propre à une course : une autre course s\'ouvre à neuf', () async {
      await doubtOpen();

      controller().open(otherRide);
      await settle();

      expect(state().rideId, otherRide);
      expect(state().doubt, isNull);
      expect(state().reason, isNull);
      // Et l'ancien doute est oublié, même en revenant à la première course.
      await controller().leave();
      controller().open(rideId);
      await settle();
      expect(state().doubt, isNull);
    });

    test('un autre compte se connecte : rien de l\'ancien ne reste', () async {
      await doubtOpen();

      session.openSession(userId: 'u-2');
      await settle();
      controller().open(rideId);
      await settle();

      expect(state().doubt, isNull);
      expect(state().reason, isNull);
      controller().choose(CancelReason.waitTooLong, label);
      await controller().confirm();
      expect(gateway.sent[1].$3, isNot(gateway.sent[0].$3));
    });

    test('changement de compte pendant l\'écran ouvert : l\'état est vidé', () async {
      await openAndChoose();

      session.openSession(userId: 'u-2');
      await settle();

      expect(state().rideId, isNull);
      expect(state().reason, isNull);
      expect(controller().isOpen, isFalse);
    });

    test('session expirée puis un autre compte : rien de l\'ancien ne reste', () async {
      await doubtOpen();

      session.endsSession = true;
      await session.endBecause(SessionEndReason.unauthorized);
      await settle();
      session.openSession(userId: 'u-2');
      await settle();
      controller().open(rideId);
      await settle();

      expect(state().doubt, isNull);
    });

    test('session expirée puis le même compte : le doute est gardé', () async {
      await doubtOpen();

      session.endsSession = true;
      await session.endBecause(SessionEndReason.unauthorized);
      await settle();
      session.openSession(userId: 'u-1');
      await settle();
      controller().open(rideId);
      await settle();

      expect(state().doubt, CancelDoubtCause.network);
    });

    test('déconnexion volontaire : le doute est oublié', () async {
      await doubtOpen();

      session.closeSession();
      await settle();
      session.openSession(userId: 'u-1');
      await settle();
      controller().open(rideId);
      await settle();

      expect(state().doubt, isNull);
      expect(state().reason, isNull);
    });

    test('fin de session avec l\'écran ouvert : état vidé', () async {
      await openAndChoose();

      session.closeSession();
      await settle();

      expect(state().rideId, isNull);
    });
  });

  group('réponse tardive', () {
    test('réponse arrivée après un changement de compte : ignorée', () async {
      gateway
        ..gate = Completer<void>()
        ..answer = () => const CancelUnconfirmed(CancelDoubtCause.network);
      await openAndChoose();
      final Future<void> sending = controller().confirm();
      await settle();

      session.openSession(userId: 'u-2');
      await settle();
      gateway.gate!.complete();
      await sending;

      expect(state().rideId, isNull);
      expect(state().doubt, isNull);
      controller().open(rideId);
      await settle();
      expect(state().doubt, isNull, reason: 'le doute n\'est pas passé au compte suivant');
      expect(tracking.calls, isEmpty);
    });

    test('réponse « annulée » arrivée après une déconnexion : ni état ni suivi touchés', () async {
      gateway.gate = Completer<void>();
      await openAndChoose();
      final Future<void> sending = controller().confirm();
      await settle();

      session.closeSession();
      await settle();
      gateway.gate!.complete();
      await sending;

      expect(state().phase, CancelPhase.choosing);
      expect(state().rideId, isNull);
      expect(tracking.calls, isEmpty);
    });

    test('réponse d\'une autre course arrivée après l\'ouverture d\'une autre : l\'écran n\'est pas touché, le doute est gardé', () async {
      gateway
        ..gate = Completer<void>()
        ..answer = () => const CancelUnconfirmed(CancelDoubtCause.network);
      await openAndChoose();
      final Future<void> sending = controller().confirm();
      await settle();

      controller().open(otherRide);
      await settle();
      gateway.gate!.complete();
      await sending;

      expect(state().rideId, otherRide);
      expect(state().doubt, isNull);
      expect(state().phase, CancelPhase.choosing);
      // La demande de la première course est partie : son doute est gardé pour elle.
      await controller().leave();
      controller().open(rideId);
      await settle();
      expect(state().doubt, CancelDoubtCause.network);
      expect(state().reason, CancelReason.waitTooLong);
    });
  });

    test('réponse « annulée » tardive d\'une autre course : le doute gardé de la course suivie reste', () async {
      bool firstAnswered = false;
      final Completer<void> firstGate = Completer<void>();
      gateway
        ..gate = firstGate
        ..answer = () => firstAnswered
            ? const CancelDone(null)
            : const CancelUnconfirmed(CancelDoubtCause.network);
      await openAndChoose();
      final int screen = controller().token;
      final Future<void> first = controller().confirm();
      await settle();
      await controller().leave(screen);

      // Seconde course : sa demande part sans réponse, le doute est gardé pour elle.
      gateway.gate = null;
      tracking.setRide(trackedRide(id: otherRide));
      await openAndChoose(ride: otherRide, text: otherLabel);
      await controller().confirm();
      expect(state().doubt, CancelDoubtCause.network);

      // La réponse « annulée » de la première course arrive enfin : le doute de la
      // seconde course n'est pas effacé.
      firstAnswered = true;
      firstGate.complete();
      await first;
      expect(state().rideId, otherRide);
      expect(state().doubt, CancelDoubtCause.network);
      // Sans relecture réussie au retour, le doute reste gardé.
      tracking.readSucceeds = false;
      await controller().leave();
      controller().open(otherRide);
      await settle();
      expect(state().doubt, CancelDoubtCause.network);
      expect(state().reasonLabel, otherLabel);
      final String key = gateway.sent.last.$3;
      await controller().confirm();
      expect(gateway.sent.last.$3, key, reason: 'renvoi à l\'identique, même clé');
    });

  group('fermeture, réouverture et compte (revues)', () {
    test('écran fermé pendant l\'envoi : le parcours est libéré, la course suivante s\'ouvre', () async {
      gateway.gate = Completer<void>();
      await openAndChoose();
      final int screen = controller().token;
      final Future<void> sending = controller().confirm();
      await settle();
      expect(state().phase, CancelPhase.sending);

      // Le direct annonce ANNULEE avant la réponse HTTP : l'écran se ferme.
      tracking.setRide(trackedRide(status: 'ANNULEE', revision: 9));
      await controller().leave(screen);

      expect(controller().isOpen, isFalse);
      controller().open(otherRide);
      await settle();
      expect(controller().isOpen, isTrue);
      expect(state().rideId, otherRide);
      expect(state().phase, CancelPhase.choosing);
      // La réponse tardive ne touche pas l'écran de l'autre ouverture ; la course est
      // finie : aucun doute n'est gardé.
      gateway.answer = () => const CancelUnconfirmed(CancelDoubtCause.network);
      gateway.gate!.complete();
      await sending;
      expect(state().rideId, otherRide);
      expect(state().phase, CancelPhase.choosing);
      expect(state().doubt, isNull);
      await controller().leave();
      controller().open(rideId);
      await settle();
      expect(state().doubt, isNull);
    });

    test('écran fermé pendant l\'envoi, course non finie : la réponse tardive garde le doute', () async {
      gateway
        ..gate = Completer<void>()
        ..answer = () => const CancelUnconfirmed(CancelDoubtCause.network);
      await openAndChoose();
      final int screen = controller().token;
      final Future<void> sending = controller().confirm();
      await settle();
      await controller().leave(screen);

      gateway.gate!.complete();
      await sending;

      expect(controller().isOpen, isFalse);
      controller().open(rideId);
      await settle();
      expect(state().doubt, CancelDoubtCause.network);
      expect(state().reason, CancelReason.waitTooLong);
    });

    test('même course rouverte pendant l\'envoi : la réponse tardive met l\'état à jour du doute', () async {
      gateway
        ..gate = Completer<void>()
        ..answer = () => const CancelUnconfirmed(CancelDoubtCause.network);
      await openAndChoose();
      final int first = controller().token;
      final Future<void> sending = controller().confirm();
      await settle();
      await controller().leave(first);
      controller().open(rideId);
      await settle();
      expect(state().doubt, isNull);

      gateway.gate!.complete();
      await sending;

      // L'état affiché et le doute gardé ne divergent pas : le renvoi part à l'identique.
      expect(state().doubt, CancelDoubtCause.network);
      expect(state().reason, CancelReason.waitTooLong);
      gateway
        ..gate = null
        ..answer = () => const CancelRefused(CancelRefusal.notFound);
      await controller().confirm();
      expect(gateway.sent, hasLength(2));
      expect(gateway.sent[1].$3, gateway.sent[0].$3);
      expect(state().resent, isTrue);
    });

    test('réouverture pendant la relecture du retour : le doute et la clé restent', () async {
      gateway.answer = () => const CancelUnconfirmed(CancelDoubtCause.network);
      await openAndChoose();
      await controller().confirm();
      tracking.reloadGate = Completer<void>();
      final int screen = controller().token;
      final Future<void> leaving = controller().leave(screen);
      await settle();

      controller().open(rideId);
      await settle();
      tracking.reloadGate!.complete();
      await leaving;

      expect(state().doubt, CancelDoubtCause.network);
      gateway.answer = () => const CancelRefused(CancelRefusal.notFound);
      await controller().confirm();
      expect(gateway.sent, hasLength(2));
      expect(gateway.sent[1].$3, gateway.sent[0].$3, reason: 'même clé');
      expect(state().resent, isTrue);
    });

    test('fermeture tardive d\'un ancien écran : la nouvelle ouverture reste ouverte', () async {
      controller().open(rideId);
      await settle();
      final int oldScreen = controller().token;
      await controller().leave(oldScreen);
      controller().open(rideId);
      await settle();
      final int newScreen = controller().token;
      expect(newScreen, isNot(oldScreen));

      await controller().leave(oldScreen);

      expect(controller().isOpen, isTrue);
      expect(state().rideId, rideId);
      await controller().leave(newScreen);
      expect(controller().isOpen, isFalse);
    });

    // Pas de `container.listen` sur le contrôleur : l'écoute de la session est en pause
    // quand l'écran est fermé (Riverpod 3).
    final FakeTracking closedTracking = FakeTracking(trackedRide());
    ProviderContainer closedContainer(FakeSession fake) => cancelContainer(
      gateway,
      network: FakeNetworkStatus(),
      session: fake,
      tracking: closedTracking,
    );

    test('autre compte écran fermé : l\'ouverture suivante repart à neuf', () async {
      final FakeSession fake = FakeSession(signedInSession());
      final ProviderContainer closed = closedContainer(fake);
      CancelController c() => closed.read(cancelControllerProvider.notifier);
      gateway.answer = () => const CancelUnconfirmed(CancelDoubtCause.network);
      c().open(rideId);
      await settle();
      c().choose(CancelReason.waitTooLong, label);
      await c().confirm();
      closedTracking.readSucceeds = false;
      await c().leave(c().token);

      fake.openSession(userId: 'u-2');
      c().open(rideId);
      await settle();

      expect(closed.read(cancelControllerProvider).doubt, isNull);
      expect(closed.read(cancelControllerProvider).reason, isNull);
      c().choose(CancelReason.waitTooLong, label);
      gateway.answer = null;
      await c().confirm();
      expect(gateway.sent, hasLength(2));
      expect(gateway.sent[1].$3, isNot(gateway.sent[0].$3), reason: 'clé neuve pour le nouveau compte');
    });

    test('autre compte entre le choix et l\'envoi : rien ne part', () async {
      final FakeSession fake = FakeSession(signedInSession());
      final ProviderContainer closed = closedContainer(fake);
      CancelController c() => closed.read(cancelControllerProvider.notifier);
      c().open(rideId);
      await settle();
      c().choose(CancelReason.waitTooLong, label);

      fake.openSession(userId: 'u-2');
      await c().confirm();

      expect(gateway.sent, isEmpty);
      expect(closed.read(cancelControllerProvider).rideId, isNull);
    });
  });

  group('rien d\'écrit', () {
    test('l\'état n\'écrit pas la raison', () async {
      await openAndChoose(text: otherLabel);

      expect(state().toString(), isNot(contains(otherLabel)));
      expect(state().toString(), isNot(contains(rideId)));
    });

    test('aucun journal pendant tout le parcours', () async {
      final List<String> logs = <String>[];
      await runZoned(
        () async {
          for (final CancelResult outcome in <CancelResult>[
            const CancelUnconfirmed(CancelDoubtCause.network),
            const CancelRefused(CancelRefusal.sessionRequired),
            const CancelNotCancellable(),
            const CancelDone(null),
          ]) {
            gateway.answer = () => outcome;
            await openAndChoose(text: otherLabel);
            await controller().confirm();
            await controller().leave();
          }
        },
        zoneSpecification: ZoneSpecification(
          print: (Zone self, ZoneDelegate parent, Zone zone, String line) => logs.add(line),
        ),
      );

      expect(logs, isEmpty);
    });
  });
}
