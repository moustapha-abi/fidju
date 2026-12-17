// `containsSemantics` est déclaré obsolète au profit de `isSemantics` ; la migration est à faire
// avec le reste des tests de l'app quand elle sera décidée.
// ignore_for_file: deprecated_member_use

import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:go_router/go_router.dart';
import 'package:passager/features/rating/rate_gateway.dart';
import 'package:passager/features/rating/rate_models.dart';
import 'package:passager/features/ride/price/xof_format.dart';
import 'package:passager/features/ride/tracking/tracking_route.dart';
import 'package:passager/l10n/generated/app_localizations.dart';

import '../../support/capture_fonts.dart';
import 'rate_fakes.dart';

/// Écran « Course payée » avec la note (proposition 62 du design). Notes et commentaires des
/// essais sont fictifs.
void main() {
  final AppLocalizations fr = frTexts();
  late FakeRateGateway gateway;

  // Vraie police Outfit : les tests utilisent sinon Ahem, dont chaque lettre est aussi large
  // que le corps ; les mesures à 130 % portent sur la vraie mise en page.
  setUpAll(loadCaptureFonts);

  setUp(() => gateway = FakeRateGateway());

  /// Pose 4 étoiles.
  Future<void> rateFour(WidgetTester tester) => pickStars(tester, 4);

  group('sans étoile', () {
    testWidgets('titres, étoiles, champ, avertissement et boutons ; pas de logo', (
      WidgetTester tester,
    ) async {
      await pumpRate(tester, gateway: gateway);

      expect(find.text(fr.trackingPaidTitle), findsOneWidget);
      expect(find.text(fr.trackingPaidText), findsOneWidget);
      expect(find.text(fr.rateTitle), findsOneWidget);
      expect(find.text(fr.rateNoStar), findsOneWidget);
      expect(find.text(fr.rateCommentLabel), findsOneWidget);
      expect(find.text(fr.rateCommentCounter('0')), findsOneWidget);
      // L'avertissement est dessiné mot pour mot.
      expect(
        fr.rateCommentNotice,
        'FIDJU peut lire votre commentaire. Le chauffeur ne le voit pas dans son application, '
        'mais il peut demander à le connaître. N’écrivez ni nom, ni numéro de téléphone, ni '
        'détail de santé.',
      );
      expect(find.text(fr.rateCommentNotice), findsOneWidget);
      expect(find.text(fr.rateSend), findsOneWidget);
      expect(find.text(fr.trackingBackHome), findsOneWidget);
      expect(find.byType(FidjuLogo), findsNothing);
      expect(find.byKey(const ValueKey<String>('rate-offline')), findsNothing);
    });

    testWidgets('envoi inactif, la ligne d\'état dit pourquoi, on peut repartir sans noter', (
      WidgetTester tester,
    ) async {
      await pumpRate(tester, gateway: gateway);

      expect(isActive(tester, sendKey), isFalse);
      expect(isActive(tester, backKey), isTrue);
      expect(statusText(tester), fr.rateChoose);
      expect(gateway.sent, isEmpty);
    });

    testWidgets('un commentaire sans étoile ne part pas', (WidgetTester tester) async {
      await pumpRate(tester, gateway: gateway);

      await typeComment(tester, 'Course rapide.');

      expect(isActive(tester, sendKey), isFalse);
      expect(find.text(fr.rateCommentCounter('14')), findsOneWidget);
      await tapKey(tester, sendKey);
      expect(gateway.sent, isEmpty);
    });

    testWidgets('cinq étoiles de 56 dp, boutons de 60 dp, 8 dp entre deux étoiles', (
      WidgetTester tester,
    ) async {
      await pumpRate(tester, gateway: gateway);

      for (int n = 1; n <= 5; n++) {
        final Size size = tester.getSize(starFinder(n));
        expect(size.width, greaterThanOrEqualTo(56), reason: 'étoile $n');
        expect(size.height, greaterThanOrEqualTo(56), reason: 'étoile $n');
        if (n > 1) {
          final double gap =
              tester.getRect(starFinder(n)).left - tester.getRect(starFinder(n - 1)).right;
          expect(gap, 8, reason: 'entre $n et ${n - 1}');
        }
      }
      for (final Key key in <Key>[sendKey, backKey]) {
        final Size size = tester.getSize(
          find.descendant(of: find.byKey(key), matching: find.byType(TextButton)),
        );
        expect(size.height, greaterThanOrEqualTo(60));
      }
      expect(find.byIcon(Icons.star_rounded), findsNothing);
    });

    testWidgets('sémantique : cinq boutons radio « n étoile(s) sur 5 », aucun coché', (
      WidgetTester tester,
    ) async {
      final SemanticsHandle semantics = tester.ensureSemantics();
      await pumpRate(tester, gateway: gateway);

      for (int n = 1; n <= 5; n++) {
        expect(
          tester.getSemantics(starFinder(n)),
          containsSemantics(
            label: fr.rateStars(n),
            hasCheckedState: true,
            isChecked: false,
            isInMutuallyExclusiveGroup: true,
            hasEnabledState: true,
            isEnabled: true,
          ),
          reason: 'étoile $n',
        );
      }
      expect(fr.rateStars(1), '1 étoile sur 5');
      expect(fr.rateStars(4), '4 étoiles sur 5');
      expect(
        tester.getSemantics(find.byKey(valueKey)),
        containsSemantics(isLiveRegion: true, label: fr.rateNoStar),
      );
      expect(
        tester.getSemantics(find.byKey(statusKey)),
        containsSemantics(isLiveRegion: true, label: fr.rateChoose),
      );
      expect(
        tester.getSemantics(find.byKey(sendKey)),
        containsSemantics(isButton: true, hasEnabledState: true, isEnabled: false),
      );
      expect(
        tester.getSemantics(find.byKey(titleKey)),
        containsSemantics(isHeader: true, label: fr.rateTitle),
      );
      // Le champ porte son libellé et l'avertissement (lu avec lui, pas deux fois).
      expect(
        tester.getSemantics(find.byKey(commentKey)),
        containsSemantics(isTextField: true, label: fr.rateCommentLabel, hint: fr.rateCommentNotice),
      );
      semantics.dispose();
    });
  });

  testWidgets('le champ coupe la correction et les suggestions du clavier', (
    WidgetTester tester,
  ) async {
    await pumpRate(tester, gateway: gateway);

    final TextField field = tester.widget<TextField>(find.byKey(commentKey));
    expect(field.autocorrect, isFalse);
    expect(field.enableSuggestions, isFalse);
    expect(field.enableIMEPersonalizedLearning, isFalse);
  });

  testWidgets('champ : gris clair au repos et vide, blanc à contour noir rempli, gris verrouillé', (
    WidgetTester tester,
  ) async {
    Color? fill() => tester
        .widget<TextField>(find.byKey(commentKey))
        .decoration!
        .fillColor;
    gateway.answer = () => const RateUnconfirmed(RateDoubtCause.network);
    await pumpRate(tester, gateway: gateway);

    expect(fill(), FidjuColors.gray50);
    await rateFour(tester);
    await typeComment(tester, 'Bien.');
    expect(fill(), FidjuColors.white);
    await tapKey(tester, sendKey);
    expect(isFieldLocked(tester), isTrue);
    expect(fill(), FidjuColors.gray50);
  });

  group('étoiles choisies', () {
    testWidgets('4 étoiles : valeur écrite, 4 pleines, envoi actif, « Votre note sera envoyée »', (
      WidgetTester tester,
    ) async {
      await pumpRate(tester, gateway: gateway);

      await rateFour(tester);

      expect(textOf(tester, valueKey), '4 étoiles sur 5');
      expect(
        find.descendant(of: find.byKey(starsKey), matching: find.byIcon(Icons.star_rounded)),
        findsNWidgets(4),
      );
      expect(isActive(tester, sendKey), isTrue);
      expect(statusText(tester), fr.rateReady);
      expect(gateway.sent, isEmpty);
    });

    testWidgets('1 étoile : « 1 étoile sur 5 » ; on peut changer d\'avis', (
      WidgetTester tester,
    ) async {
      await pumpRate(tester, gateway: gateway);

      await pickStars(tester, 1);
      expect(textOf(tester, valueKey), '1 étoile sur 5');
      await pickStars(tester, 5);
      expect(textOf(tester, valueKey), '5 étoiles sur 5');
    });

    testWidgets('sémantique : seule l\'étoile choisie est cochée', (WidgetTester tester) async {
      final SemanticsHandle semantics = tester.ensureSemantics();
      await pumpRate(tester, gateway: gateway);

      await rateFour(tester);

      for (int n = 1; n <= 5; n++) {
        expect(
          tester.getSemantics(starFinder(n)),
          containsSemantics(
            label: fr.rateStars(n),
            hasCheckedState: true,
            isChecked: n == 4,
            isInMutuallyExclusiveGroup: true,
          ),
          reason: 'étoile $n',
        );
      }
      expect(
        tester.getSemantics(find.byKey(sendKey)),
        containsSemantics(isButton: true, hasEnabledState: true, isEnabled: true),
      );
      semantics.dispose();
    });

    testWidgets('avec commentaire : compteur à jour, envoi avec note, commentaire et clé valide', (
      WidgetTester tester,
    ) async {
      await pumpRate(tester, gateway: gateway);
      await rateFour(tester);

      await typeComment(tester, 'Course rapide et sans histoire, merci.');
      expect(find.text(fr.rateCommentCounter('38')), findsOneWidget);
      await tapKey(tester, sendKey);

      expect(gateway.sent, hasLength(1));
      expect(gateway.sent.single.rideId, rideId);
      expect(gateway.sent.single.score, 4);
      expect(gateway.sent.single.comment, 'Course rapide et sans histoire, merci.');
      expect(IdempotencyKey.isValid(gateway.sent.single.key), isTrue);
    });

    testWidgets('commentaire blanc : la note part sans commentaire', (WidgetTester tester) async {
      await pumpRate(tester, gateway: gateway);
      await rateFour(tester);

      await typeComment(tester, '   ');
      await tapKey(tester, sendKey);

      expect(gateway.sent.single.comment, isNull);
    });

    testWidgets('1 000 caractères au plus, compteur « 1 000 / 1 000 »', (
      WidgetTester tester,
    ) async {
      await pumpRate(tester, gateway: gateway);
      await rateFour(tester);

      await typeComment(tester, 'a' * 1005);

      expect(find.text(fr.rateCommentCounter(formatXofNumber(1000))), findsOneWidget);
      await tapKey(tester, sendKey);
      expect(gateway.sent.single.comment, hasLength(1000));
    });
  });

  group('envoi', () {
    testWidgets('201 : « Note enregistrée », note rappelée, seul « Retour à l\'accueil »', (
      WidgetTester tester,
    ) async {
      await pumpRate(tester, gateway: gateway);
      await rateFour(tester);
      await typeComment(tester, 'Très confidentiel.');

      await tapKey(tester, sendKey);

      expect(textOf(tester, resultTitleKey), fr.rateSavedTitle);
      expect(textOf(tester, resultTextKey), fr.rateSavedText);
      expect(find.text(fr.rateSavedYours('4 étoiles sur 5')), findsOneWidget);
      expect(find.byKey(sendKey), findsNothing);
      expect(find.byKey(starsKey), findsNothing);
      expect(isActive(tester, backKey), isTrue);
      // L'écran ne rappelle pas le commentaire et ne promet rien sur le chauffeur.
      expect(find.textContaining('confidentiel'), findsNothing);
      expect(find.textContaining('chauffeur'), findsNothing);
    });

    testWidgets('envoi en cours : tout est verrouillé, « Envoi de la note… »', (
      WidgetTester tester,
    ) async {
      gateway.gate = Completer<void>();
      await pumpRate(tester, gateway: gateway);
      await rateFour(tester);
      await typeComment(tester, 'Bien.');

      await tapKey(tester, sendKey);

      expect(statusText(tester), fr.rateSending);
      expect(isActive(tester, sendKey), isFalse);
      expect(isActive(tester, backKey), isFalse);
      expect(isFieldLocked(tester), isTrue);
      await pickStars(tester, 1);
      expect(textOf(tester, valueKey), '4 étoiles sur 5');
      expect(find.byType(CircularProgressIndicator), findsOneWidget);

      gateway.gate!.complete();
      await pumpFrames(tester);
      expect(textOf(tester, resultTitleKey), fr.rateSavedTitle);
    });

    testWidgets('double toucher : un seul envoi', (WidgetTester tester) async {
      gateway.gate = Completer<void>();
      await pumpRate(tester, gateway: gateway);
      await rateFour(tester);

      await tapKey(tester, sendKey);
      await tapKey(tester, sendKey);

      expect(gateway.sent, hasLength(1));
      gateway.gate!.complete();
      await pumpFrames(tester);
    });

    for (final (RateDoubtCause cause, String Function(AppLocalizations) text) in <
      (RateDoubtCause, String Function(AppLocalizations))
    >[
      (RateDoubtCause.network, (AppLocalizations l) => l.rateUncertainNetwork),
      (RateDoubtCause.serverBusy, (AppLocalizations l) => l.rateUncertainServerBusy),
      (RateDoubtCause.inProgress, (AppLocalizations l) => l.rateUncertainInProgress),
    ]) {
      testWidgets('note non confirmée (${cause.name}) : verrouillée, renvoi sous la même clé', (
        WidgetTester tester,
      ) async {
        gateway.answer = () => RateUnconfirmed(cause);
        await pumpRate(tester, gateway: gateway);
        await rateFour(tester);
        await typeComment(tester, 'Bien.');

        await tapKey(tester, sendKey);

        expect(textOf(tester, titleKey), fr.rateUncertainTitle);
        expect(statusText(tester), text(fr));
        expect(find.text(fr.rateRetry), findsOneWidget);
        expect(find.text(fr.rateSend), findsNothing);
        expect(isFieldLocked(tester), isTrue);
        expect(isActive(tester, sendKey), isTrue);
        expect(isActive(tester, backKey), isTrue);
        // Étoiles et commentaire ne bougent plus : un autre contenu sous la même clé serait refusé.
        await pickStars(tester, 1);
        expect(textOf(tester, valueKey), '4 étoiles sur 5');

        gateway.answer = null;
        await tapKey(tester, sendKey);

        expect(gateway.sent, hasLength(2));
        expect(gateway.sent.first.key, gateway.sent.last.key);
        expect(gateway.sent.first.score, gateway.sent.last.score);
        expect(gateway.sent.first.comment, gateway.sent.last.comment);
        expect(textOf(tester, resultTitleKey), fr.rateSavedTitle);
      });
    }

    testWidgets('note non confirmée et sans réseau : texte qui dit d\'attendre le réseau', (
      WidgetTester tester,
    ) async {
      final FakeNetworkStatus network = FakeNetworkStatus();
      gateway.answer = () => const RateUnconfirmed(RateDoubtCause.network);
      await pumpRate(tester, gateway: gateway, network: network);
      await rateFour(tester);
      await tapKey(tester, sendKey);

      network.changes.add(false);
      await pumpFrames(tester);

      expect(statusText(tester), fr.rateUncertainOffline);
      expect(isActive(tester, sendKey), isFalse);
      expect(isActive(tester, backKey), isTrue);
    });
  });

  group('sans réseau', () {
    testWidgets('bandeau, bouton inactif, note non gardée ; la saisie reste possible', (
      WidgetTester tester,
    ) async {
      final FakeNetworkStatus network = FakeNetworkStatus()..online = false;
      await pumpRate(tester, gateway: gateway, network: network);

      await rateFour(tester);
      await typeComment(tester, 'Merci.');

      expect(find.byKey(const ValueKey<String>('rate-offline')), findsOneWidget);
      expect(find.text(fr.rateOfflineBanner), findsOneWidget);
      expect(statusText(tester), fr.rateOfflineNotice);
      expect(isActive(tester, sendKey), isFalse);
      expect(isActive(tester, backKey), isTrue);
      expect(textOf(tester, valueKey), '4 étoiles sur 5');
      await tapKey(tester, sendKey);
      expect(gateway.sent, isEmpty);

      // Le réseau revient : la même note peut partir.
      network.changes.add(true);
      await pumpFrames(tester);
      expect(isActive(tester, sendKey), isTrue);
      await tapKey(tester, sendKey);
      expect(gateway.sent, hasLength(1));
      expect(gateway.sent.single.score, 4);
    });

    testWidgets('le texte dit que la note n\'est pas gardée et ne promet aucun envoi différé', (
      WidgetTester tester,
    ) async {
      expect(fr.rateOfflineNotice, contains('Elle n’est pas gardée'));
      expect(fr.rateOfflineNotice.toLowerCase(), isNot(contains('retour du réseau')));
      expect(fr.rateOfflineNotice.toLowerCase(), isNot(contains('sera envoyée')));
    });
  });

  group('refus', () {
    testWidgets('409 déjà notée : titre et texte, ni modification ni seconde tentative', (
      WidgetTester tester,
    ) async {
      gateway.answer = () => const RateRefused(RateRefusal.alreadyRated);
      await pumpRate(tester, gateway: gateway);
      await rateFour(tester);

      await tapKey(tester, sendKey);

      expect(textOf(tester, resultTitleKey), fr.rateAlreadyTitle);
      expect(textOf(tester, resultTextKey), fr.rateAlreadyText);
      expect(find.byKey(sendKey), findsNothing);
      expect(find.byKey(starsKey), findsNothing);
      expect(find.text(fr.rateRetry), findsNothing);
      expect(find.text(fr.rateSavedTitle), findsNothing);
    });

    testWidgets('409 course non terminée : « Note impossible »', (WidgetTester tester) async {
      gateway.answer = () => const RateRefused(RateRefusal.notFinished);
      await pumpRate(tester, gateway: gateway);
      await rateFour(tester);

      await tapKey(tester, sendKey);

      expect(textOf(tester, resultTitleKey), fr.rateNotFinishedTitle);
      expect(textOf(tester, resultTextKey), fr.rateNotFinishedText);
    });

    for (final (RateRefusal refusal, String Function(AppLocalizations) text) in <
      (RateRefusal, String Function(AppLocalizations))
    >[
      (RateRefusal.sessionRequired, (AppLocalizations l) => l.rateRefusedSession),
      (RateRefusal.forbidden, (AppLocalizations l) => l.rateRefusedForbidden),
      (RateRefusal.notFound, (AppLocalizations l) => l.rateRefusedNotFound),
      (RateRefusal.refused, (AppLocalizations l) => l.rateRefusedOther),
    ]) {
      testWidgets('${refusal.name} : « Note refusée », la note n\'a pas été enregistrée', (
        WidgetTester tester,
      ) async {
        gateway.answer = () => RateRefused(refusal);
        await pumpRate(tester, gateway: gateway);
        await rateFour(tester);

        await tapKey(tester, sendKey);

        expect(textOf(tester, resultTitleKey), fr.rateRefusedTitle);
        expect(textOf(tester, resultTextKey), text(fr));
        expect(textOf(tester, resultTextKey), contains('n’a pas été enregistrée'));
        expect(find.byKey(sendKey), findsNothing);
      });
    }

    for (final (RateRefusal refusal, String Function(AppLocalizations) text) in <
      (RateRefusal, String Function(AppLocalizations))
    >[
      (RateRefusal.sessionRequired, (AppLocalizations l) => l.rateResentSession),
      (RateRefusal.forbidden, (AppLocalizations l) => l.rateResentForbidden),
      (RateRefusal.notFound, (AppLocalizations l) => l.rateResentNotFound),
      (RateRefusal.refused, (AppLocalizations l) => l.rateResentOther),
    ]) {
      testWidgets('${refusal.name} reçu au renvoi : « Note non confirmée », jamais « pas enregistrée »', (
        WidgetTester tester,
      ) async {
        gateway.answer = () => const RateUnconfirmed(RateDoubtCause.network);
        await pumpRate(tester, gateway: gateway);
        await rateFour(tester);
        await tapKey(tester, sendKey);

        gateway.answer = () => RateRefused(refusal);
        await tapKey(tester, sendKey);

        expect(textOf(tester, resultTitleKey), fr.rateUncertainTitle);
        expect(textOf(tester, resultTextKey), text(fr));
        expect(textOf(tester, resultTextKey), contains('Votre premier envoi a peut-être été enregistré'));
        expect(textOf(tester, resultTextKey), isNot(contains('n’a pas été enregistrée')));
        expect(find.text(fr.rateSavedTitle), findsNothing);
      });
    }

    testWidgets('409 déjà notée reçu au renvoi : garde son texte, vrai dans les deux cas', (
      WidgetTester tester,
    ) async {
      gateway.answer = () => const RateUnconfirmed(RateDoubtCause.inProgress);
      await pumpRate(tester, gateway: gateway);
      await rateFour(tester);
      await tapKey(tester, sendKey);

      gateway.answer = () => const RateRefused(RateRefusal.alreadyRated);
      await tapKey(tester, sendKey);

      expect(textOf(tester, resultTitleKey), fr.rateAlreadyTitle);
      expect(textOf(tester, resultTextKey), fr.rateAlreadyText);
    });

    testWidgets('409 course non terminée reçu au renvoi : pas de variante', (
      WidgetTester tester,
    ) async {
      gateway.answer = () => const RateUnconfirmed(RateDoubtCause.network);
      await pumpRate(tester, gateway: gateway);
      await rateFour(tester);
      await tapKey(tester, sendKey);

      gateway.answer = () => const RateRefused(RateRefusal.notFinished);
      await tapKey(tester, sendKey);

      expect(textOf(tester, resultTitleKey), fr.rateNotFinishedTitle);
      expect(textOf(tester, resultTextKey), fr.rateNotFinishedText);
    });

    testWidgets('aucun texte de refus n\'affirme « pas enregistrée » au renvoi', (
      WidgetTester tester,
    ) async {
      for (final String text in <String>[
        fr.rateResentSession,
        fr.rateResentForbidden,
        fr.rateResentNotFound,
        fr.rateResentOther,
        fr.rateAlreadyText,
      ]) {
        expect(text, isNot(contains('n’a pas été enregistrée')));
      }
    });
  });

  group('retour à l\'accueil', () {
    testWidgets('sans note : rien n\'est envoyé, aucune confirmation, retour à l\'accueil', (
      WidgetTester tester,
    ) async {
      await pumpRate(tester, gateway: gateway);

      await tapKey(tester, backKey);

      expect(gateway.sent, isEmpty);
      expect(find.text('accueil'), findsOneWidget);
      expect(find.byKey(starsKey), findsNothing);
    });

    testWidgets('avec étoiles et commentaire non envoyés : perdus, jamais reproposés', (
      WidgetTester tester,
    ) async {
      await pumpRate(tester, gateway: gateway);
      await rateFour(tester);
      await typeComment(tester, 'Pas envoyé.');

      await tapKey(tester, backKey);

      expect(gateway.sent, isEmpty);
      expect(find.text('accueil'), findsOneWidget);
      expect(find.textContaining('Pas envoyé'), findsNothing);
    });

    testWidgets('après « Note enregistrée » : retour à l\'accueil', (WidgetTester tester) async {
      await pumpRate(tester, gateway: gateway);
      await rateFour(tester);
      await tapKey(tester, sendKey);

      await tapKey(tester, backKey);

      expect(find.text('accueil'), findsOneWidget);
      expect(gateway.sent, hasLength(1));
    });

    testWidgets('note non confirmée : on peut repartir, rien d\'autre n\'est envoyé', (
      WidgetTester tester,
    ) async {
      gateway.answer = () => const RateUnconfirmed(RateDoubtCause.network);
      await pumpRate(tester, gateway: gateway);
      await rateFour(tester);
      await tapKey(tester, sendKey);

      await tapKey(tester, backKey);

      expect(find.text('accueil'), findsOneWidget);
      expect(gateway.sent, hasLength(1));
    });
  });

  group('fin de session', () {
    testWidgets('401 définitif pendant l\'envoi : prudent, puis « pas enregistrée » au refus', (
      WidgetTester tester,
    ) async {
      gateway.gate = Completer<void>();
      gateway.answer = () => const RateRefused(RateRefusal.sessionRequired);
      final ProviderContainer container = await pumpRate(tester, gateway: gateway);
      await rateFour(tester);
      await typeComment(tester, 'Fictif.');
      await tapKey(tester, sendKey);

      final FakeSession session = container.read(sessionControllerProvider.notifier) as FakeSession;
      await session.endBecause(SessionEndReason.unauthorized);
      await pumpFrames(tester);

      expect(textOf(tester, resultTitleKey), fr.rateUncertainTitle);
      expect(textOf(tester, resultTextKey), fr.rateResentSession);
      expect(find.byKey(starsKey), findsNothing);
      expect(find.byKey(commentKey), findsNothing);
      expect(find.textContaining('Fictif'), findsNothing);

      gateway.gate!.complete();
      await pumpFrames(tester);
      expect(textOf(tester, resultTitleKey), fr.rateRefusedTitle);
      expect(textOf(tester, resultTextKey), fr.rateRefusedSession);
      expect(textOf(tester, resultTextKey), contains('n’a pas été enregistrée'));

      await tapKey(tester, backKey);
      expect(find.text('accueil'), findsOneWidget);
    });

    testWidgets('compte désactivé : « Votre compte ne peut pas noter cette course »', (
      WidgetTester tester,
    ) async {
      final ProviderContainer container = await pumpRate(tester, gateway: gateway);
      await rateFour(tester);

      final FakeSession session = container.read(sessionControllerProvider.notifier) as FakeSession;
      await session.endBecause(SessionEndReason.accountDisabled);
      await pumpFrames(tester);

      expect(textOf(tester, resultTitleKey), fr.rateRefusedTitle);
      expect(textOf(tester, resultTextKey), fr.rateRefusedForbidden);
      expect(textOf(tester, resultTextKey), isNot(contains('Connectez-vous')));
    });

    testWidgets('la connexion ouverte par-dessus (ADR 0086) : le message est lu au retour', (
      WidgetTester tester,
    ) async {
      final ProviderContainer container = await pumpRate(tester, gateway: gateway);
      await rateFour(tester);
      final FakeSession session = container.read(sessionControllerProvider.notifier) as FakeSession;
      await session.endBecause(SessionEndReason.unauthorized);
      await pumpFrames(tester);

      // `sessionEndLoginProvider` pousse l'écran du numéro dès l'image suivante.
      final GoRouter router = GoRouter.of(tester.element(find.byType(Scaffold).first));
      unawaited(router.push<void>('/'));
      await pumpFrames(tester);
      expect(find.text('accueil'), findsOneWidget);

      router.pop();
      await pumpFrames(tester);
      expect(textOf(tester, resultTitleKey), fr.rateRefusedTitle);
      expect(textOf(tester, resultTextKey), fr.rateRefusedSession);
    });

    testWidgets('session terminée après une note non confirmée : variante prudente', (
      WidgetTester tester,
    ) async {
      gateway.answer = () => const RateUnconfirmed(RateDoubtCause.network);
      final ProviderContainer container = await pumpRate(tester, gateway: gateway);
      await rateFour(tester);
      await tapKey(tester, sendKey);

      final FakeSession session = container.read(sessionControllerProvider.notifier) as FakeSession;
      await session.endBecause(SessionEndReason.unauthorized);
      await pumpFrames(tester);

      expect(textOf(tester, resultTitleKey), fr.rateUncertainTitle);
      expect(textOf(tester, resultTextKey), fr.rateResentSession);
      expect(textOf(tester, resultTextKey), isNot(contains('n’a pas été enregistrée')));
    });
  });

  group('retour système', () {
    Future<void> systemBack(WidgetTester tester) async {
      await tester.binding.handlePopRoute();
      await pumpFrames(tester);
    }

    testWidgets('en saisie : comme « Retour à l\'accueil », puis /suivi ne repropose rien', (
      WidgetTester tester,
    ) async {
      await pumpRate(tester, gateway: gateway);
      await rateFour(tester);
      await typeComment(tester, 'Pas envoyé.');

      await systemBack(tester);

      expect(find.text('accueil'), findsOneWidget);
      expect(gateway.sent, isEmpty);
      GoRouter.of(tester.element(find.byType(Scaffold).first)).go(trackingRoutePath);
      await pumpFrames(tester);
      expect(find.byKey(starsKey), findsNothing);
      expect(find.byKey(commentKey), findsNothing);
      expect(find.text(fr.rateTitle), findsNothing);
    });

    testWidgets('après « Note enregistrée » : retour à l\'accueil', (WidgetTester tester) async {
      await pumpRate(tester, gateway: gateway);
      await rateFour(tester);
      await tapKey(tester, sendKey);

      await systemBack(tester);

      expect(find.text('accueil'), findsOneWidget);
    });

    testWidgets('note refusée ou non confirmée : retour à l\'accueil', (WidgetTester tester) async {
      gateway.answer = () => const RateUnconfirmed(RateDoubtCause.network);
      await pumpRate(tester, gateway: gateway);
      await rateFour(tester);
      await tapKey(tester, sendKey);

      await systemBack(tester);

      expect(find.text('accueil'), findsOneWidget);
      expect(gateway.sent, hasLength(1));
    });

    testWidgets('pendant l\'envoi : bloqué', (WidgetTester tester) async {
      gateway.gate = Completer<void>();
      await pumpRate(tester, gateway: gateway);
      await rateFour(tester);
      await tapKey(tester, sendKey);

      await systemBack(tester);

      expect(find.text('accueil'), findsNothing);
      expect(find.byKey(starsKey), findsOneWidget);
      gateway.gate!.complete();
      await pumpFrames(tester);
    });
  });

  group('autres étapes de la course', () {
    for (final String status in <String>['TERMINEE', 'ACCEPTEE', 'EN_COURSE', 'ANNULEE']) {
      testWidgets('$status : pas de note', (WidgetTester tester) async {
        await pumpRate(tester, gateway: gateway, status: status);

        expect(find.byKey(starsKey), findsNothing);
        expect(find.byKey(commentKey), findsNothing);
        expect(find.text(fr.rateTitle), findsNothing);
      });
    }
  });

  group('clavier ouvert', () {
    testWidgets('champ visible au-dessus du clavier, « Envoyer et terminer » en dessous, ligne prête et retour masqués', (
      WidgetTester tester,
    ) async {
      await pumpRate(tester, gateway: gateway, keyboard: 300);
      await rateFour(tester);
      await typeComment(tester, 'Course rapide et sans histoire, merci.');

      await tester.tap(find.byKey(commentKey));
      await pumpFrames(tester);

      final Rect field = tester.getRect(find.byKey(commentKey));
      final Rect send = tester.getRect(find.byKey(sendKey));
      expect(field.top, greaterThanOrEqualTo(0));
      expect(field.bottom, lessThanOrEqualTo(send.top));
      expect(send.bottom, lessThanOrEqualTo(800 - 300));
      expect(find.byKey(statusKey), findsNothing);
      expect(find.byKey(backKey), findsNothing);
      expect(find.text(fr.rateReady), findsNothing);
      expect(isActive(tester, sendKey), isTrue);
      expect(tester.takeException(), isNull);
    });

    testWidgets('la ligne d\'état qui explique le bouton inactif reste visible', (
      WidgetTester tester,
    ) async {
      await pumpRate(tester, gateway: gateway, keyboard: 300);

      await tester.tap(find.byKey(commentKey));
      await pumpFrames(tester);

      expect(find.byKey(statusKey), findsOneWidget);
      expect(statusText(tester), fr.rateChoose);
      expect(find.byKey(backKey), findsNothing);
      expect(
        tester.getRect(find.byKey(commentKey)).bottom,
        lessThanOrEqualTo(tester.getRect(find.byKey(statusKey)).top),
      );
    });

    testWidgets('l\'avertissement est au-dessus du champ ; le champ est entièrement visible', (
      WidgetTester tester,
    ) async {
      await pumpRate(tester, gateway: gateway, keyboard: 300);
      await rateFour(tester);

      await tester.tap(find.byKey(commentKey));
      await pumpFrames(tester);

      final Rect notice = tester.getRect(find.byKey(const ValueKey<String>('rate-notice')));
      final Rect field = tester.getRect(find.byKey(commentKey));
      expect(notice.bottom, lessThanOrEqualTo(field.top));
      expect(notice.top, greaterThanOrEqualTo(0));
      // 24 dp de marge sous le champ, avant la ligne d'état ou le bouton.
      expect(tester.getRect(find.byKey(sendKey)).top - field.bottom, greaterThanOrEqualTo(24));
    });

    testWidgets('à la fermeture du clavier, la ligne d\'état et « Retour à l\'accueil » reviennent', (
      WidgetTester tester,
    ) async {
      await pumpRate(tester, gateway: gateway);
      await rateFour(tester);
      await tester.tap(find.byKey(commentKey));
      await pumpFrames(tester);
      expect(find.byKey(backKey), findsOneWidget);

      tester.view.viewInsets = const FakeViewPadding(bottom: 300);
      addTearDown(tester.view.resetViewInsets);
      await pumpFrames(tester);
      expect(find.byKey(backKey), findsNothing);
      expect(find.byKey(statusKey), findsNothing);

      tester.view.resetViewInsets();
      await pumpFrames(tester);
      expect(find.byKey(backKey), findsOneWidget);
      expect(statusText(tester), fr.rateReady);
    });

    testWidgets('avec du texte, le commentaire est conservé quand le clavier se ferme', (
      WidgetTester tester,
    ) async {
      await pumpRate(tester, gateway: gateway);
      await rateFour(tester);
      await typeComment(tester, 'Gardé à l\'écran.');

      tester.view.viewInsets = const FakeViewPadding(bottom: 300);
      addTearDown(tester.view.resetViewInsets);
      await pumpFrames(tester);
      tester.view.resetViewInsets();
      await pumpFrames(tester);

      expect(tester.widget<TextField>(find.byKey(commentKey)).controller!.text, 'Gardé à l\'écran.');
    });
  });

  group('texte agrandi à 130 %', () {
    const double scale = 1.3;

    void expectFits(WidgetTester tester, {bool status = true}) {
      expect(tester.takeException(), isNull);
      expect(fitsInFrame(tester, find.byKey(sendKey)), isTrue);
      expect(fitsInFrame(tester, find.byKey(backKey)), isTrue);
      if (status) expect(fitsInFrame(tester, find.byKey(statusKey)), isTrue);
    }

    testWidgets('aucune étoile : rien ne déborde, les étoiles se touchent', (
      WidgetTester tester,
    ) async {
      await pumpRate(tester, gateway: gateway, textScale: scale);

      expectFits(tester);
      expect(fitsInFrame(tester, find.byKey(starsKey)), isTrue);
      await pickStars(tester, 5);
      expect(textOf(tester, valueKey), '5 étoiles sur 5');
      expectFits(tester);
    });

    testWidgets('le champ se rend visible en faisant défiler la zone, boutons fixés', (
      WidgetTester tester,
    ) async {
      await pumpRate(tester, gateway: gateway, textScale: scale);
      await rateFour(tester);

      await tester.ensureVisible(find.byKey(commentKey));
      await tester.pump();

      expect(
        tester.getRect(find.byKey(commentKey)).bottom,
        lessThanOrEqualTo(tester.getRect(find.byKey(statusKey)).top),
      );
      expectFits(tester);
    });

    testWidgets('clavier ouvert : champ et envoi visibles au-dessus du clavier', (
      WidgetTester tester,
    ) async {
      await pumpRate(tester, gateway: gateway, textScale: scale, keyboard: 300);
      await rateFour(tester);

      await tester.tap(find.byKey(commentKey));
      await pumpFrames(tester);

      expect(tester.takeException(), isNull);
      final Rect field = tester.getRect(find.byKey(commentKey));
      expect(field.top, greaterThanOrEqualTo(0));
      expect(field.bottom, lessThanOrEqualTo(tester.getRect(find.byKey(sendKey)).top));
      expect(tester.getRect(find.byKey(sendKey)).bottom, lessThanOrEqualTo(500));
    });

    testWidgets('sans réseau : bandeau, texte long et boutons tiennent', (
      WidgetTester tester,
    ) async {
      final FakeNetworkStatus network = FakeNetworkStatus()..online = false;
      await pumpRate(tester, gateway: gateway, network: network, textScale: scale);

      expectFits(tester);
      expect(find.byKey(const ValueKey<String>('rate-offline')), findsOneWidget);
    });

    testWidgets('note non confirmée : rien ne déborde', (WidgetTester tester) async {
      gateway.answer = () => const RateUnconfirmed(RateDoubtCause.inProgress);
      await pumpRate(tester, gateway: gateway, textScale: scale);
      await rateFour(tester);

      await tapKey(tester, sendKey);

      expectFits(tester);
    });

    testWidgets('note enregistrée : rien ne déborde', (WidgetTester tester) async {
      await pumpRate(tester, gateway: gateway, textScale: scale);
      await rateFour(tester);
      await tapKey(tester, sendKey);
      expect(tester.takeException(), isNull);
      expect(fitsInFrame(tester, find.byKey(backKey)), isTrue);
    });

    testWidgets('refus déjà notée : rien ne déborde', (WidgetTester tester) async {
      gateway.answer = () => const RateRefused(RateRefusal.alreadyRated);
      await pumpRate(tester, gateway: gateway, textScale: scale);
      await rateFour(tester);

      await tapKey(tester, sendKey);

      expect(tester.takeException(), isNull);
      expect(fitsInFrame(tester, find.byKey(backKey)), isTrue);
    });

    testWidgets('texte à 200 % : le pied défile au lieu de déborder', (WidgetTester tester) async {
      final FakeNetworkStatus network = FakeNetworkStatus()..online = false;
      await pumpRate(tester, gateway: gateway, network: network, textScale: 2);

      expect(tester.takeException(), isNull);
      await tester.ensureVisible(find.byKey(backKey));
      await tester.pump();
      expect(fitsInFrame(tester, find.byKey(backKey)), isTrue);
    });
  });
}
