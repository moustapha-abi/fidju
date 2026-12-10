import 'dart:async';
import 'dart:convert';

import 'package:chauffeur/features/offer/offer_controller.dart';
import 'package:chauffeur/features/offer/offer_gateway.dart';
import 'package:chauffeur/features/offer/offer_live.dart';
import 'package:chauffeur/features/offer/offer_models.dart';
import 'package:chauffeur/features/offer/offer_state.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_test/flutter_test.dart';

import 'offer_fakes.dart';

/// Propositions reçues en direct (L1-DSP-01, partie mobile chauffeur 3) : lecture des
/// messages de `/user/queue/dispatch/offers` et règles du contrôleur (doublon avec le
/// rattrapage REST, fin de proposition, ordre non garanti).
void main() {
  OfferState read(OfferEnv env) => env.container.read(offerControllerProvider);

  StompEnvelope envelope(String type, Object? data, {String messageId = 'm-1'}) =>
      StompEnvelope.tryParse(
        jsonEncode(<String, Object?>{
          'type': type,
          'messageId': messageId,
          'sentAt': demoNow.toIso8601String(),
          'data': data,
        }),
      )!;

  DispatchOffer liveOffer({String? id}) => DispatchOffer.tryParse(
    offerJson(
      extra: <String, Object?>{
        'id': ?id,
        'expiresAt': demoNow.add(const Duration(minutes: 5)).toIso8601String(),
      },
    ),
  )!;

  OfferEnv emptyEnv() => OfferEnv(gateway: FakeOfferGateway()..current = null);

  group('lecture des messages', () {
    test('DISPATCH_OFFER rend la proposition et l\'heure du serveur', () {
      final OfferLiveEvent? event = offerLiveEventOf(
        envelope('DISPATCH_OFFER', <String, Object?>{'offer': offerJson()}),
      );

      expect(event, isA<OfferLiveOffered>());
      final OfferLiveOffered offered = event! as OfferLiveOffered;
      expect(offered.offer.id, demoOfferId);
      expect(offered.sentAt, demoNow);
    });

    test('DISPATCH_OFFER_CLOSED rend l\'identifiant et le statut', () {
      final OfferLiveEvent? event = offerLiveEventOf(
        envelope('DISPATCH_OFFER_CLOSED', <String, Object?>{
          'offerId': demoOfferId,
          'rideId': demoRideId,
          'status': 'EXPIRED',
        }),
      );

      expect(event, isA<OfferLiveClosed>());
      expect((event! as OfferLiveClosed).offerId, demoOfferId);
      expect((event as OfferLiveClosed).status, 'EXPIRED');
    });

    test('type inconnu, RIDE_ASSIGNED (partie suivante) et contenu invalide : ignorés', () {
      expect(offerLiveEventOf(envelope('AUTRE_TYPE', <String, Object?>{})), isNull);
      expect(
        offerLiveEventOf(envelope('RIDE_ASSIGNED', <String, Object?>{'rideId': demoRideId})),
        isNull,
      );
      expect(offerLiveEventOf(envelope('DISPATCH_OFFER', <String, Object?>{'offer': 3})), isNull);
      expect(offerLiveEventOf(envelope('DISPATCH_OFFER', 'texte')), isNull);
      expect(
        offerLiveEventOf(envelope('DISPATCH_OFFER_CLOSED', <String, Object?>{'status': 'EXPIRED'})),
        isNull,
      );
    });
  });

  group('contrôleur', () {
    test('une proposition reçue en direct ouvre « Course proposée » avec son temps restant', () async {
      final OfferEnv env = emptyEnv();
      await env.start();
      expect(read(env).phase, OfferPhase.none);

      env.controller.onLiveOffer(liveOffer(), sentAt: demoNow);

      expect(read(env).phase, OfferPhase.offered);
      expect(read(env).offer!.id, demoOfferId);
      expect(read(env).remaining, const Duration(minutes: 5));
    });

    test('doublon avec le rattrapage REST : la proposition déjà affichée n\'est pas rejouée', () async {
      final OfferEnv env = OfferEnv(
        gateway: FakeOfferGateway(
          current: CurrentOffer(offer: liveOffer()),
        ),
      );
      await env.start();
      expect(read(env).phase, OfferPhase.offered);
      final OfferState before = read(env);
      final int timers = env.timers.length;

      env.controller.onLiveOffer(liveOffer(), sentAt: demoNow);

      expect(identical(read(env), before), isTrue);
      expect(env.timers.length, timers, reason: 'la minuterie n\'est pas relancée');
    });

    test('doublon dans l\'autre sens : le rattrapage qui rend la proposition montrée en direct ne la change pas', () async {
      final OfferEnv env = OfferEnv(
        gateway: FakeOfferGateway(current: CurrentOffer(offer: liveOffer())),
      );
      env.gateway.current = null;
      await env.start();
      env.controller.onLiveOffer(liveOffer(), sentAt: demoNow);
      env.gateway.current = CurrentOffer(offer: liveOffer());

      await env.controller.catchUp();

      expect(read(env).phase, OfferPhase.offered);
      expect(read(env).offer!.id, demoOfferId);
    });

    test('un 204 plus ancien que la proposition reçue en direct ne la retire pas', () async {
      final OfferEnv env = emptyEnv();
      await env.start();
      env.gateway.loadGate = Completer<void>();
      final Future<void> catching = env.controller.catchUp();
      await pumpEventQueue();

      env.controller.onLiveOffer(liveOffer(), sentAt: demoNow);
      env.gateway.loadGate!.complete();
      await catching;

      expect(read(env).phase, OfferPhase.offered);
    });

    test('DISPATCH_OFFER_CLOSED EXPIRED : « délai écoulé »', () async {
      final OfferEnv env = emptyEnv();
      await env.start();
      env.controller.onLiveOffer(liveOffer(), sentAt: demoNow);

      env.controller.onLiveClosed(demoOfferId, 'EXPIRED');

      expect(read(env).phase, OfferPhase.expired);
      expect(read(env).outcome, OfferOutcome.expired);
    });

    test('DISPATCH_OFFER_CLOSED WITHDRAWN, ACCEPTED, DECLINED ou inconnu : « plus disponible »', () async {
      for (final String status in <String>['WITHDRAWN', 'ACCEPTED', 'DECLINED', 'AUTRE']) {
        final OfferEnv env = emptyEnv();
        await env.start();
        env.controller.onLiveOffer(liveOffer(), sentAt: demoNow);

        env.controller.onLiveClosed(demoOfferId, status);

        expect(read(env).phase, OfferPhase.unavailable, reason: status);
        expect(read(env).outcome, OfferOutcome.unavailable, reason: status);
      }
    });

    test('fin d\'une autre proposition : celle qui est affichée reste', () async {
      final OfferEnv env = emptyEnv();
      await env.start();
      env.controller.onLiveOffer(liveOffer(), sentAt: demoNow);

      env.controller.onLiveClosed('0192b6f5-aaaa-7000-8000-00000000000a', 'EXPIRED');

      expect(read(env).phase, OfferPhase.offered);
    });

    test('fin annoncée avant la proposition (ordre non garanti) : la proposition n\'est pas ouverte', () async {
      final OfferEnv env = emptyEnv();
      await env.start();

      env.controller.onLiveClosed(demoOfferId, 'EXPIRED');
      env.controller.onLiveOffer(liveOffer(), sentAt: demoNow);

      expect(read(env).phase, OfferPhase.none);
    });

    test('pendant un envoi, la fin annoncée ne tranche pas : la réponse du cœur décide', () async {
      final OfferEnv env = emptyEnv();
      await env.start();
      env.controller.onLiveOffer(liveOffer(), sentAt: demoNow);
      env.gateway.gate = Completer<void>();
      final Future<void> accepting = env.controller.accept();
      await pumpEventQueue();
      expect(read(env).phase, OfferPhase.sending);

      env.controller.onLiveClosed(demoOfferId, 'ACCEPTED');
      expect(read(env).phase, OfferPhase.sending);

      env.gateway.gate!.complete();
      await accepting;
      expect(read(env).phase, OfferPhase.accepted);
      expect(read(env).rideId, demoRideId);
    });

    test('acceptation en suspens : la fin annoncée ne la conclut pas (seul le rejeu tranche)', () async {
      final OfferEnv env = emptyEnv();
      await env.start();
      env.controller.onLiveOffer(liveOffer(), sentAt: demoNow);
      env.gateway.acceptResults.add(const OfferAnswerRetry(offline: true));
      await env.controller.accept();
      expect(read(env).acceptPending, isTrue);

      env.controller.onLiveClosed(demoOfferId, 'EXPIRED');

      expect(read(env).phase, OfferPhase.offered);
      expect(read(env).acceptPending, isTrue);
    });

    test('une proposition reçue pendant un message de fin ou une course acceptée est ignorée', () async {
      final OfferEnv env = emptyEnv();
      await env.start();
      env.controller.onLiveOffer(liveOffer(), sentAt: demoNow);
      await env.controller.accept();
      expect(read(env).phase, OfferPhase.accepted);

      env.controller.onLiveOffer(
        liveOffer(id: '0192b6f5-bbbb-7000-8000-00000000000b'),
        sentAt: demoNow,
      );

      expect(read(env).phase, OfferPhase.accepted);
    });

    test('une proposition vue puis fermée par le chauffeur ne revient pas par le direct', () async {
      final OfferEnv env = emptyEnv();
      await env.start();
      env.controller.onLiveOffer(liveOffer(), sentAt: demoNow);
      env.controller.onLiveClosed(demoOfferId, 'EXPIRED');
      await env.controller.acknowledge();

      env.controller.onLiveOffer(liveOffer(), sentAt: demoNow);

      expect(read(env).phase, OfferPhase.none);
    });

    test('CONNECTED pendant la lecture d\'entrée : une seconde lecture part après elle', () async {
      final OfferEnv env = OfferEnv(gateway: FakeOfferGateway()..current = null);
      env.gateway.loadGate = Completer<void>();
      env.container.read(offerControllerProvider);
      await pumpEventQueue();
      expect(env.gateway.loadCount, 1);

      await env.controller.catchUp();
      expect(env.gateway.loadCount, 1, reason: 'jamais deux lectures en même temps');

      env.gateway.loadGate!.complete();
      await pumpEventQueue();

      expect(env.gateway.loadCount, 2);
    });

    test('lecture en cours rendue après un 401 : pas de seconde lecture', () async {
      final OfferEnv env = OfferEnv(gateway: FakeOfferGateway()..current = null);
      env.gateway.loadGate = Completer<void>();
      env.gateway.loadError = const ApiProblem(status: 401);
      env.container.read(offerControllerProvider);
      await pumpEventQueue();
      await env.controller.catchUp();

      env.gateway.loadGate!.complete();
      await pumpEventQueue();

      expect(env.gateway.loadCount, 1);
    });

    test('une lecture REST qui rend en attente une proposition déjà annoncée close ne la rouvre pas', () async {
      final OfferEnv env = emptyEnv();
      await env.start();
      env.gateway.current = CurrentOffer(offer: liveOffer());
      env.gateway.loadGate = Completer<void>();
      final Future<void> catching = env.controller.catchUp();
      await pumpEventQueue();

      env.controller.onLiveClosed(demoOfferId, 'EXPIRED');
      env.gateway.loadGate!.complete();
      await catching;
      await pumpEventQueue();

      expect(read(env).phase, OfferPhase.none);
    });

    test('proposition close rendue par une lecture périmée pendant qu\'une autre, reçue en direct, est affichée : celle-ci reste', () async {
      final OfferEnv env = emptyEnv();
      await env.start();
      env.gateway.current = CurrentOffer(offer: liveOffer());
      env.gateway.loadGate = Completer<void>();
      final Future<void> catching = env.controller.catchUp();
      await pumpEventQueue();

      env.controller.onLiveClosed(demoOfferId, 'EXPIRED');
      env.controller.onLiveOffer(
        liveOffer(id: '0192b6f5-bbbb-7000-8000-00000000000b'),
        sentAt: demoNow,
      );
      env.gateway.loadGate!.complete();
      await catching;
      await pumpEventQueue();

      expect(read(env).phase, OfferPhase.offered);
      expect(read(env).offer!.id, '0192b6f5-bbbb-7000-8000-00000000000b');
    });
  });
}
