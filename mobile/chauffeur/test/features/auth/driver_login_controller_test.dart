import 'package:chauffeur/features/auth/auth_providers.dart';
import 'package:chauffeur/features/auth/driver_login_controller.dart';
import 'package:chauffeur/features/auth/driver_login_failure.dart';
import 'package:chauffeur/features/auth/pkce.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';

import 'auth_fakes.dart';

void main() {
  late AuthHarness h;
  late ProviderContainer container;

  void setUpHarness({bool online = true}) {
    h = AuthHarness(online: online);
    container = ProviderContainer(overrides: h.overrides);
    addTearDown(container.dispose);
  }

  DriverLoginController controller() => container.read(driverLoginControllerProvider.notifier);
  DriverLoginState current() => container.read(driverLoginControllerProvider).requireValue;

  /// Adresse de retour de Keycloak pour la demande en cours.
  Uri returnUrl({String? state, String? code = 'code-fictif', Map<String, String>? extra}) {
    final String requestState = current().authorizationUrl!.queryParameters['state']!;
    return Uri.parse('sn.fidju.chauffeur:/retour-test').replace(
      queryParameters: <String, String>{
        'state': state ?? requestState,
        'code': ?code,
        ...?extra,
      },
    );
  }

  group('demande d’autorisation', () {
    setUp(setUpHarness);

    test('code d’autorisation, PKCE S256, state, prompt=login, sans ui_locales', () async {
      await controller().begin();

      expect(current().phase, DriverLoginPhase.ready);
      final Uri url = current().authorizationUrl!;
      expect(url.origin, 'https://keycloak.exemple.test');
      expect(url.path, '/auth/realms/fidju/protocol/openid-connect/auth');
      final Map<String, String> q = url.queryParameters;
      expect(q['response_type'], 'code');
      expect(q['client_id'], 'fidju-tablette-test');
      expect(q['redirect_uri'], 'sn.fidju.chauffeur:/retour-test');
      expect(q['code_challenge_method'], 'S256');
      expect(q['code_challenge'], matches(RegExp(r'^[A-Za-z0-9_-]{43}$')));
      expect(q['state'], isNotEmpty);
      expect(q['prompt'], 'login');
      expect(q.containsKey('ui_locales'), isFalse, reason: 'français seul (ADR 0057)');
      expect(q.containsKey('code_verifier'), isFalse, reason: 'le vérificateur ne sort pas de la mémoire');
    });

    test('prompt=login et nouvel état dans chaque demande', () async {
      await controller().begin();
      final Map<String, String> first = current().authorizationUrl!.queryParameters;
      await controller().begin();
      final Map<String, String> second = current().authorizationUrl!.queryParameters;
      expect(second['prompt'], 'login');
      expect(second['state'], isNot(first['state']));
      expect(second['code_challenge'], isNot(first['code_challenge']));
    });

    test('la session web est effacée avant chaque demande, avant le chargement de la page', () async {
      await controller().begin();
      await controller().begin();
      expect(h.cleaner.clears, 2);
      expect(h.log.events, <String>['reseau', 'efface', 'reseau', 'efface']);
    });

    test('effacement impossible : pas de page de connexion', () async {
      h.cleaner.fail = true;
      await controller().begin();
      expect(current().phase, DriverLoginPhase.failed);
      expect(current().authorizationUrl, isNull);
    });
  });

  group('sans réseau', () {
    setUp(() => setUpHarness(online: false));

    test('la page n’est pas demandée, rien n’est effacé ni mis en file', () async {
      await controller().begin();
      expect(current().phase, DriverLoginPhase.failed);
      expect(current().failure, DriverLoginFailure.noNetwork);
      expect(current().authorizationUrl, isNull);
      expect(h.cleaner.clears, 0);
      expect(h.exchanger.received, isEmpty);
    });

    test('un deuxième essai sans réseau est compté (« Toujours pas de réseau »)', () async {
      await controller().begin();
      expect(current().failureCount, 1);
      await controller().begin();
      expect(current().failureCount, 2);
      h.probe.online = true;
      await controller().begin();
      expect(current().phase, DriverLoginPhase.ready);
    });
  });

  group('retour de Keycloak', () {
    setUp(setUpHarness);

    test('succès : échange avec le vérificateur PKCE, session ouverte', () async {
      await controller().begin();
      final String challenge = current().authorizationUrl!.queryParameters['code_challenge']!;
      await controller().handleReturn(returnUrl());

      expect(h.exchanger.received.single['code'], 'code-fictif');
      expect(h.exchanger.received.single['redirect'], 'sn.fidju.chauffeur:/retour-test');
      expect(PkcePair.challengeFor(h.exchanger.received.single['verifier']!), challenge);
      expect(h.session.signedIn, hasLength(1));
      expect(current().phase, DriverLoginPhase.idle);
    });

    test('state erroné ou absent : refusé, aucun échange, aucune session', () async {
      await controller().begin();
      await controller().handleReturn(returnUrl(state: 'autre-state'));
      expect(current().failure, DriverLoginFailure.refused);
      expect(h.exchanger.received, isEmpty);
      expect(h.session.signedIn, isEmpty);
    });

    test('une demande ne sert qu’une fois : le même retour rejoué est ignoré', () async {
      await controller().begin();
      final Uri url = returnUrl();
      await controller().handleReturn(url);
      await controller().handleReturn(url);
      expect(h.exchanger.received, hasLength(1));
    });

    test('code absent : refusé', () async {
      await controller().begin();
      await controller().handleReturn(returnUrl(code: null));
      expect(current().failure, DriverLoginFailure.refused);
    });

    test('erreur renvoyée par Keycloak : annulée (access_denied) ou refusée', () async {
      await controller().begin();
      await controller().handleReturn(returnUrl(code: null, extra: <String, String>{'error': 'access_denied'}));
      expect(current().failure, DriverLoginFailure.cancelled);
      await controller().begin();
      await controller().handleReturn(returnUrl(code: null, extra: <String, String>{'error': 'invalid_request'}));
      expect(current().failure, DriverLoginFailure.refused);
    });

    test('retour sans demande en cours : ignoré', () async {
      await controller().handleReturn(Uri.parse('sn.fidju.chauffeur:/retour-test?code=x&state=y'));
      expect(h.exchanger.received, isEmpty);
    });
  });

  group('une classe d’erreur, un test', () {
    setUp(setUpHarness);

    Future<void> failExchange(Object error) async {
      h.exchanger.failWith = error;
      await controller().begin();
      await controller().handleReturn(returnUrl());
    }

    test('annulé', () async {
      await failExchange(const DriverLoginException(DriverLoginFailure.cancelled));
      expect(current().failure, DriverLoginFailure.cancelled);
    });

    test('sans réseau pendant l’échange', () async {
      await failExchange(const NetworkUnavailable(NetworkFailure.unreachable));
      expect(current().failure, DriverLoginFailure.noNetwork);
      expect(h.session.signedIn, isEmpty);
    });

    test('refusé', () async {
      await failExchange(const DriverLoginException(DriverLoginFailure.refused));
      expect(current().failure, DriverLoginFailure.refused);
    });

    test('serveur en erreur, y compris une exception inattendue', () async {
      await failExchange(const DriverLoginException(DriverLoginFailure.serverError));
      expect(current().failure, DriverLoginFailure.serverError);
      await failExchange(StateError('texte inattendu avec un secret'));
      expect(current().failure, DriverLoginFailure.serverError);
      expect(current().toString(), isNot(contains('secret')));
    });

    test('jeton non conforme : refusé, jamais enregistré, session Keycloak fermée', () async {
      h.exchanger.grant = grantFor(driverJwt(roles: <String>['PASSENGER']), refreshToken: 'renouvellement-a-fermer');
      await controller().begin();
      await controller().handleReturn(returnUrl());

      expect(current().failure, DriverLoginFailure.invalidToken);
      expect(h.session.signedIn, isEmpty, reason: 'les jetons ne sont jamais enregistrés');
      expect(h.ender.ended, <String>['renouvellement-a-fermer']);
      expect(h.cleaner.clears, 2, reason: 'avant la demande, puis après le refus');
    });

    test('jeton avec un autre azp : refusé', () async {
      h.exchanger.grant = grantFor(driverJwt(azp: 'fidju-tablette-autre'));
      await controller().begin();
      await controller().handleReturn(returnUrl());
      expect(current().failure, DriverLoginFailure.invalidToken);
      expect(h.session.signedIn, isEmpty);
    });
  });

  test('ouverture de la session refusée par le contrôleur de session : serveur en erreur', () async {
    final AuthHarness failing = AuthHarness();
    final FakeSessionController refusing = FakeSessionController(const SessionSignedOut(), signInFails: true);
    final ProviderContainer c = ProviderContainer(overrides: <Override>[
      ...failing.overrides,
      sessionControllerProvider.overrideWith(() => refusing),
    ]);
    addTearDown(c.dispose);
    await c.read(driverLoginControllerProvider.notifier).begin();
    final Uri url = c.read(driverLoginControllerProvider).requireValue.authorizationUrl!;
    await c.read(driverLoginControllerProvider.notifier).handleReturn(
      Uri.parse('sn.fidju.chauffeur:/retour-test?code=c&state=${url.queryParameters['state']}'),
    );
    expect(c.read(driverLoginControllerProvider).requireValue.failure, DriverLoginFailure.serverError);
  });

  group('page en échec', () {
    setUp(setUpHarness);

    test('une erreur de certificat annule la page', () async {
      await controller().begin();
      controller().pageFailed(DriverLoginFailure.refused);
      expect(current().phase, DriverLoginPhase.failed);
      expect(current().failure, DriverLoginFailure.refused);
    });

    test('annulation par le chauffeur', () async {
      await controller().begin();
      controller().cancel();
      expect(current().phase, DriverLoginPhase.idle);
    });
  });

  test('par défaut, sans échangeur configuré, aucune connexion n’aboutit', () async {
    final AuthHarness base = AuthHarness();
    final List<Override> overrides = base.overrides..removeAt(3); // sans échangeur
    final ProviderContainer c = ProviderContainer(overrides: overrides);
    addTearDown(c.dispose);
    await expectLater(
      c.read(tabletCodeExchangerProvider).exchange(code: 'x', codeVerifier: 'y', redirectUri: Uri.parse('a:/b')),
      throwsA(isA<DriverLoginException>()),
    );
  });
}
