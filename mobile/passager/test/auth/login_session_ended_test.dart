import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:passager/l10n/generated/app_localizations.dart';

import '../support/auth_fakes.dart';
import '../support/login_pump.dart';

final AppLocalizations _l10n = lookupAppLocalizations(const Locale('fr'));

/// Les zones vives (`liveRegion`) de l'écran : le lecteur d'écran n'en annonce qu'une.
Finder _liveRegions() => find.byWidgetPredicate(
  (Widget w) => w is Semantics && w.properties.liveRegion == true,
);

/// Bandeau « Votre session a pris fin » de l'écran du numéro (L1-ACC-01).
void main() {
  group('l\'écran du numéro dit pourquoi il s\'est ouvert', () {
    testWidgets('jeton de renouvellement échu : bandeau d\'information, une seule zone vive', (
      WidgetTester tester,
    ) async {
      final AuthHarness h = AuthHarness();
      seedExpiredTokens(h);

      await pumpLoginScreen(tester, h);

      expect(h.container.read(sessionControllerProvider).value, isA<SessionExpired>());
      expect(find.text(_l10n.loginSessionEndedBanner), findsOneWidget);
      expect(find.text(_l10n.loginPhoneTitle), findsOneWidget);
      expect(find.byIcon(Icons.warning_amber_outlined), findsOneWidget);
      expect(find.byIcon(Icons.error_outline), findsNothing);
      expect(_liveRegions(), findsOneWidget);
      expect(tester.takeException(), isNull);
    });

    for (final SessionEndReason reason in <SessionEndReason>[
      SessionEndReason.refreshRejected,
      SessionEndReason.refreshExpired,
      SessionEndReason.unauthorized,
    ]) {
      testWidgets('fin de session « ${reason.name} » : le bandeau s\'affiche', (
        WidgetTester tester,
      ) async {
        final AuthHarness h = AuthHarness();
        seedValidTokens(h);
        await pumpLoginScreen(tester, h);
        expect(find.text(_l10n.loginSessionEndedBanner), findsNothing);

        await h.container.read(sessionControllerProvider.notifier).endBecause(reason);
        await tester.pump();

        expect(find.text(_l10n.loginSessionEndedBanner), findsOneWidget);
      });
    }

    testWidgets('première installation ou déconnexion volontaire : aucun bandeau', (
      WidgetTester tester,
    ) async {
      final AuthHarness h = AuthHarness();
      await pumpLoginScreen(tester, h);

      expect(h.container.read(sessionControllerProvider).value, isA<SessionSignedOut>());
      expect(find.text(_l10n.loginSessionEndedBanner), findsNothing);
      expect(_liveRegions(), findsNothing);
    });

    testWidgets('compte désactivé : le message du compte désactivé, pas celui de la session', (
      WidgetTester tester,
    ) async {
      final AuthHarness h = AuthHarness();
      seedValidTokens(h);
      await pumpLoginScreen(tester, h);

      await h.container
          .read(sessionControllerProvider.notifier)
          .endBecause(SessionEndReason.accountDisabled);
      await tester.pump();

      expect(find.text(_l10n.loginSessionEndedBanner), findsNothing);
      expect(find.text(_l10n.loginErrorAccountDisabled), findsOneWidget);
      expect(find.text(_l10n.loginPhoneTitle), findsOneWidget);
    });

    testWidgets('le bandeau disparaît à l\'étape du code et revient avec « Changer de numéro »', (
      WidgetTester tester,
    ) async {
      final AuthHarness h = AuthHarness();
      seedExpiredTokens(h);
      await pumpLoginScreen(tester, h);
      expect(find.text(_l10n.loginSessionEndedBanner), findsOneWidget);

      await tester.enterText(find.byType(TextField), '77 123 45 67');
      // La police de test, plus large, pousse le bouton sous le bord : l'écran défile.
      await tester.ensureVisible(find.text(_l10n.loginSendCode));
      await tester.tap(find.text(_l10n.loginSendCode));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 50));

      expect(find.text(_l10n.loginCodeTitle), findsOneWidget);
      expect(find.text(_l10n.loginSessionEndedBanner), findsNothing);
      expect(_liveRegions(), findsNothing);

      h.controller.changeNumber();
      await tester.pump();
      expect(find.text(_l10n.loginSessionEndedBanner), findsOneWidget);
    });

    testWidgets('sans réseau : « Pas de réseau » passe devant, une seule zone vive de bandeau', (
      WidgetTester tester,
    ) async {
      final AuthHarness h = AuthHarness();
      seedExpiredTokens(h);
      h.api.requestFailure = const NetworkUnavailable(NetworkFailure.unreachable);
      await pumpLoginScreen(tester, h);

      await tester.enterText(find.byType(TextField), '77 123 45 67');
      // La police de test, plus large, pousse le bouton sous le bord : l'écran défile.
      await tester.ensureVisible(find.text(_l10n.loginSendCode));
      await tester.tap(find.text(_l10n.loginSendCode));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 50));

      expect(find.text(_l10n.loginOfflineBanner), findsOneWidget);
      expect(find.text(_l10n.loginSessionEndedBanner), findsNothing);
    });

    testWidgets('la session reprise (connexion réussie) : le bandeau disparaît', (
      WidgetTester tester,
    ) async {
      final AuthHarness h = AuthHarness();
      seedExpiredTokens(h);
      await pumpLoginScreen(tester, h);

      await h.container
          .read(sessionControllerProvider.notifier)
          .signIn(
            SessionGrant(
              accessToken: fakeJwt(testUserId),
              refreshToken: 'renouvellement-fictif',
              expiresIn: 300,
              refreshExpiresIn: 2592000,
            ),
          );
      await tester.pump();

      expect(find.text(_l10n.loginSessionEndedBanner), findsNothing);
    });
  });
}
