import 'dart:async';

import 'package:chauffeur/app.dart';
import 'package:chauffeur/app_router.dart';
import 'package:chauffeur/features/auth/driver_login_controller.dart';
import 'package:chauffeur/features/auth/driver_login_failure.dart';
import 'package:chauffeur/features/auth/driver_login_screen.dart';
import 'package:chauffeur/home/home_screen.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';

import 'auth_fakes.dart';

void main() {
  final AppLocalizations fr = lookupAppLocalizations(const Locale('fr'));

  setUpAll(DakarTime.ensureInitialized);

  void usePhone(WidgetTester tester, {double bottomInset = 0}) {
    tester.view.devicePixelRatio = 1.0;
    tester.view.physicalSize = const Size(360, 800);
    tester.view.viewInsets = FakeViewPadding(bottom: bottomInset);
    addTearDown(tester.view.reset);
  }

  Future<ProviderContainer> pumpApp(
    WidgetTester tester,
    AuthHarness harness, {
    double scale = 1,
  }) async {
    final ProviderContainer container = ProviderContainer(overrides: <Override>[
      ...harness.overrides,
      sessionClockProvider.overrideWithValue(() => DateTime.utc(2026, 11, 22, 10, 42)),
    ]);
    addTearDown(container.dispose);
    tester.platformDispatcher.textScaleFactorTestValue = scale;
    addTearDown(tester.platformDispatcher.clearTextScaleFactorTestValue);
    await tester.pumpWidget(UncontrolledProviderScope(container: container, child: const ChauffeurApp()));
    await tester.pumpAndSettle();
    return container;
  }

  Uri goodReturn(ProviderContainer c, {String? state}) {
    final Uri url = c.read(driverLoginControllerProvider).requireValue.authorizationUrl!;
    return Uri.parse('sn.fidju.chauffeur:/retour-test?code=c&state=${state ?? url.queryParameters['state']}');
  }

  group('repos', () {
    testWidgets('partie native, zone de la page à la place de la vue web, FLAG_SECURE posé', (tester) async {
      usePhone(tester);
      final AuthHarness h = AuthHarness();
      await pumpApp(tester, h);

      expect(find.byType(DriverLoginScreen), findsOneWidget);
      expect(find.byKey(const ValueKey('vue-web-remplacee')), findsOneWidget);
      expect(find.text('10:42'), findsOneWidget);
      expect(find.text('Dimanche 22 novembre'), findsOneWidget);
      expect(find.text(fr.loginSignOutReminder), findsOneWidget);
      expect(find.byIcon(Icons.schedule), findsOneWidget);
      expect(find.byIcon(Icons.info_outline), findsOneWidget);
      expect(find.bySemanticsLabel(fr.logoLabel), findsOneWidget);
      expect(h.secure.calls, <bool>[true]);
      expect(h.webView.params!.initialUrl.queryParameters['prompt'], 'login');
      expect(tester.takeException(), isNull);
    });

    testWidgets('le rappel « Hors service » est affiché en entier, avec le mot « téléphone »', (tester) async {
      usePhone(tester);
      await pumpApp(tester, AuthHarness());

      expect(find.text(fr.loginOffDutyReminder), findsOneWidget);
      expect(fr.loginOffDutyReminder, contains('téléphone'));
      expect(fr.loginOffDutyReminder, isNot(contains('tablette')));
      expect(fr.loginOffDutyReminder, 'Hors service, le téléphone n\'envoie pas sa position à FIDJU.');
      // Le texte n'est pas coupé : aucune troncature, aucun débordement.
      final Text widget = tester.widget<Text>(find.text(fr.loginOffDutyReminder));
      expect(widget.maxLines, isNull);
      expect(widget.overflow, isNull);
      expect(tester.takeException(), isNull);
    });

    testWidgets('la zone de la page occupe la place sous la partie native, sans défilement requis', (tester) async {
      usePhone(tester);
      await pumpApp(tester, AuthHarness());
      final Rect zone = tester.getRect(find.byKey(const ValueKey('vue-web-remplacee')));
      expect(zone.height, greaterThanOrEqualTo(300), reason: 'la page de Keycloak a la place de montrer « Se connecter »');
      expect(zone.bottom, 800);
    });

    testWidgets('à 130 % de taille de texte : aucun débordement', (tester) async {
      usePhone(tester);
      await pumpApp(tester, AuthHarness(), scale: 1.3);
      expect(find.text(fr.loginOffDutyReminder), findsOneWidget);
      expect(tester.takeException(), isNull);
    });

    testWidgets('clavier ouvert : la partie native se replie sur la ligne logo, heure et date', (tester) async {
      usePhone(tester, bottomInset: 300);
      await pumpApp(tester, AuthHarness());

      expect(find.text('10:42'), findsOneWidget);
      expect(find.bySemanticsLabel(fr.logoLabel), findsOneWidget);
      expect(find.text(fr.loginSignOutReminder), findsNothing);
      expect(find.text(fr.loginOffDutyReminder), findsNothing);
      expect(tester.takeException(), isNull);
    });
  });

  group('sans réseau', () {
    testWidgets('message clair et bouton « Réessayer », sans charger la page ni mettre en file', (tester) async {
      usePhone(tester);
      final AuthHarness h = AuthHarness(online: false);
      await pumpApp(tester, h);

      expect(find.text(fr.loginNoNetworkTitle), findsOneWidget);
      expect(find.text(fr.loginNoNetwork), findsOneWidget);
      expect(find.text(fr.loginRetry), findsOneWidget);
      expect(find.byKey(const ValueKey('vue-web-remplacee')), findsNothing);
      expect(h.webView.params, isNull, reason: 'la page n’est jamais construite');
      expect(h.cleaner.clears, 0);
      expect(h.exchanger.received, isEmpty);
      expect(fr.loginNoNetwork, contains(' :'));
      expect(tester.getSize(find.byType(FidjuButton)).height, greaterThanOrEqualTo(64));
      // « Réessayer » est fixé en bas de la zone, sous le message.
      expect(tester.getRect(find.byType(FidjuButton)).bottom, greaterThan(740));
    });

    testWidgets('« Réessayer » : toujours pas de réseau, puis la page quand il revient', (tester) async {
      usePhone(tester);
      final AuthHarness h = AuthHarness(online: false);
      await pumpApp(tester, h);

      await tester.ensureVisible(find.text(fr.loginRetry));
      await tester.tap(find.text(fr.loginRetry));
      await tester.pumpAndSettle();
      expect(find.text(fr.loginStillNoNetwork), findsOneWidget);
      expect(h.probe.calls, 2);

      h.probe.online = true;
      await tester.ensureVisible(find.text(fr.loginRetry));
      await tester.tap(find.text(fr.loginRetry));
      await tester.pumpAndSettle();
      expect(find.byKey(const ValueKey('vue-web-remplacee')), findsOneWidget);
    });
  });

  group('échecs en natif', () {
    testWidgets('retour sans demande correspondante : échec du serveur, jamais « mot de passe incorrect »', (tester) async {
      usePhone(tester);
      final AuthHarness h = AuthHarness();
      final ProviderContainer c = await pumpApp(tester, h);

      h.webView.params!.onReturn(goodReturn(c, state: 'autre-state'));
      await tester.pumpAndSettle();

      expect(find.text(fr.loginServerError), findsOneWidget);
      expect(find.text(fr.loginRefused), findsNothing);
      expect(find.byKey(const ValueKey('vue-web-remplacee')), findsNothing);
      expect(find.text(fr.loginRetry), findsOneWidget);
    });

    testWidgets('jeton non conforme : message clair, aucune session', (tester) async {
      usePhone(tester);
      final AuthHarness h = AuthHarness();
      h.exchanger.grant = grantFor(driverJwt(roles: <String>['PASSENGER']));
      final ProviderContainer c = await pumpApp(tester, h);

      h.webView.params!.onReturn(goodReturn(c));
      await tester.pumpAndSettle();

      expect(find.text(fr.loginInvalidToken), findsOneWidget);
      expect(h.session.signedIn, isEmpty);
    });

    testWidgets('erreur de certificat : message de connexion non sûre, jamais « mot de passe incorrect »', (tester) async {
      usePhone(tester);
      final AuthHarness h = AuthHarness();
      await pumpApp(tester, h);

      h.webView.params!.onFailure(DriverLoginFailure.insecureConnection);
      await tester.pumpAndSettle();
      expect(find.text(fr.loginInsecure), findsOneWidget);
      expect(find.text(fr.loginRefused), findsNothing);
    });
  });

  testWidgets('en cours : message de connexion pendant l’échange du code', (tester) async {
    usePhone(tester);
    final AuthHarness h = AuthHarness();
    final Completer<void> gate = Completer<void>();
    h.exchanger.gate = gate;
    final ProviderContainer c = await pumpApp(tester, h);

    h.webView.params!.onReturn(goodReturn(c));
    await tester.pump();
    await tester.pump();

    expect(c.read(driverLoginControllerProvider).requireValue.phase, DriverLoginPhase.exchanging);
    expect(find.text(fr.loginLoading), findsOneWidget);
    expect(find.byKey(const ValueKey('vue-web-remplacee')), findsNothing);

    gate.complete();
    await tester.pumpAndSettle();
    expect(h.session.signedIn, hasLength(1));
  });

  group('succès', () {
    testWidgets('la session s’ouvre et l’accueil s’affiche, sans barre d’adresse', (tester) async {
      usePhone(tester);
      final AuthHarness h = AuthHarness();
      final ProviderContainer c = await pumpApp(tester, h);
      expect(find.byType(DriverLoginScreen), findsOneWidget);

      h.webView.params!.onReturn(goodReturn(c));
      await tester.pumpAndSettle();

      expect(h.session.signedIn, hasLength(1));
      expect(find.byType(HomeScreen), findsOneWidget);
      expect(find.byType(DriverLoginScreen), findsNothing);
      expect(h.secure.calls.last, isFalse, reason: 'FLAG_SECURE retiré en quittant l’écran');
    });
  });

  group('démarrage et gardes', () {
    testWidgets('pendant la lecture de la session : écran d’attente neutre, aucun contenu du chauffeur (R2)', (tester) async {
      usePhone(tester);
      final Completer<void> gate = Completer<void>();
      final AuthHarness h = AuthHarness(session: signedInState(), sessionGate: gate);
      final ProviderContainer container = ProviderContainer(overrides: h.overrides);
      addTearDown(container.dispose);
      await tester.pumpWidget(UncontrolledProviderScope(container: container, child: const ChauffeurApp()));
      await tester.pump();

      expect(find.text(fr.startupLoading), findsOneWidget);
      expect(find.byType(HomeScreen), findsNothing);
      expect(find.text(fr.homeStatus), findsNothing);
      expect(find.text(fr.homeTagline), findsNothing);

      gate.complete();
      await tester.pumpAndSettle();
      expect(find.byType(HomeScreen), findsOneWidget);
    });

    testWidgets('sans session : l’accueil n’est jamais rendu, la connexion s’affiche', (tester) async {
      usePhone(tester);
      await pumpApp(tester, AuthHarness());
      expect(find.byType(HomeScreen), findsNothing);
      expect(find.byType(DriverLoginScreen), findsOneWidget);
    });

    testWidgets('session expirée : retour à la connexion', (tester) async {
      usePhone(tester);
      await pumpApp(tester, AuthHarness(session: const SessionExpired(SessionEndReason.tabletRevoked)));
      expect(find.byType(DriverLoginScreen), findsOneWidget);
    });

    testWidgets('toute adresse inconnue passe par la garde : pas d’accueil sans session', (tester) async {
      usePhone(tester);
      final ProviderContainer c = await pumpApp(tester, AuthHarness());
      c.read(appRouterProvider).go('/planning');
      await tester.pumpAndSettle();
      expect(find.byType(HomeScreen), findsNothing);
    });
  });
}
