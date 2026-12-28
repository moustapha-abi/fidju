import 'dart:async';
import 'dart:io';

import 'package:chauffeur/features/offer/offer_controller.dart';
import 'package:chauffeur/features/offer/offer_gateway.dart';
import 'package:chauffeur/features/offer/offer_models.dart';
import 'package:chauffeur/features/offer/offer_state.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_test/flutter_test.dart';

import 'offer_fakes.dart';

void main() {
  OfferState read(OfferEnv env) => env.container.read(offerControllerProvider);

  CurrentOffer offerWith({
    String status = 'PENDING',
    DateTime? serverTime,
    Map<String, Object?> extra = const <String, Object?>{},
  }) => CurrentOffer(
    offer: DispatchOffer.tryParse(offerJson(status: status, extra: extra))!,
    serverTime: serverTime,
  );

  group('lecture de la proposition', () {
    test('204 : aucune proposition', () async {
      final OfferEnv env = OfferEnv(gateway: FakeOfferGateway()..current = null);
      await env.start();

      expect(read(env).phase, OfferPhase.none);
      expect(read(env).outcome, OfferOutcome.none);
      expect(env.timers, isEmpty);
    });

    test('proposition en attente : temps restant plein, minuterie lancée', () async {
      final OfferEnv env = OfferEnv();
      expect(read(env).phase, OfferPhase.loading);
      await env.start();

      final OfferState state = read(env);
      expect(state.phase, OfferPhase.offered);
      expect(state.offer!.id, demoOfferId);
      expect(state.remaining, demoWindow);
      expect(state.remainingShare, 1.0);
      expect(state.offline, isFalse);
      expect(env.timers, hasLength(1));
      expect(env.timers.single.isActive, isTrue);
    });

    test('le temps restant se cale sur l\'heure du serveur, pas sur le téléphone seul', () async {
      // Le téléphone retarde de 10 s sur le serveur : il reste 20 s, pas 30.
      final OfferEnv env = OfferEnv(
        gateway: FakeOfferGateway(
          current: offerWith(serverTime: demoNow.add(const Duration(seconds: 10))),
        ),
      );
      await env.start();

      expect(read(env).remaining, const Duration(seconds: 20));
      await env.advance(5);
      expect(read(env).remaining, const Duration(seconds: 15));
    });

    test('sans heure du serveur, l\'horloge du téléphone sert', () async {
      final OfferEnv env = OfferEnv(gateway: FakeOfferGateway(current: offerWith()));
      env.now = demoNow.add(const Duration(seconds: 12));
      await env.start();

      expect(read(env).remaining, const Duration(seconds: 18));
    });

    test('échéance déjà passée selon le serveur : délai écoulé, aucune minuterie', () async {
      final OfferEnv env = OfferEnv(
        gateway: FakeOfferGateway(
          current: offerWith(serverTime: demoNow.add(const Duration(seconds: 31))),
        ),
      );
      await env.start();

      expect(read(env).phase, OfferPhase.expired);
      expect(read(env).outcome, OfferOutcome.expired);
      expect(env.timers, isEmpty);
    });

    test('statut non « en attente » : expirée ou plus disponible', () async {
      final OfferEnv expired = OfferEnv(gateway: FakeOfferGateway(current: offerWith(status: 'EXPIRED')));
      await expired.start();
      expect(read(expired).phase, OfferPhase.expired);

      for (final String status in <String>['ACCEPTED', 'DECLINED', 'WITHDRAWN']) {
        final OfferEnv env = OfferEnv(gateway: FakeOfferGateway(current: offerWith(status: status)));
        await env.start();
        expect(read(env).phase, OfferPhase.unavailable, reason: status);
        expect(read(env).outcome, OfferOutcome.unavailable);
      }
    });

    test('sans réseau : lecture impossible, rien d\'affirmé', () async {
      final OfferEnv env = OfferEnv(
        gateway: FakeOfferGateway()..loadError = const NetworkUnavailable(NetworkFailure.unreachable),
      );
      await env.start();

      expect(read(env).phase, OfferPhase.loadFailed);
      expect(read(env).offline, isTrue);
      expect(read(env).offer, isNull);
    });

    test('refus du cœur : référence de support gardée', () async {
      final OfferEnv env = OfferEnv(
        gateway: FakeOfferGateway()
          ..loadError = const ApiProblem(status: 500, traceId: 'trace-lecture'),
      );
      await env.start();

      expect(read(env).phase, OfferPhase.loadFailed);
      expect(read(env).failure, OfferFailure.refused);
      expect(read(env).traceId, 'trace-lecture');
    });

    test('403 et 401 : rangés pour l\'interface', () async {
      final OfferEnv forbidden = OfferEnv(
        gateway: FakeOfferGateway()..loadError = const ApiProblem(status: 403, code: 'FORBIDDEN'),
      );
      await forbidden.start();
      expect(read(forbidden).failure, OfferFailure.forbidden);

      final OfferEnv session = OfferEnv(
        gateway: FakeOfferGateway()..loadError = const ApiProblem(status: 401),
      );
      await session.start();
      expect(read(session).failure, OfferFailure.sessionRequired);
    });

    test('réponse hors contrat ou erreur interne : « inattendu »', () async {
      final OfferEnv env = OfferEnv(
        gateway: FakeOfferGateway()..loadError = const UnexpectedOfferResponse(),
      );
      await env.start();

      expect(read(env).phase, OfferPhase.loadFailed);
      expect(read(env).failure, OfferFailure.unexpected);
    });

    test('« Actualiser » relit la proposition', () async {
      final FakeOfferGateway gateway = FakeOfferGateway()
        ..loadError = const NetworkUnavailable(NetworkFailure.timeout);
      final OfferEnv env = OfferEnv(gateway: gateway);
      await env.start();
      expect(read(env).phase, OfferPhase.loadFailed);

      gateway.loadError = null;
      unawaited(env.controller.reload());
      await pumpEventQueue();

      expect(read(env).phase, OfferPhase.offered);
      expect(gateway.loadCount, 2);
    });
  });

  group('temps restant', () {
    test('décroît à chaque seconde, la barre se vide', () async {
      final OfferEnv env = OfferEnv();
      await env.start();

      await env.advance(15);
      expect(read(env).remaining, const Duration(seconds: 15));
      expect(read(env).remainingShare, closeTo(0.5, 0.0001));
    });

    test('délai écoulé en local : la proposition expire sans appel au cœur', () async {
      final OfferEnv env = OfferEnv();
      await env.start();

      await env.advance(29);
      expect(read(env).phase, OfferPhase.offered);
      await env.advance(1);

      expect(read(env).phase, OfferPhase.expired);
      expect(read(env).outcome, OfferOutcome.expired);
      expect(read(env).remaining, Duration.zero);
      expect(env.timers.single.cancelled, isTrue);
      expect(env.gateway.accepts, isEmpty);
      expect(env.gateway.declines, isEmpty);
    });

    test('après l\'échéance, « Accepter » et « Refuser » ne font rien', () async {
      final OfferEnv env = OfferEnv();
      await env.start();
      await env.advance(30);

      await env.controller.accept();
      await env.controller.decline();

      expect(env.gateway.accepts, isEmpty);
      expect(env.gateway.declines, isEmpty);
    });
  });

  group('« Accepter »', () {
    test('acceptée : l\'identifiant de la course est rendu, la minuterie s\'arrête', () async {
      final OfferEnv env = OfferEnv();
      await env.start();

      await env.controller.accept();

      expect(read(env).phase, OfferPhase.accepted);
      expect(read(env).rideId, demoRideId);
      expect(env.gateway.accepts.single.$1, demoOfferId);
      expect(IdempotencyKey.isValid(env.gateway.accepts.single.$2), isTrue);
      expect(env.timers.single.cancelled, isTrue);
    });

    test('réponse sans course lisible : l\'identifiant de la proposition est retenu', () async {
      final OfferEnv env = OfferEnv();
      env.gateway.acceptResults.add(const OfferAccepted());
      await env.start();

      await env.controller.accept();

      expect(read(env).phase, OfferPhase.accepted);
      expect(read(env).rideId, demoRideId);
    });

    test('double appui : un seul envoi', () async {
      final OfferEnv env = OfferEnv();
      env.gateway.gate = Completer<void>();
      await env.start();

      final Future<void> first = env.controller.accept();
      final Future<void> second = env.controller.accept();
      final Future<void> third = env.controller.decline();
      expect(read(env).phase, OfferPhase.sending);
      expect(read(env).gesture, OfferGesture.accept);

      env.gateway.gate!.complete();
      await Future.wait(<Future<void>>[first, second, third]);

      expect(env.gateway.accepts, hasLength(1));
      expect(env.gateway.declines, isEmpty);
      expect(read(env).phase, OfferPhase.accepted);
    });

    test('sans réseau : rien ne part, aucune file', () async {
      final OfferEnv env = OfferEnv();
      env.gateway.acceptResults.add(const OfferAnswerRetry(offline: true));
      await env.start();

      await env.controller.accept();

      expect(read(env).phase, OfferPhase.offered);
      expect(read(env).offline, isTrue);
      expect(read(env).canAccept, isFalse);
      expect(read(env).canDecline, isFalse);

      await env.controller.accept();
      await env.controller.decline();
      expect(env.gateway.accepts, hasLength(1));
      expect(env.gateway.declines, isEmpty);
    });

    test('au retour du réseau, le même geste repart avec la MÊME clé', () async {
      final OfferEnv env = OfferEnv();
      env.gateway.acceptResults.add(const OfferAnswerRetry(offline: true));
      await env.start();
      await env.controller.accept();
      env.network.online = true;

      // Trois secondes de garde, puis l'état du réseau lève l'indicateur.
      await env.advance(3);
      expect(read(env).offline, isTrue);
      await env.advance(1);
      expect(read(env).offline, isFalse);

      await env.controller.accept();

      expect(env.gateway.accepts, hasLength(2));
      expect(env.gateway.accepts[1].$2, env.gateway.accepts[0].$2);
      expect(read(env).phase, OfferPhase.accepted);
    });

    test('panne passagère du cœur : message, et renvoi avec la même clé', () async {
      final OfferEnv env = OfferEnv();
      env.gateway.acceptResults.add(const OfferAnswerRetry(offline: false, traceId: 't-503'));
      await env.start();

      await env.controller.accept();

      expect(read(env).phase, OfferPhase.offered);
      expect(read(env).failure, OfferFailure.serverBusy);
      expect(read(env).offline, isFalse);
      expect(read(env).canAccept, isTrue);

      await env.controller.accept();
      expect(env.gateway.accepts[1].$2, env.gateway.accepts[0].$2);
    });

    test('refus définitif : la clé est épuisée, le geste suivant en prend une autre', () async {
      final OfferEnv env = OfferEnv();
      env.gateway.acceptResults.add(const OfferAnswerRefused(OfferFailure.refused, traceId: 't-422'));
      await env.start();

      await env.controller.accept();
      expect(read(env).phase, OfferPhase.offered);
      expect(read(env).failure, OfferFailure.refused);
      expect(read(env).traceId, 't-422');

      await env.controller.accept();
      expect(env.gateway.accepts[1].$2, isNot(env.gateway.accepts[0].$2));
    });

    test('un autre geste a sa propre clé', () async {
      final OfferEnv env = OfferEnv();
      env.gateway.declineResults.add(const OfferAnswerRetry(offline: false));
      await env.start();

      await env.controller.decline();
      await env.controller.accept();

      expect(env.gateway.accepts.single.$2, isNot(env.gateway.declines.single.$2));
    });

    test('409 IDEMPOTENCY_REQUEST_IN_PROGRESS : « en cours de traitement », pas « pas partie »', () async {
      final OfferEnv env = OfferEnv();
      env.gateway.declineResults.add(const OfferAnswerRetry(offline: false, inProgress: true));
      await env.start();

      await env.controller.decline();

      expect(read(env).failure, OfferFailure.inProgress);
      expect(read(env).canDecline, isTrue);
    });

    test('OFFER_EXPIRED : délai écoulé', () async {
      final OfferEnv env = OfferEnv();
      env.gateway.acceptResults.add(const OfferAnswerRefused(OfferFailure.expired));
      await env.start();

      await env.controller.accept();

      expect(read(env).phase, OfferPhase.expired);
      expect(read(env).outcome, OfferOutcome.expired);
      expect(env.timers.single.cancelled, isTrue);
    });

    test('OFFER_ALREADY_ANSWERED : plus disponible', () async {
      final OfferEnv env = OfferEnv();
      env.gateway.acceptResults.add(const OfferAnswerRefused(OfferFailure.alreadyAnswered));
      await env.start();

      await env.controller.accept();

      expect(read(env).phase, OfferPhase.unavailable);
      expect(read(env).outcome, OfferOutcome.unavailable);
    });

    test('RESOURCE_NOT_FOUND : plus disponible, rien n\'est révélé', () async {
      final OfferEnv env = OfferEnv();
      env.gateway.acceptResults.add(const OfferAnswerRefused(OfferFailure.notFound));
      await env.start();

      await env.controller.accept();

      expect(read(env).phase, OfferPhase.unavailable);
    });

    test('DRIVER_NOT_AVAILABLE : la proposition reste, « Accepter » s\'éteint, « Refuser » reste', () async {
      final OfferEnv env = OfferEnv();
      env.gateway.acceptResults.add(const OfferAnswerRefused(OfferFailure.driverNotAvailable));
      await env.start();

      await env.controller.accept();

      expect(read(env).phase, OfferPhase.offered);
      expect(read(env).failure, OfferFailure.driverNotAvailable);
      expect(read(env).canAccept, isFalse);
      expect(read(env).canDecline, isTrue);

      await env.controller.accept();
      expect(env.gateway.accepts, hasLength(1));

      await env.controller.decline();
      expect(read(env).phase, OfferPhase.declined);
    });

    test('erreur interne : message, la proposition reste ouverte', () async {
      final OfferEnv env = OfferEnv();
      env.gateway.answerError = StateError('panne');
      await env.start();

      await env.controller.accept();

      expect(read(env).phase, OfferPhase.offered);
      expect(read(env).failure, OfferFailure.unexpected);
      expect(read(env).gesture, isNull);
    });

    test('délai local écoulé pendant l\'envoi : le cœur tranche', () async {
      final OfferEnv env = OfferEnv();
      env.gateway.gate = Completer<void>();
      await env.start();
      final Future<void> sent = env.controller.accept();

      await env.advance(31);
      expect(read(env).phase, OfferPhase.sending);

      env.gateway.gate!.complete();
      await sent;
      expect(read(env).phase, OfferPhase.accepted);
    });
  });

  group('acceptation sans réponse (réserve : le cœur a pu l\'enregistrer)', () {
    test('délai dépassé : l\'acceptation est en suspens, « Refuser » est inactif', () async {
      final OfferEnv env = OfferEnv();
      env.gateway.acceptResults.add(const OfferAnswerRetry(offline: true));
      await env.start();

      await env.controller.accept();

      expect(read(env).acceptPending, isTrue);
      expect(read(env).canDecline, isFalse);
      env.network.online = true;
      await env.advance(4);
      expect(read(env).offline, isFalse);
      expect(read(env).canDecline, isFalse);
      await env.controller.decline();
      expect(env.gateway.declines, isEmpty);
    });

    test('échéance locale pendant le suspens : pas de « délai écoulé », rejeu avec la même clé', () async {
      final OfferEnv env = OfferEnv();
      env.gateway.acceptResults.add(const OfferAnswerRetry(offline: true));
      await env.start();
      await env.controller.accept();
      env.network.online = false;

      await env.advance(31);

      expect(read(env).phase, OfferPhase.offered);
      expect(read(env).remaining, Duration.zero);
      expect(read(env).acceptPending, isTrue);
      expect(env.timers.single.cancelled, isFalse);
      expect(env.gateway.accepts, hasLength(1));

      // Retour du réseau : rejeu automatique, même clé, le cœur rend la course.
      env.network.online = true;
      await env.advance(12);

      expect(env.gateway.accepts.length, greaterThanOrEqualTo(2));
      expect(env.gateway.accepts[1].$2, env.gateway.accepts[0].$2);
      expect(read(env).phase, OfferPhase.accepted);
      expect(read(env).rideId, demoRideId);
    });

    test('le rejeu rend OFFER_EXPIRED : alors seulement « délai écoulé »', () async {
      final OfferEnv env = OfferEnv();
      env.gateway.acceptResults.addAll(const <OfferAnswerResult>[
        OfferAnswerRetry(offline: true),
        OfferAnswerRefused(OfferFailure.expired),
      ]);
      await env.start();
      await env.controller.accept();
      env.network.online = false;
      await env.advance(31);
      expect(read(env).phase, OfferPhase.offered);

      env.network.online = true;
      await env.advance(12);

      expect(read(env).phase, OfferPhase.expired);
      expect(read(env).acceptPending, isFalse);
      expect(env.gateway.accepts[1].$2, env.gateway.accepts[0].$2);
    });

    test('panne 5xx après acceptation : même traitement, texte « en cours » pas « pas partie »', () async {
      final OfferEnv env = OfferEnv();
      env.gateway.acceptResults.add(const OfferAnswerRetry(offline: false, inProgress: true));
      await env.start();

      await env.controller.accept();

      expect(read(env).acceptPending, isTrue);
      expect(read(env).failure, OfferFailure.inProgress);
      expect(read(env).canDecline, isFalse);
      await env.controller.accept();
      expect(env.gateway.accepts[1].$2, env.gateway.accepts[0].$2);
      expect(read(env).phase, OfferPhase.accepted);
    });

    test('un refus définitif au rejeu lève le suspens', () async {
      final OfferEnv env = OfferEnv();
      env.gateway.acceptResults.addAll(const <OfferAnswerResult>[
        OfferAnswerRetry(offline: false),
        OfferAnswerRefused(OfferFailure.driverNotAvailable),
      ]);
      await env.start();
      await env.controller.accept();
      await env.controller.accept();

      expect(read(env).acceptPending, isFalse);
      expect(read(env).canDecline, isTrue);
    });
  });

  group('rejeu d\'une acceptation en suspens : erreurs qui ne tranchent pas', () {
    test('401 au rejeu après l\'échéance : pas de délai écoulé, clé et suspens gardés', () async {
      final OfferEnv env = OfferEnv();
      env.gateway.acceptResults.addAll(<OfferAnswerResult>[
        const OfferAnswerRetry(offline: true),
        for (int i = 0; i < 6; i++) const OfferAnswerRefused(OfferFailure.sessionRequired),
      ]);
      await env.start();
      await env.controller.accept();
      env.network.online = false;
      await env.advance(31);
      env.network.online = true;

      await env.advance(10);

      expect(env.gateway.accepts.length, greaterThanOrEqualTo(2));
      expect(read(env).phase, OfferPhase.offered);
      expect(read(env).acceptPending, isTrue);
      expect(read(env).failure, OfferFailure.sessionRequired);
      expect(read(env).remaining, Duration.zero);
      expect(read(env).canDecline, isFalse);
      for (final (String, String) call in env.gateway.accepts) {
        expect(call.$2, env.gateway.accepts[0].$2);
      }
    });

    test('403, code inconnu : suspens gardé, un rejeu réussi tranche ensuite', () async {
      for (final OfferFailure failure in <OfferFailure>[OfferFailure.forbidden, OfferFailure.refused]) {
        final OfferEnv env = OfferEnv();
        env.gateway.acceptResults.addAll(<OfferAnswerResult>[
          const OfferAnswerRetry(offline: false),
          OfferAnswerRefused(failure, traceId: 't-x'),
        ]);
        await env.start();
        await env.controller.accept();
        await env.controller.accept();

        expect(read(env).acceptPending, isTrue, reason: '$failure');
        expect(read(env).failure, failure);
        expect(read(env).canDecline, isFalse);

        await env.controller.accept();
        expect(read(env).phase, OfferPhase.accepted, reason: '$failure');
        expect(env.gateway.accepts[2].$2, env.gateway.accepts[0].$2);
      }
    });

    test('erreur interne au rejeu : suspens gardé', () async {
      final OfferEnv env = OfferEnv();
      env.gateway.acceptResults.add(const OfferAnswerRetry(offline: false));
      await env.start();
      await env.controller.accept();
      env.gateway.answerError = StateError('panne');

      await env.controller.accept();

      expect(read(env).acceptPending, isTrue);
      expect(read(env).failure, OfferFailure.unexpected);
      env.gateway.answerError = null;
      await env.controller.accept();
      expect(env.gateway.accepts[2].$2, env.gateway.accepts[0].$2);
      expect(read(env).phase, OfferPhase.accepted);
    });

    test('hors suspens, un 401 sur « Accepter » épuise la clé comme avant', () async {
      final OfferEnv env = OfferEnv();
      env.gateway.acceptResults.add(const OfferAnswerRefused(OfferFailure.sessionRequired));
      await env.start();

      await env.controller.accept();

      expect(read(env).acceptPending, isFalse);
      await env.controller.accept();
      expect(env.gateway.accepts[1].$2, isNot(env.gateway.accepts[0].$2));
    });
  });

  group('« Refuser »', () {
    test('refusée : fin de proposition, sans motif', () async {
      final OfferEnv env = OfferEnv();
      await env.start();

      await env.controller.decline();

      expect(read(env).phase, OfferPhase.declined);
      expect(read(env).outcome, OfferOutcome.declined);
      expect(env.gateway.declines.single.$1, demoOfferId);
      expect(IdempotencyKey.isValid(env.gateway.declines.single.$2), isTrue);
      expect(env.timers.single.cancelled, isTrue);
    });

    test('double appui : un seul envoi', () async {
      final OfferEnv env = OfferEnv();
      env.gateway.gate = Completer<void>();
      await env.start();

      final Future<void> first = env.controller.decline();
      final Future<void> second = env.controller.decline();
      env.gateway.gate!.complete();
      await Future.wait(<Future<void>>[first, second]);

      expect(env.gateway.declines, hasLength(1));
    });

    test('sans réseau puis renvoi : même clé', () async {
      final OfferEnv env = OfferEnv();
      env.gateway.declineResults.add(const OfferAnswerRetry(offline: true));
      await env.start();

      await env.controller.decline();
      expect(read(env).offline, isTrue);
      env.network.online = true;
      await env.advance(4);
      await env.controller.decline();

      expect(env.gateway.declines, hasLength(2));
      expect(env.gateway.declines[1].$2, env.gateway.declines[0].$2);
      expect(read(env).phase, OfferPhase.declined);
    });

    test('OFFER_EXPIRED et OFFER_ALREADY_ANSWERED sur un refus', () async {
      final OfferEnv expired = OfferEnv();
      expired.gateway.declineResults.add(const OfferAnswerRefused(OfferFailure.expired));
      await expired.start();
      await expired.controller.decline();
      expect(read(expired).phase, OfferPhase.expired);

      final OfferEnv answered = OfferEnv();
      answered.gateway.declineResults.add(const OfferAnswerRefused(OfferFailure.alreadyAnswered));
      await answered.start();
      await answered.controller.decline();
      expect(read(answered).phase, OfferPhase.unavailable);
    });
  });

  group('réseau', () {
    test('la perte du réseau grise les boutons, son retour les rend', () async {
      final OfferEnv env = OfferEnv();
      await env.start();

      env.network.online = false;
      await env.advance(1);
      expect(read(env).offline, isTrue);
      expect(read(env).canAccept, isFalse);
      expect(read(env).canDecline, isFalse);

      env.network.online = true;
      await env.advance(1);
      expect(read(env).offline, isFalse);
      expect(read(env).canAccept, isTrue);
    });
  });

  group('annulation de la course par le chauffeur (L1-RID-04)', () {
    test('« rideCancelled » : retour à Disponible avec le message, proposition libérée', () async {
      final OfferEnv env = OfferEnv();
      await env.start();
      await env.controller.accept();
      expect(read(env).phase, OfferPhase.accepted);

      env.controller.rideCancelled();

      expect(read(env).phase, OfferPhase.rideCancelled);
      expect(read(env).outcome, OfferOutcome.rideCancelled);
      expect(read(env).rideId, isNull);
      expect(read(env).isOffering, isFalse);
    });

    test('« rideCancelled(rideId) » garde la course annulée pour « Signaler le passager » (L1-SAF-02)', () async {
      final OfferEnv env = OfferEnv();
      await env.start();
      await env.controller.accept();
      final String? rideId = read(env).rideId;
      expect(rideId, isNotNull);

      env.controller.rideCancelled(rideId: rideId);

      expect(read(env).phase, OfferPhase.rideCancelled);
      expect(read(env).rideId, rideId);
      expect(read(env).isOffering, isFalse);

      await env.controller.acknowledge();
      expect(read(env).rideId, isNull, reason: 'le message passé, la porte aussi');
    });

    test('le message n\'est pas effacé par une lecture tardive, mais par « acknowledge »', () async {
      final OfferEnv env = OfferEnv();
      await env.start();
      await env.controller.accept();
      env.controller.rideCancelled();

      await env.controller.catchUp();
      expect(read(env).phase, OfferPhase.rideCancelled);

      await env.controller.acknowledge();
      expect(read(env).phase, OfferPhase.none, reason: 'la même proposition ne revient pas');
    });
  });

  test('pas de file locale : le dossier de la course proposée n\'y touche pas', () {
    final List<String> files = Directory('lib/features/offer')
        .listSync(recursive: true)
        .whereType<File>()
        .map((File f) => f.path)
        .toList();
    expect(files, isNotEmpty);
    for (final String path in files) {
      final String source = File(path).readAsStringSync();
      expect(source.contains('OutboxRepository'), isFalse, reason: path);
      expect(source.contains('enqueue'), isFalse, reason: path);
      expect(source.contains('outboxRepositoryProvider'), isFalse, reason: path);
    }
  });
}
