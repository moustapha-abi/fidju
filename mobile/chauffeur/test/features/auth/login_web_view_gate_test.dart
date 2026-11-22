import 'package:chauffeur/features/auth/driver_login_failure.dart';
import 'package:chauffeur/features/auth/login_navigation_policy.dart';
import 'package:chauffeur/features/auth/login_web_view.dart';
import 'package:flutter_test/flutter_test.dart';

import 'auth_fakes.dart';

void main() {
  late List<Uri> returns;
  late List<DriverLoginFailure> failures;
  late LoginWebViewGate gate;

  setUp(() {
    returns = <Uri>[];
    failures = <DriverLoginFailure>[];
    gate = LoginWebViewGate(
      policy: LoginNavigationPolicy(testConfig),
      onReturn: returns.add,
      onFailure: failures.add,
    );
  });

  const String inside = 'https://keycloak.exemple.test/auth/realms/fidju/login-actions/authenticate';

  test('navigation du document principal dans la liste blanche : admise', () {
    expect(gate.allowNavigation(inside, isMainFrame: true), isTrue);
    expect(returns, isEmpty);
  });

  test('adresse hors liste blanche refusée, aucune activité externe', () {
    for (final String url in <String>[
      'https://www.google.com',
      'intent://scan/#Intent;scheme=zxing;end',
      'tel:+221000000000',
      'mailto:gestionnaire@exemple.test',
      'market://details?id=x',
      'file:///sdcard/x.html',
      '::pas une adresse::',
    ]) {
      expect(gate.allowNavigation(url, isMainFrame: true), isFalse, reason: url);
    }
    expect(returns, isEmpty);
  });

  test('nouvelle fenêtre ou cadre intégré (hors document principal) : refusé, même vers Keycloak', () {
    expect(gate.allowNavigation(inside, isMainFrame: false), isFalse);
    expect(gate.allowNavigation('https://www.google.com', isMainFrame: false), isFalse);
  });

  test('adresse de retour : interceptée avant tout chargement, jamais admise', () {
    final bool allowed = gate.allowNavigation('sn.fidju.chauffeur:/retour-test?code=abc&state=xyz', isMainFrame: true);
    expect(allowed, isFalse);
    expect(returns.single.queryParameters, <String, String>{'code': 'abc', 'state': 'xyz'});
  });

  test('erreur de certificat : le chargement est annulé et signalé, jamais ignoré', () {
    gate.sslError();
    expect(failures, <DriverLoginFailure>[DriverLoginFailure.refused]);
  });

  test('erreur de chargement : signalée pour le document principal seulement', () {
    gate.loadError(isMainFrame: false);
    expect(failures, isEmpty);
    gate.loadError(isMainFrame: true);
    expect(failures, <DriverLoginFailure>[DriverLoginFailure.noNetwork]);
  });

  group('réglages de la vue web', () {
    test('aucune interface JavaScript, aucune nouvelle fenêtre, saisie automatique exclue', () {
      final LoginWebViewSettings settings = LoginWebViewSettings.forBuild(developmentBuild: false);
      expect(settings.hasScriptBridge, isFalse);
      expect(settings.allowsNewWindows, isFalse);
      expect(settings.excludedFromAutofill, isTrue);
      expect(settings.pageScriptEnabled, isTrue, reason: 'le script du thème Keycloak (bouton « Afficher »)');
    });

    test('débogage désactivé hors développement, recette comprise', () {
      expect(LoginWebViewSettings.forBuild(developmentBuild: false).debuggingEnabled, isFalse);
      expect(LoginWebViewSettings.forBuild(developmentBuild: true).debuggingEnabled, isTrue);
    });

    test('dans les tests (version de débogage), la valeur par défaut suit le mode de compilation', () {
      expect(LoginWebViewSettings.forBuild().debuggingEnabled, isTrue);
    });
  });
}
