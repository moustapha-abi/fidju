import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:passager/features/rating/rate_controller.dart';
import 'package:passager/features/rating/rate_gateway.dart';
import 'package:passager/features/rating/rate_models.dart';
import 'package:passager/features/rating/rate_state.dart';

import 'rate_fakes.dart';

/// Contrôleur de la note : états, clé d'idempotence, doute gardé et renvoi, réseau, compte,
/// réponse tardive. Aucun widget. Les notes et commentaires des essais sont fictifs.
void main() {
  const String otherRide = '11111111-2222-4333-8444-555555555555';

  late FakeRateGateway gateway;
  late FakeNetworkStatus network;
  late FakeSession session;
  late FakeTracking tracking;
  late ProviderContainer container;

  setUp(() {
    gateway = FakeRateGateway();
    network = FakeNetworkStatus();
    session = FakeSession(signedInSession());
    tracking = FakeTracking(trackedRide(status: 'PAYEE'));
    container = rateContainer(gateway, network: network, session: session, tracking: tracking);
    // Le fournisseur est libéré sans écouteur : l'écran l'écoute, le test aussi.
    container.listen(rateRideProvider, (RateState? _, RateState _) {});
  });

  RateRideController controller() => container.read(rateRideProvider.notifier);
  RateState state() => container.read(rateRideProvider);

  /// Laisse passer les microtâches : lecture du réseau, session.
  Future<void> settle() async {
    await Future<void>.delayed(Duration.zero);
    await Future<void>.delayed(Duration.zero);
  }

  /// Course payée suivie, session chargée : prêt à noter.
  Future<void> ready() => settle();

  group('ouverture', () {
    test('course payée : aucune étoile, rien ne part, le bouton est inactif', () async {
      await ready();

      expect(state().rideId, rideId);
      expect(state().score, isNull);
      expect(state().phase, RatePhase.editing);
      expect(state().canSend, isFalse);
      await controller().send();
      expect(gateway.sent, isEmpty);
    });

    test('une course qui n\'est pas payée n\'ouvre pas la note', () async {
      for (final String status in <String>['TERMINEE', 'ACCEPTEE', 'ANNULEE']) {
        tracking.setRide(trackedRide(status: status));
        await settle();

        expect(state().rideId, isNull, reason: status);
        await controller().send();
        expect(gateway.sent, isEmpty, reason: status);
      }
    });

    test('aucune course suivie : rien à noter', () async {
      tracking.setRide(null);
      await settle();

      expect(state().rideId, isNull);
      controller().setScore(5);
      expect(state().score, isNull);
    });
  });

  group('saisie', () {
    test('1 à 5 étoiles ; 0, 6 et négatif sont ignorés ; on peut changer d\'avis', () async {
      await ready();

      for (final int bad in <int>[0, 6, -1]) {
        controller().setScore(bad);
        expect(state().score, isNull, reason: '$bad');
      }
      controller().setScore(2);
      controller().setScore(5);

      expect(state().score, 5);
      expect(state().canSend, isTrue);
    });

    test('un commentaire sans étoile ne part pas', () async {
      await ready();
      controller().setComment('Course rapide.');

      await controller().send();

      expect(gateway.sent, isEmpty);
      expect(state().canSend, isFalse);
    });

    test('commentaire vide ou blanc : omis de l\'envoi', () async {
      for (final String blank in <String>['', '   ', '\n\t ', '\u00a0']) {
        final FakeRateGateway own = FakeRateGateway();
        final ProviderContainer c = rateContainer(own, network: network);
        c.listen(rateRideProvider, (RateState? _, RateState _) {});
        await settle();
        final RateRideController own1 = c.read(rateRideProvider.notifier);
        own1.setScore(3);
        own1.setComment(blank);

        await own1.send();

        expect(own.sent, hasLength(1), reason: 'blanc : ${blank.runes.toList()}');
        expect(own.sent.single.comment, isNull);
      }
    });

    test('commentaire non blanc : envoyé tel que saisi', () async {
      await ready();
      controller().setScore(4);
      controller().setComment('  Course rapide, merci.  ');

      await controller().send();

      expect(gateway.sent.single.comment, '  Course rapide, merci.  ');
      expect(gateway.sent.single.score, 4);
      expect(gateway.sent.single.rideId, rideId);
      expect(IdempotencyKey.isValid(gateway.sent.single.key), isTrue);
      expect(state().phase, RatePhase.saved);
    });

    test('1 000 caractères au plus, comptés en points de code comme le cœur', () async {
      await ready();

      controller().setComment('a' * 1005);
      expect(rateCommentLength(state().comment), 1000);

      controller().setComment('é' * 1000);
      expect(rateCommentLength(state().comment), 1000);

      // Un émoji est un point de code (deux unités UTF-16) : il compte pour un.
      controller().setComment('\u{1F600}' * 1001);
      expect(rateCommentLength(state().comment), 1000);
      expect(state().comment.runes.every((int r) => r == 0x1F600), isTrue);
    });

    test('rateCommentToSend : blanc omis, sinon tel quel', () {
      expect(rateCommentToSend(''), isNull);
      expect(rateCommentToSend('  \n '), isNull);
      expect(rateCommentToSend(' a '), ' a ');
    });
  });

  group('envoi et clé d\'idempotence', () {
    test('201 : enregistrée, clé valide, aucun doute', () async {
      await ready();
      controller().setScore(5);

      await controller().send();

      expect(gateway.sent, hasLength(1));
      expect(state().phase, RatePhase.saved);
      expect(state().doubt, isNull);
      expect(state().canSend, isFalse);
      expect(state().canGoBack, isTrue);
    });

    test('la clé est créée à la première tentative, pas avant', () async {
      await ready();
      controller().setScore(5);
      expect(gateway.sent, isEmpty);

      await controller().send();

      expect(gateway.sent.single.key, isNotEmpty);
    });

    test('double toucher pendant l\'envoi : un seul envoi, note et commentaire figés', () async {
      gateway.gate = Completer<void>();
      await ready();
      controller().setScore(4);
      controller().setComment('Bien.');

      final Future<void> sending = controller().send();
      await settle();
      await controller().send();
      controller().setScore(1);
      controller().setComment('Autre chose.');

      expect(state().phase, RatePhase.sending);
      expect(state().canSend, isFalse);
      expect(state().canGoBack, isFalse);
      expect(state().canEdit, isFalse);
      expect(gateway.sent, hasLength(1));
      expect(state().score, 4);
      expect(state().comment, 'Bien.');

      gateway.gate!.complete();
      await sending;
      expect(state().phase, RatePhase.saved);
      expect(gateway.sent, hasLength(1));
    });

    test('réponse non confirmée : doute, tout est verrouillé, même clé et même contenu au renvoi', () async {
      gateway.answer = () => const RateUnconfirmed(RateDoubtCause.network);
      await ready();
      controller().setScore(3);
      controller().setComment('Un peu long.');

      await controller().send();

      expect(state().phase, RatePhase.editing);
      expect(state().doubt, RateDoubtCause.network);
      expect(state().uncertain, isTrue);
      expect(state().locked, isTrue);
      expect(state().canEdit, isFalse);
      controller().setScore(5);
      controller().setComment('Modifié.');
      expect(state().score, 3);
      expect(state().comment, 'Un peu long.');
      expect(state().canSend, isTrue);

      // Seconde tentative sans réponse, puis troisième qui aboutit : une seule clé.
      gateway.answer = () => const RateUnconfirmed(RateDoubtCause.serverBusy);
      await controller().send();
      expect(state().doubt, RateDoubtCause.serverBusy);
      gateway.answer = () => const RateUnconfirmed(RateDoubtCause.inProgress);
      await controller().send();
      expect(state().doubt, RateDoubtCause.inProgress);
      gateway.answer = null;
      await controller().send();

      expect(gateway.sent, hasLength(4));
      expect(gateway.sent.map((SentRating s) => s.key).toSet(), hasLength(1));
      expect(gateway.sent.map((SentRating s) => s.score).toSet(), <int>{3});
      expect(gateway.sent.map((SentRating s) => s.comment).toSet(), <String?>{'Un peu long.'});
      expect(state().phase, RatePhase.saved);
      expect(state().doubt, isNull);
    });

    test('une erreur interne ne dit rien de faux : note non confirmée, clé gardée', () async {
      gateway.error = StateError('panne');
      await ready();
      controller().setScore(2);

      await controller().send();

      expect(state().doubt, RateDoubtCause.network);
      expect(state().phase, RatePhase.editing);
      gateway.error = null;
      await controller().send();
      expect(gateway.sent, hasLength(2));
      expect(gateway.sent.first.key, gateway.sent.last.key);
      expect(state().phase, RatePhase.saved);
    });

    test('un refus au premier envoi : refus, pas de renvoi, rien d\'incertain', () async {
      for (final RateRefusal refusal in RateRefusal.values) {
        final FakeRateGateway own = FakeRateGateway()..answer = () => RateRefused(refusal);
        final ProviderContainer c = rateContainer(own, network: network);
        final ProviderSubscription<RateState> screen = c.listen(
          rateRideProvider,
          (RateState? _, RateState _) {},
        );
        await settle();
        final RateRideController own1 = c.read(rateRideProvider.notifier);
        own1.setScore(4);

        await own1.send();

        expect(screen.read().phase, RatePhase.refused, reason: refusal.name);
        expect(screen.read().refusal, refusal);
        expect(screen.read().resent, isFalse);
        expect(screen.read().doubt, isNull);
        expect(screen.read().canSend, isFalse);
        await own1.send();
        expect(own.sent, hasLength(1), reason: refusal.name);
      }
    });

    test('un refus reçu au renvoi le dit : le premier envoi a pu aboutir', () async {
      gateway.answer = () => const RateUnconfirmed(RateDoubtCause.network);
      await ready();
      controller().setScore(4);
      await controller().send();

      gateway.answer = () => const RateRefused(RateRefusal.notFound);
      await controller().send();

      expect(state().phase, RatePhase.refused);
      expect(state().refusal, RateRefusal.notFound);
      expect(state().resent, isTrue);
      expect(gateway.sent, hasLength(2));
      expect(gateway.sent.first.key, gateway.sent.last.key);
    });

    test('409 « déjà notée » au renvoi : refus, jamais « enregistrée »', () async {
      gateway.answer = () => const RateUnconfirmed(RateDoubtCause.inProgress);
      await ready();
      controller().setScore(4);
      await controller().send();

      gateway.answer = () => const RateRefused(RateRefusal.alreadyRated);
      await controller().send();

      expect(state().phase, RatePhase.refused);
      expect(state().refusal, RateRefusal.alreadyRated);
      expect(state().phase, isNot(RatePhase.saved));
    });

    test('la session change pendant l\'appel : refus « session », clé jamais rejouée', () async {
      gateway.error = const SessionChanged();
      await ready();
      controller().setScore(4);

      await controller().send();

      expect(state().phase, RatePhase.refused);
      expect(state().refusal, RateRefusal.sessionRequired);
      expect(gateway.sent, hasLength(1));
    });
  });

  group('réseau', () {
    test('sans réseau : bouton inactif, rien ne part, étoiles et texte restent', () async {
      network.online = false;
      // Le réseau est lu à l'ouverture de l'écran : le contrôleur est rouvert hors réseau.
      container.invalidate(rateRideProvider);
      await ready();

      controller().setScore(4);
      controller().setComment('Merci.');

      expect(state().offline, isTrue);
      expect(state().canSend, isFalse);
      await controller().send();
      expect(gateway.sent, isEmpty);
      expect(state().score, 4);
      expect(state().comment, 'Merci.');
    });

    test('le réseau revient : le bouton redevient actif avec la même note', () async {
      network.online = false;
      // Le réseau est lu à l'ouverture de l'écran : le contrôleur est rouvert hors réseau.
      container.invalidate(rateRideProvider);
      await ready();
      controller().setScore(4);
      expect(state().canSend, isFalse);

      network.changes.add(true);
      await settle();

      expect(state().offline, isFalse);
      expect(state().canSend, isTrue);
      await controller().send();
      expect(gateway.sent, hasLength(1));
      expect(gateway.sent.single.score, 4);
    });

    test('le réseau tombe après la saisie : le bouton se verrouille, la note reste', () async {
      await ready();
      controller().setScore(4);

      network.changes.add(false);
      await settle();

      expect(state().canSend, isFalse);
      expect(state().score, 4);
    });

    test('état du réseau illisible : le passager n\'est pas bloqué', () async {
      network.error = StateError('illisible');
      tracking.setRide(trackedRide(status: 'PAYEE', id: otherRide));
      await settle();
      controller().setScore(4);

      expect(state().offline, isFalse);
      expect(state().canSend, isTrue);
    });

    test('le réseau tombe pendant l\'envoi : appliqué à la fin, la réponse l\'emporte', () async {
      gateway.gate = Completer<void>();
      await ready();
      controller().setScore(4);

      final Future<void> sending = controller().send();
      await settle();
      network.changes.add(false);
      await settle();
      expect(state().offline, isFalse);

      gateway.gate!.complete();
      await sending;

      // 201 reçu : la note est enregistrée, quel que soit l'état du réseau.
      expect(state().phase, RatePhase.saved);
    });

    test('note non confirmée puis sans réseau : renvoi inactif jusqu\'au retour du réseau', () async {
      gateway.answer = () => const RateUnconfirmed(RateDoubtCause.network);
      await ready();
      controller().setScore(4);
      await controller().send();

      network.changes.add(false);
      await settle();
      expect(state().uncertain, isTrue);
      expect(state().canSend, isFalse);
      await controller().send();
      expect(gateway.sent, hasLength(1));

      network.changes.add(true);
      await settle();
      gateway.answer = null;
      await controller().send();
      expect(gateway.sent, hasLength(2));
      expect(gateway.sent.first.key, gateway.sent.last.key);
    });
  });

  group('course, compte et réponse tardive', () {
    test('une autre course payée repart à neuf : autre note, autre clé', () async {
      gateway.answer = () => const RateUnconfirmed(RateDoubtCause.network);
      await ready();
      controller().setScore(4);
      controller().setComment('Pour la première course.');
      await controller().send();
      final String firstKey = gateway.sent.single.key;

      tracking.setRide(trackedRide(status: 'PAYEE', id: otherRide));
      await settle();

      expect(state().rideId, otherRide);
      expect(state().score, isNull);
      expect(state().comment, isEmpty);
      expect(state().doubt, isNull);
      controller().setScore(2);
      gateway.answer = null;
      await controller().send();
      expect(gateway.sent.last.rideId, otherRide);
      expect(gateway.sent.last.key, isNot(firstKey));
      expect(gateway.sent.last.comment, isNull);
    });

    test('réponse tardive : jamais appliquée à une autre course', () async {
      gateway.gate = Completer<void>();
      await ready();
      controller().setScore(5);
      final Future<void> sending = controller().send();
      await settle();

      tracking.setRide(trackedRide(status: 'PAYEE', id: otherRide));
      await settle();
      expect(state().rideId, otherRide);
      gateway.gate!.complete();
      await sending;

      expect(state().rideId, otherRide);
      expect(state().phase, RatePhase.editing);
      expect(state().score, isNull);
      expect(state().doubt, isNull);
    });

    test('réponse tardive : jamais appliquée à une autre session', () async {
      gateway.gate = Completer<void>();
      gateway.answer = () => const RateUnconfirmed(RateDoubtCause.network);
      await ready();
      controller().setScore(5);
      controller().setComment('Commentaire.');
      final Future<void> sending = controller().send();
      await settle();

      session.openSession(userId: 'u-2');
      await settle();
      expect(state().score, isNull);
      expect(state().comment, isEmpty);
      gateway.gate!.complete();
      await sending;

      // Ni doute, ni clé, ni note de l'ancienne session.
      expect(state().phase, RatePhase.editing);
      expect(state().doubt, isNull);
      expect(state().score, isNull);
    });

    test('réponse reçue juste après la connexion d\'un autre compte : état neuf', () async {
      session.endsSession = true;
      gateway.gate = Completer<void>();
      gateway.answer = () => const RateRefused(RateRefusal.notFound);
      await ready();
      controller().setScore(5);
      controller().setComment('Commentaire.');
      final Future<void> sending = controller().send();
      await settle();
      await session.endBecause(SessionEndReason.unauthorized);
      await settle();
      expect(state().phase, RatePhase.refused);

      // La réponse arrive avant la reconstruction du contrôleur.
      session.openSession(userId: 'u-2');
      gateway.gate!.complete();
      await sending;
      await settle();

      expect(state().phase, RatePhase.editing);
      expect(state().refusal, isNull);
      expect(state().score, isNull);
      expect(state().comment, isEmpty);
    });

    test('session fermée : la note et la clé sont oubliées', () async {
      gateway.answer = () => const RateUnconfirmed(RateDoubtCause.network);
      await ready();
      controller().setScore(5);
      await controller().send();
      expect(state().uncertain, isTrue);

      session.closeSession();
      await settle();

      expect(state().score, isNull);
      expect(state().doubt, isNull);
      expect(state().canSend, isFalse);
    });

    test('même compte qui se reconnecte : jamais la clé d\'avant', () async {
      gateway.answer = () => const RateUnconfirmed(RateDoubtCause.network);
      await ready();
      controller().setScore(5);
      await controller().send();
      final String firstKey = gateway.sent.single.key;

      session.closeSession();
      await settle();
      session.openSession();
      await settle();
      controller().setScore(5);
      gateway.answer = null;
      await controller().send();

      expect(gateway.sent.last.key, isNot(firstKey));
    });

    test('écran fermé pendant l\'envoi : réponse écartée sans erreur, rien ne reste', () async {
      gateway.gate = Completer<void>();
      final ProviderContainer c = rateContainer(gateway, network: network);
      final ProviderSubscription<RateState> screen = c.listen(
        rateRideProvider,
        (RateState? _, RateState _) {},
      );
      await settle();
      c.read(rateRideProvider.notifier).setScore(5);
      c.read(rateRideProvider.notifier).setComment('Fictif.');
      final Future<void> sending = c.read(rateRideProvider.notifier).send();
      await settle();

      screen.close();
      await settle();
      gateway.gate!.complete();
      await sending;

      // Rouvert : état neuf, aucune note, aucun commentaire, aucun doute.
      final ProviderSubscription<RateState> reopened = c.listen(
        rateRideProvider,
        (RateState? _, RateState _) {},
      );
      await settle();
      expect(reopened.read().rideId, rideId);
      expect(reopened.read().score, isNull);
      expect(reopened.read().comment, isEmpty);
      expect(reopened.read().doubt, isNull);
      expect(reopened.read().phase, RatePhase.editing);
    });
  });

  group('fin de session', () {
    test('pendant l\'envoi : variante prudente, puis précisée par le refus de cet envoi', () async {
      gateway.gate = Completer<void>();
      gateway.answer = () => const RateRefused(RateRefusal.sessionRequired);
      session.endsSession = true;
      await ready();
      controller().setScore(4);
      controller().setComment('Fictif.');
      final Future<void> sending = controller().send();
      await settle();

      await session.endBecause(SessionEndReason.unauthorized);
      tracking.setRide(null);
      await settle();

      expect(state().rideId, rideId);
      expect(state().phase, RatePhase.refused);
      expect(state().refusal, RateRefusal.sessionRequired);
      // Le refus de CET envoi n'est pas encore reçu : rien n'est affirmé.
      expect(state().resent, isTrue);
      expect(state().score, isNull);
      expect(state().comment, isEmpty);
      expect(state().canSend, isFalse);

      gateway.gate!.complete();
      await sending;
      expect(state().phase, RatePhase.refused);
      expect(state().refusal, RateRefusal.sessionRequired);
      expect(state().resent, isFalse);
      expect(state().score, isNull);
    });

    test('pendant l\'envoi, le cœur répond ensuite 201 : jamais « enregistrée », variante prudente', () async {
      gateway.gate = Completer<void>();
      session.endsSession = true;
      await ready();
      controller().setScore(4);
      final Future<void> sending = controller().send();
      await settle();
      await session.endBecause(SessionEndReason.unauthorized);
      tracking.setRide(null);
      await settle();

      gateway.gate!.complete();
      await sending;

      expect(state().phase, RatePhase.refused);
      expect(state().refusal, RateRefusal.sessionRequired);
      expect(state().resent, isTrue);
    });

    test('compte désactivé : refus « compte sans droit », jamais « connectez-vous »', () async {
      session.endsSession = true;
      await ready();
      controller().setScore(4);

      await session.endBecause(SessionEndReason.accountDisabled);
      tracking.setRide(null);
      await settle();

      expect(state().phase, RatePhase.refused);
      expect(state().refusal, RateRefusal.forbidden);
      expect(state().resent, isFalse);
      expect(state().score, isNull);
    });

    test('note non confirmée puis session terminée : variante prudente (renvoi)', () async {
      gateway.answer = () => const RateUnconfirmed(RateDoubtCause.network);
      session.endsSession = true;
      await ready();
      controller().setScore(4);
      await controller().send();

      await session.endBecause(SessionEndReason.unauthorized);
      tracking.setRide(null);
      await settle();

      expect(state().phase, RatePhase.refused);
      expect(state().refusal, RateRefusal.sessionRequired);
      expect(state().resent, isTrue);
      expect(state().score, isNull);
    });

    test('pendant la saisie : rien n\'est parti, « pas enregistrée » est vrai', () async {
      session.endsSession = true;
      await ready();
      controller().setScore(4);

      await session.endBecause(SessionEndReason.unauthorized);
      tracking.setRide(null);
      await settle();

      expect(state().refusal, RateRefusal.sessionRequired);
      expect(state().resent, isFalse);
      expect(gateway.sent, isEmpty);
    });

    test('la session suivante, même compte ou autre, repart à neuf : aucun trou entre deux comptes', () async {
      session.endsSession = true;
      await ready();
      controller().setScore(4);
      await session.endBecause(SessionEndReason.unauthorized);
      tracking.setRide(null);
      await settle();
      expect(state().phase, RatePhase.refused);

      session.openSession(userId: 'u-2');
      await settle();

      expect(state().rideId, isNull);
      expect(state().phase, RatePhase.editing);
      expect(state().refusal, isNull);
      expect(state().score, isNull);
      expect(state().comment, isEmpty);
    });
  });

  group('aucune trace', () {
    test('l\'état ne montre ni la note ni le commentaire quand on l\'écrit', () async {
      await ready();
      controller().setScore(4);
      controller().setComment('Commentaire très personnel.');

      expect(state().toString(), isNot(contains('personnel')));
      expect(state().toString(), isNot(contains('4')));
      expect(state().toString(), 'RateState(phase: editing)');
    });

    test('libéré sans écouteur : la note, le commentaire et la clé ne survivent pas', () async {
      gateway.answer = () => const RateUnconfirmed(RateDoubtCause.network);
      final ProviderContainer c = rateContainer(gateway, network: network);
      final ProviderSubscription<RateState> screen = c.listen(
        rateRideProvider,
        (RateState? _, RateState _) {},
      );
      await settle();
      c.read(rateRideProvider.notifier).setScore(5);
      c.read(rateRideProvider.notifier).setComment('Fictif.');
      await c.read(rateRideProvider.notifier).send();
      final String firstKey = gateway.sent.single.key;
      expect(screen.read().uncertain, isTrue);

      screen.close();
      await settle();
      final ProviderSubscription<RateState> reopened = c.listen(
        rateRideProvider,
        (RateState? _, RateState _) {},
      );
      await settle();

      expect(reopened.read().score, isNull);
      expect(reopened.read().comment, isEmpty);
      expect(reopened.read().doubt, isNull);
      c.read(rateRideProvider.notifier).setScore(5);
      gateway.answer = null;
      await c.read(rateRideProvider.notifier).send();
      expect(gateway.sent.last.key, isNot(firstKey));
    });
  });
}
