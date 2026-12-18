import 'dart:async';

import 'package:chauffeur/features/offer/offer_controller.dart';
import 'package:chauffeur/features/offer/offer_gateway.dart';
import 'package:chauffeur/features/offer/offer_models.dart';
import 'package:chauffeur/features/offer/offer_state.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import 'offer_fakes.dart';

/// Acceptation qui n'est certainement pas partie (`OfferAnswerRetry.neverRecorded` : point de
/// jeton de Keycloak en panne, issue #699) : la clé est gardée pour le renvoi, mais ce n'est
/// pas une acceptation « en suspens ». La proposition se comporte comme avant le geste.
void main() {
  const OfferAnswerRetry neverRecorded = OfferAnswerRetry(offline: false, neverRecorded: true);
  const String otherOfferId = '0192b6f5-aaaa-7000-8000-00000000000a';

  OfferState read(OfferEnv env) => env.container.read(offerControllerProvider);

  CurrentOffer other() => CurrentOffer(
    offer: DispatchOffer.tryParse(offerJson(extra: <String, Object?>{'id': otherOfferId}))!,
  );

  /// Environnement où la première acceptation n'est pas partie.
  Future<OfferEnv> notSent({List<OfferAnswerResult> before = const <OfferAnswerResult>[]}) async {
    final OfferEnv env = OfferEnv();
    env.gateway.acceptResults
      ..addAll(before)
      ..add(neverRecorded);
    await env.start();
    for (int i = 0; i < before.length; i++) {
      await env.controller.accept();
    }
    await env.controller.accept();
    return env;
  }

  group('acceptation qui n\'est pas partie', () {
    test('état : proposition ouverte, pas de suspens, « Refuser » actif, clé gardée', () async {
      final OfferEnv env = await notSent();

      expect(read(env).phase, OfferPhase.offered);
      expect(read(env).failure, OfferFailure.serverBusy);
      expect(read(env).acceptPending, isFalse);
      expect(read(env).canAccept, isTrue);
      expect(read(env).canDecline, isTrue);
    });

    test('tick() répété : aucun renvoi sans geste du chauffeur', () async {
      final OfferEnv env = await notSent();

      await env.advance(20);

      expect(env.gateway.accepts, hasLength(1));
      expect(read(env).acceptPending, isFalse);
    });

    test('même proposition relue : ni suspens, ni texte « envoyée », ni rejeu', () async {
      final OfferEnv env = await notSent();

      await env.controller.reload();
      await env.advance(10);

      expect(read(env).phase, OfferPhase.offered);
      expect(read(env).acceptPending, isFalse);
      expect(read(env).canDecline, isTrue);
      expect(env.gateway.accepts, hasLength(1));
      // Le renvoi par le chauffeur garde la même clé.
      await env.controller.accept();
      expect(env.gateway.accepts, hasLength(2));
      expect(env.gateway.accepts[1].$2, env.gateway.accepts[0].$2);
    });

    test('204 : la proposition n\'est plus en attente, elle est close', () async {
      final OfferEnv env = await notSent();
      env.gateway.current = null;

      await env.controller.reload();

      expect(read(env).phase, OfferPhase.none);
    });

    test('clôture en direct : la proposition est close', () async {
      final OfferEnv env = await notSent();

      env.controller.onLiveClosed(demoOfferId, 'EXPIRED');

      expect(read(env).phase, OfferPhase.expired);
      expect(read(env).acceptPending, isFalse);
    });

    test('autre proposition : présentée, sans suspens, et la clé gardée ne sert pas', () async {
      final OfferEnv env = await notSent();
      env.gateway.current = other();

      await env.controller.reload();

      expect(read(env).offer!.id, otherOfferId);
      expect(read(env).acceptPending, isFalse);
      await env.controller.accept();
      expect(env.gateway.accepts.last.$1, otherOfferId);
      expect(env.gateway.accepts.last.$2, isNot(env.gateway.accepts.first.$2));
    });

    test('échéance locale : « délai écoulé », comme sans geste (rien n\'a pu être enregistré)', () async {
      final OfferEnv env = await notSent();

      await env.advance(31);

      expect(read(env).phase, OfferPhase.expired);
    });

    test('suspens déjà posé par un envoi précédent : il reste, clôture et relecture inchangées', () async {
      final OfferEnv env = await notSent(before: const <OfferAnswerResult>[OfferAnswerRetry(offline: false)]);

      expect(read(env).acceptPending, isTrue);
      expect(read(env).canDecline, isFalse);
      env.controller.onLiveClosed(demoOfferId, 'EXPIRED');
      expect(read(env).phase, OfferPhase.offered, reason: 'seul le rejeu tranche');
      await env.controller.reload();
      expect(read(env).acceptPending, isTrue);
    });
  });

  group('coupure du réseau avant le départ (renouvellement du jeton) : « sans réseau », rien d\'envoyé', () {
    const OfferAnswerRetry cutBeforeSend = OfferAnswerRetry(offline: true, neverRecorded: true);

    Future<OfferEnv> cut() async {
      final OfferEnv env = OfferEnv();
      env.gateway.acceptResults.add(cutBeforeSend);
      await env.start();
      await env.controller.accept();
      return env;
    }

    test('état : sans réseau, aucun suspens, aucun message d\'envoi, aucun rejeu automatique', () async {
      final OfferEnv env = await cut();

      expect(read(env).phase, OfferPhase.offered);
      expect(read(env).offline, isTrue);
      expect(read(env).acceptPending, isFalse);
      expect(read(env).failure, isNull);
      expect(read(env).canAccept, isFalse);

      env.network.online = false;
      await env.advance(20);
      expect(env.gateway.accepts, hasLength(1), reason: 'aucun renvoi sans geste du chauffeur');
      expect(read(env).acceptPending, isFalse);
    });

    test('réseau de retour : l\'indicateur se réaligne seul, le bouton revient, même clé au renvoi', () async {
      final OfferEnv env = await cut();
      expect(read(env).canAccept, isFalse);

      // L'état du réseau du téléphone dit « en ligne » : jamais de bouton grisé durablement.
      await env.advance(6);

      expect(read(env).offline, isFalse);
      expect(read(env).canAccept, isTrue);
      expect(read(env).canDecline, isTrue);
      expect(read(env).acceptPending, isFalse);
      expect(env.gateway.accepts, hasLength(1));
      await env.controller.accept();
      expect(env.gateway.accepts, hasLength(2));
      expect(env.gateway.accepts[1].$2, env.gateway.accepts[0].$2);
    });

    test('réseau réellement coupé : le bouton reste inactif, il revient dès le retour du réseau', () async {
      final OfferEnv env = await cut();
      env.network.online = false;

      await env.advance(10);
      expect(read(env).offline, isTrue);

      env.network.online = true;
      await env.advance(2);
      expect(read(env).offline, isFalse);
      expect(read(env).canAccept, isTrue);
    });

    test('suspens déjà posé par un envoi précédent : il reste', () async {
      final OfferEnv env = OfferEnv();
      env.gateway.acceptResults
        ..add(const OfferAnswerRetry(offline: false))
        ..add(cutBeforeSend);
      await env.start();
      await env.controller.accept();
      expect(read(env).acceptPending, isTrue);
      await env.controller.accept();

      expect(read(env).acceptPending, isTrue);
      expect(read(env).offline, isTrue);
    });

    testWidgets('texte : « Pas de réseau : vous ne pouvez pas répondre », jamais « Réponse envoyée »', (tester) async {
      final AppLocalizations fr = frTexts();
      final OfferEnv env = OfferEnv();
      env.gateway.acceptResults.add(cutBeforeSend);
      await pumpOffer(tester, env);

      await tester.tap(find.widgetWithText(TextButton, fr.offerAccept));
      await tester.pumpAndSettle();

      expect(find.text(fr.offerOfflineReason), findsOneWidget);
      expect(find.text(fr.offerAcceptPending), findsNothing);
      expect(find.text(fr.offerAcceptPendingOffline), findsNothing);
      expect(find.text(fr.offerNoticeServerBusy), findsNothing);
      expect(find.text(fr.offerVerify), findsNothing);
    });
  });

  group('acceptation en vol : comportement inchangé', () {
    test('clôture en direct, 204 et autre proposition attendent la réponse', () async {
      final OfferEnv env = OfferEnv();
      await env.start();
      env.gateway.gate = Completer<void>();
      final Future<void> sending = env.controller.accept();
      await pumpEventQueue();
      expect(read(env).phase, OfferPhase.sending);

      env.controller.onLiveClosed(demoOfferId, 'EXPIRED');
      expect(read(env).phase, OfferPhase.sending);
      env.gateway.current = null;
      await env.controller.reload();
      expect(read(env).phase, OfferPhase.sending);

      env.gateway.gate!.complete();
      await sending;
      expect(read(env).phase, OfferPhase.accepted);
    });
  });

  group('texte affiché', () {
    testWidgets('« Votre réponse n\'est pas partie », pas « Réponse envoyée », boutons actifs', (tester) async {
      final AppLocalizations fr = frTexts();
      final OfferEnv env = OfferEnv();
      env.gateway.acceptResults.add(neverRecorded);
      await pumpOffer(tester, env);

      await tester.tap(find.widgetWithText(TextButton, fr.offerAccept));
      await tester.pumpAndSettle();

      expect(find.text(fr.offerNoticeServerBusy), findsOneWidget);
      expect(find.text(fr.offerAcceptPending), findsNothing);
      expect(find.text(fr.offerAcceptPendingOffline), findsNothing);
      expect(tester.widget<TextButton>(find.widgetWithText(TextButton, fr.offerAccept)).onPressed, isNotNull);
      expect(tester.widget<TextButton>(find.widgetWithText(TextButton, fr.offerDecline)).onPressed, isNotNull);
      expect(find.text(fr.offerVerify), findsNothing);

      // Relue : le texte de panne disparaît, jamais « Réponse envoyée ».
      await env.controller.reload();
      await tester.pumpAndSettle();
      expect(find.text(fr.offerAcceptPending), findsNothing);
      expect(tester.widget<TextButton>(find.widgetWithText(TextButton, fr.offerDecline)).onPressed, isNotNull);
    });
  });
}
