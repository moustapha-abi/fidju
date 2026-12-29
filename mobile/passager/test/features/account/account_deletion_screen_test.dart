import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:passager/features/account/account_gateway.dart';
import 'package:passager/l10n/generated/app_localizations.dart';

import 'account_fakes.dart';

void main() {
  final AppLocalizations fr = lookupAppLocalizations(const Locale('fr'));
  late AccountRig rig;

  setUp(() => rig = AccountRig());

  group('entrée', () {
    testWidgets('« Compte » à un appui de l\'accueil, puis « Supprimer mon compte »', (
      WidgetTester tester,
    ) async {
      await pumpAccountApp(tester, rig);
      await openAccount(tester);

      expect(find.text('+221\u00a077\u00a0000\u00a000\u00a012'), findsOneWidget);
      expect(find.text(fr.accountDeleteEntry), findsOneWidget);
      expect(tester.getSize(byName('account-delete')).height, greaterThanOrEqualTo(48));
      expect(tester.getSize(byName('account-back')).height, greaterThanOrEqualTo(48));
      expect(tester.takeException(), isNull);
    });

    testWidgets('sans session, pas d\'entrée « Compte »', (WidgetTester tester) async {
      rig = AccountRig(signedIn: false);
      await pumpAccountApp(tester, rig);

      expect(byName('account-open'), findsNothing);
    });
  });

  group('confirmation', () {
    testWidgets('dit ce qui est supprimé, gardé, le délai et le caractère définitif, sans durée '
        'quand elles ne sont pas réglées', (WidgetTester tester) async {
      await pumpAccountApp(tester, rig);
      await openConfirmation(tester);

      for (final String text in <String>[
        fr.accountDeleteRemovedPhone,
        fr.accountDeleteRemovedName,
        fr.accountDeleteRemovedRides,
        fr.accountDeleteKeptReceipts,
        fr.accountDeleteDelayUnknown,
        fr.accountDeleteFinal,
      ]) {
        expect(find.text(text), findsOneWidget, reason: text);
      }
      expect(byName('account-deletion-status'), findsNothing);
      expect(tester.getSize(byName('account-deletion-confirm')).height, greaterThanOrEqualTo(48));
      expect(tester.getSize(byName('account-deletion-cancel')).height, greaterThanOrEqualTo(48));
      expect(rig.gateway.keys, isEmpty);
    });

    testWidgets('affiche les durées servies par le cœur', (WidgetTester tester) async {
      rig.gateway.termsAnswer = const DeletionTerms(processingDelayDays: 30, retentionMonths: 120);
      await pumpAccountApp(tester, rig);
      await openConfirmation(tester);

      expect(
        find.text(fr.accountDeleteKeptReceiptsFor(fr.accountDeleteYears(10))),
        findsOneWidget,
      );
      expect(find.text(fr.accountDeleteDelayWithin(fr.accountDeleteDays(30))), findsOneWidget);
    });

    testWidgets('« Annuler » revient à « Compte » sans rien envoyer', (WidgetTester tester) async {
      await pumpAccountApp(tester, rig);
      await openConfirmation(tester);
      await tapName(tester, 'account-deletion-cancel');

      expect(byName('account-delete'), findsOneWidget);
      expect(rig.gateway.keys, isEmpty);
      expect(rig.store.tokens, isNotNull);
    });
  });

  group('envoi et résultat', () {
    testWidgets('envoi en cours : boutons inactifs', (WidgetTester tester) async {
      rig.gateway.gate = Completer<void>();
      await pumpAccountApp(tester, rig);
      await openConfirmation(tester);
      await tapName(tester, 'account-deletion-confirm');

      expect(find.text(fr.accountDeleteSending), findsOneWidget);
      expect(isActive(tester, 'account-deletion-confirm'), isFalse);
      expect(isActive(tester, 'account-deletion-cancel'), isFalse);
      rig.gateway.gate!.complete();
      await frames(tester);
    });

    testWidgets('accepté : « Compte supprimé », session et données effacées, puis la connexion', (
      WidgetTester tester,
    ) async {
      rig.gateway.answers.add(const DeletionAccepted(delayDays: 30));
      await pumpAccountApp(tester, rig);
      await openConfirmation(tester);
      await tapName(tester, 'account-deletion-confirm');

      expect(find.text(fr.accountDeletedTitle), findsOneWidget);
      expect(find.text(fr.accountDeletedWithin(fr.accountDeleteDays(30))), findsOneWidget);
      expect(find.text(fr.accountDeleteKeptReceipts), findsOneWidget);
      expect(rig.store.tokens, isNull);
      expect(rig.store.lastUser, isNull);
      expect(rig.wiped, <String>[testUserId]);
      expect(rig.session.session, isA<SessionSignedOut>());

      await tapName(tester, 'account-deletion-login');

      expect(find.text(fr.loginPhoneTitle), findsOneWidget);
      expect(find.text(fr.loginSessionEndedBanner), findsNothing);
      expect(openPath(rig), '/connexion');
    });

    testWidgets('sans échéance : aucune durée inventée', (WidgetTester tester) async {
      await pumpAccountApp(tester, rig);
      await openConfirmation(tester);
      await tapName(tester, 'account-deletion-confirm');

      expect(find.text(fr.accountDeletedNoDelay), findsOneWidget);
    });

    testWidgets('le geste « retour » après la suppression mène à la connexion', (
      WidgetTester tester,
    ) async {
      await pumpAccountApp(tester, rig);
      await openConfirmation(tester);
      await tapName(tester, 'account-deletion-confirm');
      await tester.binding.handlePopRoute();
      await frames(tester);

      expect(find.text(fr.loginPhoneTitle), findsOneWidget);
    });
  });

  group('sans réseau', () {
    testWidgets('rien ne part, le bouton est inactif et l\'écran dit pourquoi', (
      WidgetTester tester,
    ) async {
      await pumpAccountApp(tester, rig);
      await openConfirmation(tester);
      rig.goOffline();
      await frames(tester);

      expect(find.text(fr.accountDeleteOffline), findsOneWidget);
      expect(isActive(tester, 'account-deletion-confirm'), isFalse);
      expect(isActive(tester, 'account-deletion-cancel'), isTrue);

      rig.goOnline();
      await frames(tester);
      expect(isActive(tester, 'account-deletion-confirm'), isTrue);
      // Rien n'a été gardé pour un envoi au retour du réseau.
      expect(rig.gateway.keys, isEmpty);
    });
  });

  group('erreurs', () {
    testWidgets('erreur du serveur : compte actif, réessayer avec la même clé', (
      WidgetTester tester,
    ) async {
      rig.gateway.answers.addAll(<DeletionResult>[
        const DeletionFailed(keyKept: true),
        const DeletionAccepted(),
      ]);
      await pumpAccountApp(tester, rig);
      await openConfirmation(tester);
      await tapName(tester, 'account-deletion-confirm');

      expect(find.text(fr.accountDeleteError), findsOneWidget);
      expect(find.text(fr.accountDeleteRetry), findsOneWidget);
      expect(find.text(fr.accountDeleteCancel), findsOneWidget);
      expect(rig.store.tokens, isNotNull);

      await tapName(tester, 'account-deletion-confirm');

      expect(rig.gateway.keys, hasLength(2));
      expect(rig.gateway.keys.toSet(), hasLength(1));
      expect(find.text(fr.accountDeletedTitle), findsOneWidget);
    });

    testWidgets('réponse non reçue : non confirmée, le doute reste après un aller-retour, renvoi '
        'avec la même clé', (WidgetTester tester) async {
      rig.gateway.answers.addAll(<DeletionResult>[
        const DeletionUnconfirmed(),
        const DeletionFailed(keyKept: true),
        const DeletionAccepted(),
      ]);
      await pumpAccountApp(tester, rig);
      await openConfirmation(tester);
      await tapName(tester, 'account-deletion-confirm');

      expect(find.text(fr.accountDeleteUncertain), findsOneWidget);
      expect(find.text(fr.accountDeleteBackToAccount), findsOneWidget);
      expect(find.text(fr.accountDeleteCancel), findsNothing);
      expect(find.text(fr.accountDeletedTitle), findsNothing);
      expect(rig.store.tokens, isNotNull);

      rig.goOffline();
      await frames(tester);
      expect(find.text(fr.accountDeleteUncertainOffline), findsOneWidget);
      rig.goOnline();
      await frames(tester);

      await tapName(tester, 'account-deletion-cancel');
      await tapName(tester, 'account-delete');
      expect(find.text(fr.accountDeleteUncertain), findsOneWidget);

      await tapName(tester, 'account-deletion-confirm');
      expect(find.text(fr.accountDeleteErrorDoubt), findsOneWidget);
      expect(find.text(fr.accountDeleteError), findsNothing);
      expect(find.text(fr.accountDeleteBackToAccount), findsOneWidget);

      await tapName(tester, 'account-deletion-confirm');
      expect(rig.gateway.keys, hasLength(3));
      expect(rig.gateway.keys.toSet(), hasLength(1));
      expect(find.text(fr.accountDeletedTitle), findsOneWidget);
    });

    for (final SessionEndReason reason in <SessionEndReason>[
      SessionEndReason.accountDisabled,
      SessionEndReason.refreshRejected,
      SessionEndReason.unauthorized,
    ]) {
      testWidgets('réponse non reçue puis fin de session (${reason.name}) : données effacées, '
          'écran du numéro, jamais « Compte supprimé »', (WidgetTester tester) async {
        rig.gateway.answers.add(const DeletionUnconfirmed());
        await pumpAccountApp(tester, rig);
        await openConfirmation(tester);
        await tapName(tester, 'account-deletion-confirm');

        await rig.endSession(reason);
        await frames(tester);

        expect(find.text(fr.loginPhoneTitle), findsOneWidget);
        expect(find.text(fr.accountDeletedTitle), findsNothing);
        expect(rig.wiped, <String>[testUserId]);
        expect(rig.store.tokens, isNull);
        expect(openPath(rig), '/connexion');
      });
    }

    testWidgets('fin de session pendant le renvoi : même effacement', (WidgetTester tester) async {
      rig.gateway.answers.addAll(<DeletionResult>[
        const DeletionUnconfirmed(),
        const DeletionFailed(keyKept: false),
      ]);
      await pumpAccountApp(tester, rig);
      await openConfirmation(tester);
      await tapName(tester, 'account-deletion-confirm');
      rig.gateway.during = () => rig.endSession(SessionEndReason.accountDisabled);
      await tapName(tester, 'account-deletion-confirm');

      expect(find.text(fr.loginPhoneTitle), findsOneWidget);
      expect(rig.wiped, <String>[testUserId]);
    });

    testWidgets('sessions fermées avant la réponse 202 : « Compte supprimé » quand même', (
      WidgetTester tester,
    ) async {
      rig.gateway.during = () => rig.endSession(SessionEndReason.accountDisabled);
      await pumpAccountApp(tester, rig);
      await openConfirmation(tester);
      await tapName(tester, 'account-deletion-confirm');

      expect(find.text(fr.accountDeletedTitle), findsOneWidget);
      expect(rig.wiped, <String>[testUserId]);
    });

    testWidgets('suppression déjà demandée : connexion, sans « Compte supprimé »', (
      WidgetTester tester,
    ) async {
      rig.gateway.answers.add(const DeletionAlreadyRequested());
      await pumpAccountApp(tester, rig);
      await openConfirmation(tester);
      await tapName(tester, 'account-deletion-confirm');

      expect(find.text(fr.loginPhoneTitle), findsOneWidget);
      expect(find.text(fr.accountDeletedTitle), findsNothing);
      expect(rig.wiped, <String>[testUserId]);
    });
  });

  group('refus', () {
    for (final (bool unpaid, String title, String text, String action)
        in <(bool, String, String, String)>[
          (false, fr.accountDeleteRideTitle, fr.accountDeleteRideText, fr.accountDeleteRideView),
          (
            true,
            fr.accountDeleteUnpaidTitle,
            fr.accountDeleteUnpaidText,
            fr.accountDeleteUnpaidView,
          ),
        ]) {
      testWidgets('course qui bloque (non payée : $unpaid) : raison, compte actif, nouvelle clé '
          'à la demande suivante', (WidgetTester tester) async {
        rig.gateway.answers.addAll(<DeletionResult>[
          DeletionRefusedForRide(unpaid: unpaid),
          const DeletionAccepted(),
        ]);
        await pumpAccountApp(tester, rig);
        await openConfirmation(tester);
        await tapName(tester, 'account-deletion-confirm');

        expect(find.text(title), findsOneWidget);
        expect(find.text(text), findsOneWidget);
        expect(find.text(fr.accountDeleteStillActive), findsOneWidget);
        expect(find.text(action), findsOneWidget);
        expect(rig.store.tokens, isNotNull);
        expect(rig.wiped, isEmpty);

        await tapName(tester, 'account-deletion-back');
        expect(byName('account-delete'), findsOneWidget);
        await tapName(tester, 'account-delete');
        await tapName(tester, 'account-deletion-confirm');

        expect(rig.gateway.keys.toSet(), hasLength(2));
      });
    }
  });

  testWidgets('« Voir ma course » sans course relue : retour à l\'accueil', (
    WidgetTester tester,
  ) async {
    rig.gateway.answers.add(const DeletionRefusedForRide(unpaid: false));
    await pumpAccountApp(tester, rig);
    await openConfirmation(tester);
    await tapName(tester, 'account-deletion-confirm');
    await tapName(tester, 'account-deletion-view-ride');

    expect(openPath(rig), '/');
    expect(tester.takeException(), isNull);
  });

  group('grand texte', () {
    for (final double scale in <double>[1.3, 2]) {
      testWidgets('texte à $scale : aucun débordement, les boutons restent atteignables', (
        WidgetTester tester,
      ) async {
        rig.gateway.answers.add(const DeletionUnconfirmed());
        await pumpAccountApp(tester, rig, textScale: scale);
        await openConfirmation(tester);
        await tapName(tester, 'account-deletion-confirm');

        expect(tester.takeException(), isNull);
        await tester.ensureVisible(byName('account-deletion-cancel'));
        await frames(tester);
        await tapName(tester, 'account-deletion-cancel');
        expect(byName('account-delete'), findsOneWidget);
        expect(tester.takeException(), isNull);
      });
    }
  });
}
