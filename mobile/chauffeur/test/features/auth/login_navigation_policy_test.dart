import 'package:chauffeur/features/auth/login_navigation_policy.dart';
import 'package:flutter_test/flutter_test.dart';

import 'auth_fakes.dart';

void main() {
  final LoginNavigationPolicy policy = LoginNavigationPolicy(testConfig);
  Uri u(String url) => Uri.parse(url);

  group('navigations du document principal', () {
    test('admises : origine exacte et chemin du royaume', () {
      for (final String url in <String>[
        'https://keycloak.exemple.test/auth/realms/fidju/protocol/openid-connect/auth?client_id=x',
        'https://keycloak.exemple.test/auth/realms/fidju/login-actions/authenticate',
        'https://KEYCLOAK.exemple.test/auth/realms/fidju/',
      ]) {
        expect(policy.decideMainFrame(u(url)), MainFrameDecision.allow, reason: url);
      }
    });

    test('refusées : autre origine, autre chemin, détours, autre schéma', () {
      for (final String url in <String>[
        'https://www.google.com',
        'https://keycloak.exemple.test.evil.test/auth/realms/fidju/',
        'https://keycloak.exemple.test:8443/auth/realms/fidju/',
        'http://keycloak.exemple.test/auth/realms/fidju/',
        'https://keycloak.exemple.test/',
        'https://keycloak.exemple.test/auth/realms/autre/',
        'https://keycloak.exemple.test/auth/realms/fidju/../../evil',
        'https://keycloak.exemple.test/auth/realms/fidju/%2e%2e/%2e%2e/evil',
        'https://keycloak.exemple.test/auth/resources/theme/page.html',
        'https://utilisateur@keycloak.exemple.test/auth/realms/fidju/',
        'intent://scan/#Intent;scheme=zxing;end',
        'tel:+221000000000',
        'mailto:gestionnaire@exemple.test',
        'sms:+221000000000',
        'file:///sdcard/secret.html',
        'content://contacts/people',
        'javascript:alert(1)',
        'data:text/html,<p>x</p>',
        'market://details?id=com.exemple',
      ]) {
        expect(policy.decideMainFrame(u(url)), MainFrameDecision.deny, reason: url);
      }
    });
  });

  group('adresse de retour', () {
    test('exacte : interceptée, paramètres ignorés', () {
      expect(policy.decideMainFrame(u('sn.fidju.chauffeur:/retour-test?code=abc&state=xyz')), MainFrameDecision.returnAddress);
      expect(policy.isReturnAddress(u('sn.fidju.chauffeur:/retour-test')), isTrue);
    });

    test('toute différence de schéma, d’hôte ou de chemin est refusée', () {
      for (final String url in <String>[
        'sn.fidju.autre:/retour-test?code=abc',
        'sn.fidju.chauffeur:/retour-test/autre?code=abc',
        'sn.fidju.chauffeur://hote/retour-test?code=abc',
        'https://keycloak.exemple.test/retour-test',
      ]) {
        expect(policy.decideMainFrame(u(url)), MainFrameDecision.deny, reason: url);
      }
    });
  });

  group('sous-ressources', () {
    test('admises : même origine, sous /auth/realms/fidju/ ou /auth/resources/', () {
      expect(policy.allowsSubresource(u('https://keycloak.exemple.test/auth/resources/abc/login/fidju/css/login.css')), isTrue);
      expect(policy.allowsSubresource(u('https://keycloak.exemple.test/auth/realms/fidju/avatar.png')), isTrue);
    });

    test('refusées : autre chemin, autre origine, autre schéma, détour', () {
      for (final String url in <String>[
        'https://keycloak.exemple.test/images/logo.png',
        'https://keycloak.exemple.test/auth/admin/master/console/',
        'https://fonts.googleapis.com/css?family=Outfit',
        'https://cdn.exemple.test/auth/resources/x.css',
        'http://keycloak.exemple.test/auth/resources/x.css',
        'https://keycloak.exemple.test/auth/resources/../../evil.js',
        'https://keycloak.exemple.test/auth/resources/%2e%2e/evil.js',
      ]) {
        expect(policy.allowsSubresource(u(url)), isFalse, reason: url);
      }
    });
  });
}
