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
    expect(failures, <DriverLoginFailure>[DriverLoginFailure.insecureConnection]);
  });

  test('erreur de chargement : signalée pour le document principal seulement', () {
    gate.loadError(isMainFrame: false);
    expect(failures, isEmpty);
    gate.loadError(isMainFrame: true);
    expect(failures, <DriverLoginFailure>[DriverLoginFailure.noNetwork]);
  });

  group('réglages de la vue web', () {
    test('aucune interface JavaScript, aucune nouvelle fenêtre, saisie automatique exclue', () {
      final LoginWebViewSettings settings = LoginWebViewSettings.forBuild(debugMode: false, explicitFlag: false);
      expect(settings.hasScriptBridge, isFalse);
      expect(settings.allowsNewWindows, isFalse);
      expect(settings.excludedFromAutofill, isTrue);
      expect(settings.pageScriptEnabled, isTrue, reason: 'le script du thème Keycloak (bouton « Afficher »)');
    });

    test('débogage : actif seulement en compilation de débogage avec le drapeau explicite', () {
      bool enabled({required bool debugMode, required bool flag}) =>
          LoginWebViewSettings.forBuild(debugMode: debugMode, explicitFlag: flag).debuggingEnabled;
      expect(enabled(debugMode: true, flag: false), isFalse, reason: 'APK de recette (--debug) sans drapeau');
      expect(enabled(debugMode: true, flag: true), isTrue, reason: 'développement');
      expect(enabled(debugMode: false, flag: true), isFalse, reason: 'version publiée, même avec le drapeau');
      expect(enabled(debugMode: false, flag: false), isFalse);
    });

    test('sans paramètre, coupé : le drapeau est faux par défaut', () {
      expect(LoginWebViewSettings.developmentFlag, isFalse);
      expect(LoginWebViewSettings.forBuild().debuggingEnabled, isFalse);
    });

    test('la valeur false est bien transmise à Android (jamais omise)', () async {
      final List<bool> sent = <bool>[];
      await applyWebViewDebugging(
        LoginWebViewSettings.forBuild(debugMode: true, explicitFlag: false),
        enable: (bool v) async => sent.add(v),
      );
      await applyWebViewDebugging(
        LoginWebViewSettings.forBuild(debugMode: true, explicitFlag: true),
        enable: (bool v) async => sent.add(v),
      );
      expect(sent, <bool>[false, true]);
    });
  });

  group('réponse HTTP en erreur', () {
    test('document principal en 500, 502 ou 503 : échec du serveur, bouton « Réessayer » possible (pas les 4xx : pages d’échec ou « trop d’essais » de Keycloak)', () {
      for (final int status in <int>[500, 502, 503]) {
        failures.clear();
        gate.httpError(requestUri: Uri.parse(inside), status: status);
        expect(failures, <DriverLoginFailure>[DriverLoginFailure.serverError], reason: '$status');
      }
    });

    test('sous-ressource en erreur (feuille de style, image) : sans effet', () {
      gate.httpError(
        requestUri: Uri.parse('https://keycloak.exemple.test/auth/resources/abc/login/fidju/css/login.css'),
        status: 404,
      );
      gate.httpError(requestUri: Uri.parse('https://autre.exemple.test/x.png'), status: 500);
      expect(failures, isEmpty);
    });

    test('réponse réussie, redirection ou données absentes : sans effet', () {
      gate.httpError(requestUri: Uri.parse(inside), status: 200);
      gate.httpError(requestUri: Uri.parse(inside), status: 400);
      gate.httpError(requestUri: Uri.parse(inside), status: 429);
      gate.httpError(requestUri: Uri.parse(inside), status: 302);
      gate.httpError(requestUri: null, status: 500);
      gate.httpError(requestUri: Uri.parse(inside), status: null);
      expect(failures, isEmpty);
    });
  });
}
