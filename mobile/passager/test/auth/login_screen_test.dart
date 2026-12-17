import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:go_router/go_router.dart';
import 'package:passager/features/auth/durations.dart';
import 'package:passager/features/auth/login_screen.dart';
import 'package:passager/features/auth/passenger_auth_api.dart';
import 'package:passager/features/auth/return_location.dart';
import 'package:passager/l10n/generated/app_localizations.dart';

import '../support/auth_fakes.dart';
import '../support/capture_fonts.dart';

const bool _capture = bool.fromEnvironment('FIDJU_CAPTURE');
const String _captureDir = '../../../../docs/design/captures/2026-11-22-mobile-connexion-passager';

final AppLocalizations _l10n = lookupAppLocalizations(const Locale('fr'));

Future<GoRouter> _pump(
  WidgetTester tester,
  AuthHarness h, {
  String start = '/connexion',
  double textScale = 1,
}) async {
  tester.view.devicePixelRatio = 1;
  tester.view.physicalSize = const Size(390, 844);
  addTearDown(tester.view.reset);
  addTearDown(h.dispose);
  final GoRouter router = GoRouter(
    initialLocation: start,
    routes: <RouteBase>[
      GoRoute(path: '/', builder: (BuildContext c, GoRouterState s) => const Text('accueil')),
      GoRoute(path: '/commande', builder: (BuildContext c, GoRouterState s) => const Text('commande')),
      GoRoute(
        path: loginLocation,
        builder: (BuildContext c, GoRouterState s) =>
            LoginScreen(returnTo: s.uri.queryParameters[loginReturnParameter]),
      ),
    ],
  );
  addTearDown(router.dispose);
  await tester.pumpWidget(
    UncontrolledProviderScope(
      container: h.container,
      child: RepaintBoundary(
        key: const ValueKey<String>('capture'),
        child: MaterialApp.router(
          debugShowCheckedModeBanner: false,
          theme: FidjuTheme.light(),
          locale: const Locale('fr'),
          supportedLocales: AppLocalizations.supportedLocales,
          localizationsDelegates: AppLocalizations.localizationsDelegates,
          routerConfig: router,
          builder: textScale == 1
              ? null
              : (BuildContext context, Widget? child) => MediaQuery(
                  data: MediaQuery.of(context).copyWith(textScaler: TextScaler.linear(textScale)),
                  child: child!,
                ),
        ),
      ),
    ),
  );
  await _settle(tester);
  return router;
}

Future<void> _settle(WidgetTester tester) async {
  await tester.pump();
  await tester.pump(const Duration(milliseconds: 50));
}

Future<void> _snap(WidgetTester tester, String name, {int steps = 4}) async {
  if (!_capture) return;
  await tester.runAsync(() async {
    final BuildContext context = tester.element(find.byType(LoginScreen));
    await precacheImage(
      const AssetImage('assets/logo/logo-fidju-sans-slogan.png', package: 'fidju_shared'),
      context,
    );
  });
  // Animations terminées (contour du champ, tache du bouton) avant la capture.
  for (int i = 0; i < steps; i++) {
    await tester.pump(const Duration(milliseconds: 300));
  }
  await expectLater(
    find.byKey(const ValueKey<String>('capture')),
    matchesGoldenFile('$_captureDir/$name.png'),
  );
}

bool _enabled(WidgetTester tester, String label) => tester
    .widget<TextButton>(find.ancestor(of: find.text(label), matching: find.byType(TextButton)))
    .onPressed != null;

Future<void> _toCodeStep(WidgetTester tester, AuthHarness h) async {
  await tester.enterText(find.byType(TextField), '77 123 45 67');
  await tester.tap(find.text(_l10n.loginSendCode));
  await _settle(tester);
}

