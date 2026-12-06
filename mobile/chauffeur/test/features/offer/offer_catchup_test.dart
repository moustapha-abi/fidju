import 'dart:async';
import 'dart:io';

import 'package:chauffeur/features/offer/offer_controller.dart';
import 'package:chauffeur/features/offer/offer_gateway.dart';
import 'package:chauffeur/features/offer/offer_models.dart';
import 'package:chauffeur/features/offer/offer_state.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_test/flutter_test.dart';

import 'offer_fakes.dart';

/// Rattrapage de la proposition par `getCurrentDispatchOffer` (L1-DSP-01, partie
/// chauffeur 2) et réserves `conformite` R2, R4 et R5 de la PR #534 : arrêt du rejeu
/// automatique sur 401 et 403, respect de `Retry-After`, aucune conclusion tant qu'une
/// acceptation est en suspens, clé d'idempotence gardée hors de l'écran.
void main() {
  OfferState read(OfferEnv env) => env.container.read(offerControllerProvider);

  /// Proposition en attente dont l'échéance laisse du temps aux tests.
  CurrentOffer pendingOffer({String? id}) => CurrentOffer(
    offer: DispatchOffer.tryParse(
      offerJson(
        extra: <String, Object?>{
          'id': ?id,
          'expiresAt': demoNow.add(const Duration(minutes: 5)).toIso8601String(),
        },
      ),
    )!,
  );

  OfferEnv emptyEnv() => OfferEnv(gateway: FakeOfferGateway()..current = null);

  group('rattrapage', () {
    test('trouve une proposition apparue depuis la dernière lecture', () async {
      final OfferEnv env = emptyEnv();
      await env.start();
      expect(read(env).phase, OfferPhase.none);

      env.gateway.current = pendingOffer();
      await env.controller.catchUp();

      expect(read(env).phase, OfferPhase.offered);
      expect(read(env).offer!.id, demoOfferId);
      expect(env.gateway.loadCount, 2);
    });

    test('204 : rien ne change', () async {
      final OfferEnv env = emptyEnv();
      await env.start();

      await env.controller.catchUp();

      expect(read(env).phase, OfferPhase.none);
      expect(env.gateway.loadCount, 2);
    });

    test('jamais pendant un envoi', () async {
      final OfferEnv env = OfferEnv();
      await env.start();
      env.gateway.gate = Completer<void>();
      final Future<void> answering = env.controller.accept();
      await pumpEventQueue();
      expect(read(env).phase, OfferPhase.sending);

      await env.controller.catchUp();

      expect(env.gateway.loadCount, 1);
      env.gateway.gate!.complete();
      await answering;
      expect(read(env).phase, OfferPhase.accepted);
    });

    test('jamais sur un message de fin ni sur une course acceptée', () async {
      final OfferEnv env = OfferEnv();
      await env.start();
      await env.controller.decline();
      expect(read(env).phase, OfferPhase.declined);

      await env.controller.catchUp();

      expect(read(env).phase, OfferPhase.declined);
      expect(env.gateway.loadCount, 1);
    });

    test('une lecture déjà en cours n\'est pas doublée', () async {
      final OfferEnv env = OfferEnv();
      env.gateway.loadGate = Completer<void>();
      env.container.read(offerControllerProvider);
      await pumpEventQueue();

      await env.controller.catchUp();

      expect(env.gateway.loadCount, 1);
      env.gateway.loadGate!.complete();
      await pumpEventQueue();
      expect(read(env).phase, OfferPhase.offered);
    });

    test('proposition affichée : relue, le temps restant se recale', () async {
      final OfferEnv env = OfferEnv();
      await env.start();
      env.now = demoNow.add(const Duration(seconds: 10));

      await env.controller.catchUp();

      expect(read(env).phase, OfferPhase.offered);
      expect(read(env).remaining, const Duration(seconds: 20));
    });

    test('proposition affichée mais plus en attente côté cœur (204) : plus disponible', () async {
      final OfferEnv env = OfferEnv();
      await env.start();
      env.gateway.current = null;

      await env.controller.catchUp();

      expect(read(env).outcome, OfferOutcome.unavailable);
      expect(env.timers.last.cancelled, isTrue);
    });

    test('proposition affichée : une panne de lecture ne la retire pas', () async {
      final OfferEnv env = OfferEnv();
      await env.start();
      env.gateway.loadError = const NetworkUnavailable(NetworkFailure.unreachable);

      await env.controller.catchUp();

      expect(read(env).phase, OfferPhase.offered);
      expect(read(env).offer!.id, demoOfferId);
    });

    test('un message de fin déjà vu ne revient pas si le cœur rend encore la proposition', () async {
      final OfferEnv env = OfferEnv();
      await env.start();
      await env.controller.decline();
      expect(read(env).outcome, OfferOutcome.declined);

      await env.controller.acknowledge();

      expect(read(env).phase, OfferPhase.none);
      expect(env.gateway.loadCount, 2);

      // Une autre proposition, elle, s'affiche.
      env.gateway.current = pendingOffer(id: '0192b6f5-aaaa-7000-8000-00000000000a');
      await env.controller.catchUp();
      expect(read(env).phase, OfferPhase.offered);
    });

    test('à l\'affichage de Disponible, un message de fin périmé est oublié puis la lecture repart', () async {
      final OfferEnv env = OfferEnv();
      await env.start();
      await env.controller.decline();
      env.gateway.current = null;

      await env.controller.enter();

      expect(read(env).phase, OfferPhase.none);
      expect(env.gateway.loadCount, 2);
    });
  });

  group('401 et 403 : arrêt du rattrapage automatique', () {
    test('plus de lecture automatique, un nouvel affichage de Disponible relance', () async {
      for (final int status in <int>[401, 403]) {
        final OfferEnv env = emptyEnv();
        await env.start();
        env.gateway.loadError = ApiProblem(status: status);
        await env.controller.catchUp();
        expect(read(env).phase, OfferPhase.loadFailed, reason: '$status');
        expect(env.gateway.loadCount, 2);

        env.gateway.loadError = null;
        env.gateway.current = pendingOffer();
        await env.controller.catchUp();
        await env.controller.catchUp();
        expect(env.gateway.loadCount, 2, reason: '$status : aucune lecture de plus');
        expect(read(env).phase, OfferPhase.loadFailed);

        await env.controller.enter();
        expect(env.gateway.loadCount, 3, reason: '$status');
        expect(read(env).phase, OfferPhase.offered);
      }
    });

    test('au rejeu d\'une acceptation en suspens : un seul rejeu, puis plus rien sans geste', () async {
      for (final OfferFailure failure in <OfferFailure>[
        OfferFailure.sessionRequired,
        OfferFailure.forbidden,
      ]) {
        final OfferEnv env = OfferEnv();
        env.gateway.acceptResults.addAll(<OfferAnswerResult>[
          const OfferAnswerRetry(offline: false),
          OfferAnswerRefused(failure),
          for (int i = 0; i < 5; i++) OfferAnswerRefused(failure),
        ]);
        await env.start();
        await env.controller.accept();
        expect(read(env).acceptPending, isTrue);

        await env.advance(6);
        expect(env.gateway.accepts.length, 2, reason: '$failure : un rejeu');
        expect(read(env).failure, failure);
        expect(read(env).acceptPending, isTrue, reason: 'suspens gardé');

        await env.advance(20);
        expect(env.gateway.accepts.length, 2, reason: '$failure : plus de rejeu automatique');

        // « Vérifier » est un geste du chauffeur : il repart, avec la même clé.
        env.gateway.acceptResults.clear();
        await env.controller.accept();
        expect(env.gateway.accepts.length, 3);
        expect(env.gateway.accepts[2].$2, env.gateway.accepts[0].$2);
        expect(read(env).phase, OfferPhase.accepted);
      }
    });
  });

  group('Retry-After', () {
    test('lecture : pas de rattrapage automatique avant son terme', () async {
      final OfferEnv env = emptyEnv();
      await env.start();
      env.gateway.loadError = const ApiProblem(status: 429, retryAfter: Duration(seconds: 30));
      await env.controller.catchUp();
      expect(env.gateway.loadCount, 2);

      env.gateway.loadError = null;
      env.gateway.current = pendingOffer();
      env.now = demoNow.add(const Duration(seconds: 10));
      await env.controller.catchUp();
      expect(env.gateway.loadCount, 2, reason: 'trop tôt');

      env.now = demoNow.add(const Duration(seconds: 31));
      await env.controller.catchUp();
      expect(env.gateway.loadCount, 3);
      expect(read(env).phase, OfferPhase.offered);
    });

    test('lecture : un nouvel affichage de Disponible garde le délai en cours', () async {
      final OfferEnv env = emptyEnv();
      await env.start();
      env.gateway.loadError = const ApiProblem(status: 429, retryAfter: Duration(seconds: 30));
      await env.controller.catchUp();
      expect(env.gateway.loadCount, 2);

      env.gateway.loadError = null;
      env.gateway.current = pendingOffer();
      env.now = demoNow.add(const Duration(seconds: 10));
      await env.controller.enter();
      expect(env.gateway.loadCount, 2, reason: 'délai en cours : aucune lecture au retour');

      env.now = demoNow.add(const Duration(seconds: 31));
      await env.controller.enter();
      expect(env.gateway.loadCount, 3);
      expect(read(env).phase, OfferPhase.offered);
    });

    test('lecture : « Actualiser » inactif pendant le délai, puis relance même après 401', () async {
      final OfferEnv env = emptyEnv();
      await env.start();
      env.gateway.loadError = const ApiProblem(status: 401, retryAfter: Duration(seconds: 30));
      await env.controller.catchUp();
      expect(read(env).phase, OfferPhase.loadFailed);
      expect(read(env).retryWait, isTrue);

      env.gateway.loadError = null;
      env.gateway.current = pendingOffer();
      await env.controller.reload();
      expect(env.gateway.loadCount, 2, reason: 'délai en cours : aucune lecture');
      expect(read(env).phase, OfferPhase.loadFailed);

      env.now = demoNow.add(const Duration(seconds: 31));
      env.controller.tick();
      expect(read(env).retryWait, isFalse);
      await env.controller.reload();
      expect(env.gateway.loadCount, 3);
      expect(read(env).phase, OfferPhase.offered);
    });

    test('réponse : boutons inactifs et renvoi suspendus jusqu\'à son terme, même clé ensuite', () async {
      final OfferEnv env = OfferEnv();
      env.gateway.acceptResults.add(
        const OfferAnswerRetry(offline: false, retryAfter: Duration(seconds: 20)),
      );
      await env.start();

      await env.controller.accept();

      expect(read(env).acceptPending, isTrue);
      expect(read(env).retryWait, isTrue);
      expect(read(env).canAccept, isFalse);
      expect(read(env).canDecline, isFalse);

      // Un appui pendant l'attente ne part pas.
      await env.controller.accept();
      expect(env.gateway.accepts.length, 1);

      await env.advance(19);
      expect(read(env).retryWait, isTrue);
      expect(env.gateway.accepts.length, 1);

      await env.advance(1);
      expect(read(env).retryWait, isFalse);
      expect(read(env).canAccept, isTrue);
      expect(env.gateway.accepts.length, 1);

      // Le rejeu automatique reprend, avec la même clé.
      await env.advance(5);
      expect(env.gateway.accepts.length, 2);
      expect(env.gateway.accepts[1].$2, env.gateway.accepts[0].$2);
      expect(read(env).phase, OfferPhase.accepted);
    });

    test('refus renvoyé avec Retry-After : « Refuser » attend aussi', () async {
      final OfferEnv env = OfferEnv();
      env.gateway.declineResults.add(
        const OfferAnswerRetry(offline: false, retryAfter: Duration(seconds: 5)),
      );
      await env.start();

      await env.controller.decline();
      expect(read(env).retryWait, isTrue);
      expect(read(env).canDecline, isFalse);

      await env.controller.decline();
      expect(env.gateway.declines.length, 1);

      await env.advance(5);
      expect(read(env).canDecline, isTrue);
      await env.controller.decline();
      expect(env.gateway.declines.length, 2);
      expect(env.gateway.declines[1].$2, env.gateway.declines[0].$2);
    });
  });

  group('acceptation en suspens : le rattrapage ne conclut pas', () {
    /// Acceptation partie sans réponse (5xx), réseau présent : le cœur a pu l'enregistrer.
    Future<OfferEnv> pending() async {
      final OfferEnv env = OfferEnv();
      env.gateway.acceptResults.add(const OfferAnswerRetry(offline: false));
      await env.start();
      await env.controller.accept();
      expect(read(env).acceptPending, isTrue);
      return env;
    }

    test('204 : ni « plus disponible » ni « aucune proposition », puis le rejeu tranche', () async {
      final OfferEnv env = await pending();
      env.gateway.current = null;

      await env.controller.catchUp();
      await env.controller.reload();

      expect(read(env).phase, OfferPhase.offered);
      expect(read(env).acceptPending, isTrue);
      expect(read(env).canDecline, isFalse);

      await env.controller.accept();
      expect(read(env).phase, OfferPhase.accepted);
      expect(env.gateway.accepts[1].$2, env.gateway.accepts[0].$2);
    });

    test('panne de lecture, 401 compris : la proposition et la clé restent', () async {
      final OfferEnv env = await pending();
      for (final Object error in <Object>[
        const NetworkUnavailable(NetworkFailure.unreachable),
        const ApiProblem(status: 401),
        StateError('panne'),
      ]) {
        env.gateway.loadError = error;
        await env.controller.catchUp();
        expect(read(env).phase, OfferPhase.offered, reason: '$error');
        expect(read(env).acceptPending, isTrue, reason: '$error');
      }
      env.gateway.loadError = null;
      await env.controller.accept();
      expect(env.gateway.accepts[1].$2, env.gateway.accepts[0].$2);
    });

    test('proposition encore en attente mais échéance passée : pas de « délai écoulé »', () async {
      final OfferEnv env = await pending();
      env.now = demoNow.add(const Duration(minutes: 10));
      env.gateway.current = CurrentOffer(
        offer: DispatchOffer.tryParse(offerJson())!,
        serverTime: env.now,
      );

      await env.controller.catchUp();

      expect(read(env).phase, OfferPhase.offered);
      expect(read(env).acceptPending, isTrue);
      expect(read(env).remaining, Duration.zero);
    });

    test('une autre proposition ne remplace pas celle dont la réponse est en suspens', () async {
      final OfferEnv env = await pending();
      env.gateway.current = pendingOffer(id: '0192b6f5-aaaa-7000-8000-00000000000a');

      await env.controller.catchUp();

      expect(read(env).offer!.id, demoOfferId);
      expect(read(env).acceptPending, isTrue);
      await env.controller.accept();
      expect(env.gateway.accepts[1].$1, demoOfferId);
      expect(env.gateway.accepts[1].$2, env.gateway.accepts[0].$2);
    });
  });

  group('exception imprévue sur « Accepter »', () {
    test('l\'acceptation reste en suspens : pas de délai écoulé, même clé rejouée', () async {
      final OfferEnv env = OfferEnv();
      await env.start();
      env.gateway.answerError = StateError('panne');

      await env.controller.accept();

      expect(read(env).acceptPending, isTrue);
      expect(read(env).canDecline, isFalse);
      env.now = demoNow.add(const Duration(minutes: 1));
      env.controller.tick();
      await pumpEventQueue();
      expect(read(env).phase, OfferPhase.offered, reason: 'pas de « délai écoulé »');
      expect(read(env).outcome, isNull);

      env.gateway.answerError = null;
      await env.controller.accept();
      expect(read(env).phase, OfferPhase.accepted);
      expect(env.gateway.accepts.length, 2);
      expect(env.gateway.accepts[1].$2, env.gateway.accepts[0].$2);
    });

    test('un refus qui lève une exception ne met rien en suspens', () async {
      final OfferEnv env = OfferEnv();
      await env.start();
      env.gateway.answerError = StateError('panne');

      await env.controller.decline();

      expect(read(env).acceptPending, isFalse);
      expect(read(env).phase, OfferPhase.offered);
    });
  });

  group('clé d\'idempotence', () {
    test('gardée par le contrôleur : relue puis rejouée, la même clé repart', () async {
      final OfferEnv env = OfferEnv();
      env.gateway.acceptResults.add(const OfferAnswerRetry(offline: false));
      await env.start();
      await env.controller.accept();

      // L'écran n'a aucune part dans la clé : une relecture ne la change pas.
      await env.controller.catchUp();
      await env.controller.accept();

      expect(env.gateway.accepts.length, 2);
      expect(env.gateway.accepts[1].$2, env.gateway.accepts[0].$2);
    });

    test('mémoire seulement : aucun stockage dans le dossier de la course proposée', () {
      for (final String name in <String>[
        'offer_controller.dart',
        'offer_host.dart',
        'offer_state.dart',
      ]) {
        final String source = File('lib/features/offer/$name').readAsStringSync();
        for (final String storage in <String>[
          'SharedPreferences',
          'FlutterSecureStorage',
          'drift',
          'File(',
          'sqflite',
        ]) {
          expect(source.contains(storage), isFalse, reason: '$name : $storage');
        }
      }
    });
  });
}