void main() {
  setUpAll(() async {
    if (_capture) await loadCaptureFonts();
  });

  testWidgets('écran du numéro : titre, préfixe +221, bouton, aucune bascule de langue', (tester) async {
    final SemanticsHandle semantics = tester.ensureSemantics();
    final AuthHarness h = AuthHarness();
    await _pump(tester, h);

    expect(find.text(_l10n.loginPhoneTitle), findsOneWidget);
    expect(find.text('+221 '), findsOneWidget);
    expect(find.text(_l10n.loginSendCode), findsOneWidget);
    expect(find.bySemanticsLabel(_l10n.appTitle), findsWidgets);
    expect(find.textContaining('Langue'), findsNothing);
    await _snap(tester, '01-numero');
    semantics.dispose();
  });

  testWidgets('information sur le traitement du numéro et lien vers la politique', (tester) async {
    final AuthHarness h = AuthHarness();
    await _pump(tester, h);

    expect(
      find.text(
        'Votre numéro sert à vous connecter et à suivre vos courses. '
        'Kanuuren SUARL, exploitant de FIDJU, en est responsable.',
      ),
      findsOneWidget,
    );
    final Finder link = find.ancestor(
      of: find.text('Politique de confidentialité'),
      matching: find.byType(TextButton),
    );
    expect(tester.getSize(link).height, greaterThanOrEqualTo(48));
    await tester.tap(link);
    await tester.pump();
    expect(h.openedLinks, <Uri>[Uri.parse('https://fidju.sn/confidentialite')]);
  });

  testWidgets('un numéro invalide affiche l’erreur sous le champ, sans appel', (tester) async {
    final AuthHarness h = AuthHarness();
    await _pump(tester, h);

    await tester.enterText(find.byType(TextField), '77 123');
    await tester.tap(find.text(_l10n.loginSendCode));
    await _settle(tester);

    expect(find.text(_l10n.loginErrorInvalidPhone), findsOneWidget);
    expect(h.api.requests, isEmpty);
    await _snap(tester, '08-numero-invalide');
  });

  testWidgets('numéro valide : écran du code, numéro masqué, renvoi avec décompte', (tester) async {
    final AuthHarness h = AuthHarness();
    await _pump(tester, h);

    await _toCodeStep(tester, h);

    expect(find.text(_l10n.loginCodeTitle), findsOneWidget);
    expect(find.text(_l10n.loginCodeSentTo('+221 •• ••• •• 67')), findsOneWidget);
    expect(find.textContaining('771234567'), findsNothing);
    expect(find.text(_l10n.loginChangeNumber), findsOneWidget);
    expect(_enabled(tester, _l10n.loginResend), isFalse);
    expect(find.text(_l10n.loginResendIn(_l10n.durationMinutes(1))), findsOneWidget);

    // Le décompte avance, le lien devient actif à l'heure de renvoi.
    h.now = DateTime.utc(2026, 11, 22, 10, 0, 30);
    await tester.pump(const Duration(seconds: 1));
    expect(find.text(_l10n.loginResendIn(_l10n.durationSeconds(30))), findsOneWidget);
    h.now = DateTime.utc(2026, 11, 22, 10, 1, 1);
    await tester.pump(const Duration(seconds: 1));
    expect(_enabled(tester, _l10n.loginResend), isTrue);
    await _snap(tester, '02-code');
  });

  testWidgets('code incorrect : message en clair, champ effacé', (tester) async {
    final AuthHarness h = AuthHarness();
    await _pump(tester, h);
    await _toCodeStep(tester, h);
    h.api.verifyFailure = problem(422, 'OTP_INVALID');

    await tester.enterText(find.byType(TextField), '111111');
    await tester.tap(find.text(_l10n.loginSubmit));
    await _settle(tester);

    expect(find.text(_l10n.loginErrorOtpInvalid), findsOneWidget);
    expect(find.text('OTP_INVALID'), findsNothing);
    expect(tester.widget<TextField>(find.byType(TextField)).controller!.text, isEmpty);
    await _snap(tester, '03-code-incorrect');
  });

  testWidgets('trop d’essais : saisie bloquée avec le temps restant', (tester) async {
    final AuthHarness h = AuthHarness();
    await _pump(tester, h);
    await _toCodeStep(tester, h);
    h.api.verifyFailure = problem(429, 'OTP_LOCKED', retryAfter: const Duration(minutes: 15));

    await tester.enterText(find.byType(TextField), '111111');
    await tester.tap(find.text(_l10n.loginSubmit));
    await _settle(tester);

    // Une seule fois : sous le bouton désactivé, rien sous le champ.
    expect(find.text(_l10n.loginErrorOtpLocked(_l10n.durationMinutes(15))), findsOneWidget);
    expect(_enabled(tester, _l10n.loginSubmit), isFalse);
    // Un nouveau code ne lève pas le blocage : pas de renvoi proposé.
    expect(find.text(_l10n.loginResend), findsNothing);
    expect(tester.widget<TextField>(find.byType(TextField)).controller!.text, isEmpty);
    await _snap(tester, '04-bloque');
  });

  testWidgets('envoi en cours : anneau jaune et raison, bouton désactivé', (tester) async {
    final AuthHarness h = AuthHarness();
    await _pump(tester, h);
    h.api.requestGate = Completer<void>();

    await tester.enterText(find.byType(TextField), '77 123 45 67');
    await tester.tap(find.text(_l10n.loginSendCode));
    await tester.pump();

    expect(find.text(_l10n.loginSending), findsOneWidget);
    expect(find.byType(CircularProgressIndicator), findsOneWidget);
    expect(_enabled(tester, _l10n.loginSendCode), isFalse);
    // Anneau en cours de rotation : quelques centaines de millisecondes d'animation.
    await _snap(tester, '07-envoi-en-cours', steps: 1);

    h.api.requestGate!.complete();
    await _settle(tester);
    expect(find.text(_l10n.loginCodeTitle), findsOneWidget);
  });

  /// Saisit un code correct et le valide : [failure] est la réponse de `verifyOtp`.
  Future<void> verifyWith(WidgetTester tester, AuthHarness h, Object? failure) async {
    await _toCodeStep(tester, h);
    h.api.verifyFailure = failure;
    await tester.enterText(find.byType(TextField), '111111');
    await tester.tap(find.text(_l10n.loginSubmit));
    await _settle(tester);
    h.api.verifyFailure = null;
  }

  final Finder liveRegions = find.byWidgetPredicate(
    (Widget w) => w is Semantics && w.properties.liveRegion == true,
  );

  /// Écran d'un code consommé : ni champ, ni libellé, ni « Code envoyé au… », le clavier
  /// fermé, une seule zone vive (le bandeau), jamais « Se connecter » ni « Renvoyer le code ».
  void expectSpentScreen(WidgetTester tester, String banner) {
    expect(find.byType(TextField), findsNothing);
    expect(find.text(_l10n.loginCodeLabel), findsNothing);
    expect(find.textContaining('Code envoyé'), findsNothing);
    expect(find.text(_l10n.loginCodeTitle), findsOneWidget);
    expect(find.text(banner), findsOneWidget);
    expect(find.byType(StatusBanner), findsOneWidget);
    expect(find.byType(OfflineBanner), findsNothing);
    expect(liveRegions, findsOneWidget);
    expect(tester.testTextInput.isVisible, isFalse);
    expect(find.text(_l10n.loginSubmit), findsNothing);
    expect(find.text(_l10n.loginResend), findsNothing);
  }

  void expectTouchTargets(WidgetTester tester) {
    expect(find.byType(TextButton), findsWidgets);
    for (final Element element in find.byType(TextButton).evaluate()) {
      expect(tester.getSize(find.byWidget(element.widget)).height, greaterThanOrEqualTo(48));
    }
  }

  testWidgets('compte désactivé : bandeau, seul « Changer de numéro » est proposé', (tester) async {
    final AuthHarness h = AuthHarness();
    await _pump(tester, h);
    await verifyWith(tester, h, problem(403, 'ACCOUNT_DISABLED'));

    expectSpentScreen(tester, _l10n.loginErrorAccountDisabled);
    expect(find.text(_l10n.loginAskNewCode), findsNothing);
    expect(find.text(_l10n.loginChangeNumber), findsOneWidget);
    expectTouchTargets(tester);
    expect(h.api.verifications, hasLength(1));
  });

  testWidgets('autre 403 : refus sans cause, code consommé, « Changer de numéro » une seule fois', (tester) async {
    final AuthHarness h = AuthHarness();
    await _pump(tester, h);
    await verifyWith(tester, h, problem(403, 'FORBIDDEN'));

    expectSpentScreen(tester, _l10n.loginErrorAccountRefused);
    expect(find.textContaining('désactivé'), findsNothing);
    expect(find.textContaining('chauffeur'), findsNothing);
    expect(find.text('FORBIDDEN'), findsNothing);
    expect(find.text(_l10n.loginAskNewCode), findsNothing);
    expect(find.text(_l10n.loginChangeNumber), findsOneWidget);
    expectTouchTargets(tester);
    expect(h.api.requests, hasLength(1));

    await tester.tap(find.text(_l10n.loginChangeNumber));
    await _settle(tester);
    expect(find.text(_l10n.loginPhoneTitle), findsOneWidget);
    expect(h.api.verifications, hasLength(1));
  });

  testWidgets('403 à la demande du code : erreur générale sous le champ du numéro', (tester) async {
    final AuthHarness h = AuthHarness();
    await _pump(tester, h);
    h.api.requestFailure = problem(403, 'ACCOUNT_DISABLED');
    await tester.enterText(find.byType(TextField), '77 123 45 67');
    await tester.tap(find.text(_l10n.loginSendCode));
    await _settle(tester);

    expect(find.text(_l10n.loginErrorGeneric), findsOneWidget);
    expect(find.text(_l10n.loginErrorAccountDisabled), findsNothing);
    expect(find.text(_l10n.loginErrorAccountRefused), findsNothing);
  });

  testWidgets('panne du service d’identité : bandeau, nouveau code demandé, jamais « Se connecter »', (tester) async {
    final AuthHarness h = AuthHarness();
    await _pump(tester, h);
    await verifyWith(tester, h, problem(502, 'IDENTITY_PROVIDER_ERROR'));

    expectSpentScreen(tester, _l10n.loginErrorVerifyUnavailable);
    expect(find.text(_l10n.loginChangeNumber), findsOneWidget);
    // Heure de renvoi pas atteinte : bouton inactif avec le délai restant.
    expect(_enabled(tester, _l10n.loginAskNewCode), isFalse);
    expect(find.text(_l10n.loginResendIn(_l10n.durationMinutes(1))), findsOneWidget);
    expectTouchTargets(tester);
    expect(h.api.verifications, hasLength(1), reason: 'jamais l’ancien code');

    // Heure de renvoi atteinte : le bouton demande un nouveau code, l’écran redevient normal.
    h.now = DateTime.utc(2026, 11, 22, 10, 1, 1);
    await tester.pump(const Duration(seconds: 1));
    expect(_enabled(tester, _l10n.loginAskNewCode), isTrue);
    await tester.tap(find.text(_l10n.loginAskNewCode));
    await _settle(tester);
    expect(h.api.requests, hasLength(2));
    expect(find.text(_l10n.loginErrorVerifyUnavailable), findsNothing);
    expect(find.text(_l10n.loginSubmit), findsOneWidget);
    expect(find.byType(TextField), findsOneWidget);
    expect(tester.widget<TextField>(find.byType(TextField)).controller!.text, isEmpty);
    expect(h.api.verifications, hasLength(1));
  });

  testWidgets('réponse illisible après un code correct : même écran que la panne d’identité', (tester) async {
    final AuthHarness h = AuthHarness();
    await _pump(tester, h);
    await verifyWith(tester, h, const OtpVerificationUnreadable());

    expectSpentScreen(tester, _l10n.loginErrorVerifyUnavailable);
    expect(find.text(_l10n.loginAskNewCode), findsOneWidget);
  });

  testWidgets('code expiré : bandeau, nouveau code après l’heure de renvoi', (tester) async {
    final AuthHarness h = AuthHarness();
    await _pump(tester, h);
    await verifyWith(tester, h, problem(422, 'OTP_EXPIRED'));

    expectSpentScreen(tester, _l10n.loginErrorOtpExpired);
    expect(_enabled(tester, _l10n.loginAskNewCode), isFalse);
    expect(find.text(_l10n.loginResendIn(_l10n.durationMinutes(1))), findsOneWidget);
    expectTouchTargets(tester);

    h.now = DateTime.utc(2026, 11, 22, 10, 1, 1);
    await tester.pump(const Duration(seconds: 1));
    await tester.tap(find.text(_l10n.loginAskNewCode));
    await _settle(tester);
    expect(h.api.requests, hasLength(2));
    expect(find.text(_l10n.loginErrorOtpExpired), findsNothing);
    expect(find.text(_l10n.loginSubmit), findsOneWidget);
    expect(h.api.verifications, hasLength(1));
  });

  testWidgets('session non ouverte après un code accepté : bandeau, nouveau code à demander', (tester) async {
    final AuthHarness h = AuthHarness();
    await _pump(tester, h);
    h.api.opaqueToken = true;
    await verifyWith(tester, h, null);

    expectSpentScreen(tester, _l10n.loginErrorSessionFailed);
    expect(find.textContaining('Réessayez'), findsNothing);
    expect(find.text(_l10n.loginAskNewCode), findsOneWidget);
    expect(h.store.tokens, isNull);
    expectTouchTargets(tester);
    expect(h.api.verifications, hasLength(1));
  });

  testWidgets('nouveau code refusé : un seul bandeau, « Se connecter » n’est jamais reproposé', (tester) async {
    final AuthHarness h = AuthHarness();
    await _pump(tester, h);
    await verifyWith(tester, h, problem(502, 'IDENTITY_PROVIDER_ERROR'));
    h.now = DateTime.utc(2026, 11, 22, 10, 2);
    await tester.pump(const Duration(seconds: 1));

    // Coupure du réseau : même bandeau (cause puis réseau), pas de second bandeau.
    h.api.requestFailure = const NetworkUnavailable(NetworkFailure.unreachable);
    await tester.tap(find.text(_l10n.loginAskNewCode));
    await _settle(tester);
    expectSpentScreen(
      tester,
      '${_l10n.loginErrorVerifyUnavailable} ${_l10n.loginErrorOffline}',
    );
    expect(find.text(_l10n.loginOfflineBanner), findsNothing);
    expect(find.text(_l10n.loginOfflineBannerVerify), findsNothing);
    expect(_enabled(tester, _l10n.loginAskNewCode), isTrue);

    // Trop de demandes : bandeau de la cause, temps restant une seule fois sous le bouton.
    h.api.requestFailure = problem(429, 'RATE_LIMITED', retryAfter: const Duration(seconds: 90));
    await tester.tap(find.text(_l10n.loginAskNewCode));
    await _settle(tester);
    final String time = formatRemaining(_l10n, const Duration(seconds: 90));
    expectSpentScreen(tester, _l10n.loginErrorVerifyUnavailable);
    expect(find.text(_l10n.loginErrorRateLimited(time)), findsOneWidget);
    expect(_enabled(tester, _l10n.loginAskNewCode), isFalse);
    expect(h.api.verifications, hasLength(1));
  });

  testWidgets('nouveau code demandé trop tôt après la panne : le délai n’est dit qu’une fois', (tester) async {
    final AuthHarness h = AuthHarness();
    await _pump(tester, h);
    await verifyWith(tester, h, problem(502, 'IDENTITY_PROVIDER_ERROR'));
    h.now = DateTime.utc(2026, 11, 22, 10, 2);
    await tester.pump(const Duration(seconds: 1));

    h.api.requestFailure = problem(429, 'OTP_RESEND_TOO_SOON', retryAfter: const Duration(seconds: 30));
    await tester.tap(find.text(_l10n.loginAskNewCode));
    await _settle(tester);
    expectSpentScreen(tester, _l10n.loginErrorVerifyUnavailable);
    expect(find.text(_l10n.loginResendIn(_l10n.durationSeconds(30))), findsOneWidget);
    expect(find.textContaining('Un code vient d’être envoyé'), findsNothing);
    expect(_enabled(tester, _l10n.loginAskNewCode), isFalse);
  });

  testWidgets('autres pannes (503, 502 sans code) : « Se connecter » reste proposé, le code est renvoyable', (tester) async {
    final AuthHarness h = AuthHarness();
    await _pump(tester, h);
    await verifyWith(tester, h, const ApiProblem(status: 502));

    expect(find.text(_l10n.loginErrorServiceUnavailable), findsOneWidget);
    expect(find.text(_l10n.loginErrorVerifyUnavailable), findsNothing);
    expect(find.byType(StatusBanner), findsNothing);
    expect(_enabled(tester, _l10n.loginSubmit), isTrue);
    expect(find.text(_l10n.loginResend), findsOneWidget);
  });

  testWidgets('401 : erreur générale, « Se connecter » reste proposé', (tester) async {
    final AuthHarness h = AuthHarness();
    await _pump(tester, h);
    await verifyWith(tester, h, problem(401, 'UNAUTHENTICATED'));

    expect(find.text(_l10n.loginErrorGeneric), findsOneWidget);
    expect(find.text('UNAUTHENTICATED'), findsNothing);
    expect(_enabled(tester, _l10n.loginSubmit), isTrue);
  });

  testWidgets('codes consommés à 200 % : zones tactiles de 48 dp, sans débordement', (tester) async {
    for (final Object failure in <Object>[
      problem(403, 'FORBIDDEN'),
      problem(502, 'IDENTITY_PROVIDER_ERROR'),
      problem(422, 'OTP_EXPIRED'),
    ]) {
      final AuthHarness h = AuthHarness();
      await _pump(tester, h, textScale: 2);
      await h.controller.submitPhone('771234567');
      h.api.verifyFailure = failure;
      await h.controller.verify('111111');
      await _settle(tester);
      expectTouchTargets(tester);
      expect(liveRegions, findsOneWidget);
      expect(tester.takeException(), isNull);
      await tester.pumpWidget(const SizedBox());
    }
  });

  testWidgets('champs à 56 dp, sans correction du clavier, avec saisie automatique', (tester) async {
    final AuthHarness h = AuthHarness();
    await _pump(tester, h);

    expect(tester.getSize(find.byType(TextField)).height, greaterThanOrEqualTo(56));
    TextField field = tester.widget<TextField>(find.byType(TextField));
    expect(field.autocorrect, isFalse);
    expect(field.enableSuggestions, isFalse);

    await _toCodeStep(tester, h);
    field = tester.widget<TextField>(find.byType(TextField));
    expect(field.autocorrect, isFalse);
    expect(field.enableSuggestions, isFalse);
    expect(field.autofillHints, contains(AutofillHints.oneTimeCode));
  });

  testWidgets('fournisseur en erreur : message neutre, on peut redemander', (tester) async {
    final AuthHarness h = AuthHarness();
    await _pump(tester, h);
    h.api.requestFailure = problem(502, 'PROVIDER_ERROR');

    await tester.enterText(find.byType(TextField), '77 123 45 67');
    await tester.tap(find.text(_l10n.loginSendCode));
    await _settle(tester);

    expect(find.text(_l10n.loginErrorServiceUnavailable), findsOneWidget);
    expect(find.textContaining('existe'), findsNothing);
    expect(_enabled(tester, _l10n.loginSendCode), isTrue);
    await _snap(tester, '05-service-en-erreur');

    h.api.requestFailure = null;
    await tester.tap(find.text(_l10n.loginSendCode));
    await _settle(tester);
    expect(find.text(_l10n.loginCodeTitle), findsOneWidget);
  });

  testWidgets('sans réseau : bandeau hors connexion et message, rien en file', (tester) async {
    final AuthHarness h = AuthHarness();
    await _pump(tester, h);
    h.api.requestFailure = const NetworkUnavailable(NetworkFailure.unreachable);

    await tester.enterText(find.byType(TextField), '77 123 45 67');
    await tester.tap(find.text(_l10n.loginSendCode));
    await _settle(tester);

    expect(find.text(_l10n.loginOfflineBanner), findsOneWidget);
    expect(find.text(_l10n.loginErrorOffline), findsOneWidget);
    expect(_l10n.loginOfflineBanner, isNot(_l10n.loginErrorOffline));
    await _snap(tester, '06-sans-reseau');
  });

  testWidgets('code correct : connecté, retour à la route d’origine', (tester) async {
    final AuthHarness h = AuthHarness();
    await _pump(tester, h, start: '/connexion?retour=%2Fcommande');
    await _toCodeStep(tester, h);

    await tester.enterText(find.byType(TextField), '123456');
    await tester.tap(find.text(_l10n.loginSubmit));
    await _settle(tester);
    await _settle(tester);

    expect(find.text('commande'), findsOneWidget);
    expect(h.store.tokens, isNotNull);
  });

  testWidgets('sans route d’origine ou avec une adresse extérieure : accueil', (tester) async {
    final AuthHarness h = AuthHarness();
    await _pump(tester, h, start: '/connexion?retour=https%3A%2F%2Fexemple.test%2F');
    await _toCodeStep(tester, h);

    await tester.enterText(find.byType(TextField), '123456');
    await tester.tap(find.text(_l10n.loginSubmit));
    await _settle(tester);
    await _settle(tester);

    expect(find.text('accueil'), findsOneWidget);
  });

  testWidgets('« Changer de numéro » et le retour du système ramènent à la saisie du numéro', (tester) async {
    final AuthHarness h = AuthHarness();
    await _pump(tester, h);
    await _toCodeStep(tester, h);

    await tester.tap(find.text(_l10n.loginChangeNumber));
    await _settle(tester);
    expect(find.text(_l10n.loginPhoneTitle), findsOneWidget);

    await _toCodeStep(tester, h);
    await tester.binding.handlePopRoute();
    await _settle(tester);
    expect(find.text(_l10n.loginPhoneTitle), findsOneWidget);
  });

  testWidgets('zones tactiles d’au moins 48 dp et texte à 130 % sans débordement', (tester) async {
    tester.platformDispatcher.textScaleFactorTestValue = 1.3;
    addTearDown(tester.platformDispatcher.clearTextScaleFactorTestValue);
    final AuthHarness h = AuthHarness();
    await _pump(tester, h);

    for (final Finder button in <Finder>[find.byType(TextButton)]) {
      for (final Element element in button.evaluate()) {
        expect(tester.getSize(find.byWidget(element.widget)).height, greaterThanOrEqualTo(48));
      }
    }
    await _toCodeStep(tester, h);
    for (final Element element in find.byType(TextButton).evaluate()) {
      expect(tester.getSize(find.byWidget(element.widget)).height, greaterThanOrEqualTo(48));
    }
    expect(tester.takeException(), isNull);
  });
}
