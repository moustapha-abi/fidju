import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import 'driver_auth_config.dart';
import 'driver_login_failure.dart';
import 'driver_token_checks.dart';
import 'auth_providers.dart';
import 'pkce.dart';

/// Étape de la connexion.
enum DriverLoginPhase {
  /// Rien en cours.
  idle,

  /// Contrôle du réseau et effacement de la session web avant la demande.
  preparing,

  /// La page de Keycloak peut être chargée à l'adresse [DriverLoginState.authorizationUrl].
  ready,

  /// Échange du code contre les jetons et ouverture de la session.
  exchanging,

  /// Échec : voir [DriverLoginState.failure].
  failed,
}

/// État de la connexion pour l'interface. Ne porte ni jeton, ni code, ni `state`,
/// ni vérificateur PKCE : l'adresse de la demande ne contient que le défi `S256`.
class DriverLoginState {
  const DriverLoginState._(this.phase, {this.authorizationUrl, this.failure, this.failureCount = 0});

  const DriverLoginState.idle() : this._(DriverLoginPhase.idle);
  const DriverLoginState.preparing() : this._(DriverLoginPhase.preparing);
  const DriverLoginState.exchanging() : this._(DriverLoginPhase.exchanging);
  const DriverLoginState.ready(Uri url) : this._(DriverLoginPhase.ready, authorizationUrl: url);
  const DriverLoginState.failed(DriverLoginFailure failure, {int count = 1})
    : this._(DriverLoginPhase.failed, failure: failure, failureCount: count);

  final DriverLoginPhase phase;
  final Uri? authorizationUrl;
  final DriverLoginFailure? failure;

  /// Nombre d'échecs de même classe d'affilée (« Toujours pas de réseau »).
  final int failureCount;
}

/// Demande d'autorisation (ADR 0055, règle 4 e ; ADR 0057) : code d'autorisation,
/// PKCE `S256`, `prompt=login`, aucun `ui_locales` (français seul).
Uri buildAuthorizationUrl(
  DriverAuthConfig config, {
  required String codeChallenge,
  required String state,
}) => config.authorizationEndpoint.replace(
  queryParameters: <String, String>{
    'response_type': 'code',
    'client_id': config.clientId,
    'redirect_uri': config.redirectUri.toString(),
    'scope': 'openid',
    'state': state,
    'code_challenge': codeChallenge,
    'code_challenge_method': 'S256',
    'prompt': 'login',
  },
);

/// Connexion du chauffeur par la page de Keycloak intégrée (ADR 0055, décision 3).
///
/// Le matricule et le mot de passe sont saisis dans la page de Keycloak : ils ne
/// passent jamais par ce code. `state` et le vérificateur PKCE ne vivent qu'en
/// mémoire, pour une seule demande. Rien n'est mis en file, jamais.
class DriverLoginController extends AsyncNotifier<DriverLoginState> {
  PkcePair? _pkce;
  String? _expectedState;

  @override
  Future<DriverLoginState> build() async => const DriverLoginState.idle();

  /// Prépare une demande : réseau, effacement de la session web, puis adresse
  /// de la page de connexion. Sans réseau, la page n'est pas chargée.
  Future<void> begin() async {
    await future; // l'état initial est posé avant toute transition
    _forget();
    final int previousOffline = _offlineStreak();
    state = const AsyncData<DriverLoginState>(DriverLoginState.preparing());
    final DriverAuthConfig config = ref.read(driverAuthConfigProvider);
    final bool online = await ref.read(networkProbeProvider).canReach(config.keycloakOrigin.host);
    if (!online) {
      state = AsyncData<DriverLoginState>(
        DriverLoginState.failed(DriverLoginFailure.noNetwork, count: previousOffline + 1),
      );
      return;
    }
    try {
      // Avant chaque demande : un plantage ou un redémarrage a pu sauter la
      // déconnexion.
      await ref.read(webSessionCleanerProvider).clear();
    } on Object {
      state = const AsyncData<DriverLoginState>(DriverLoginState.failed(DriverLoginFailure.serverError));
      return;
    }
    final PkcePair pkce = PkcePair.generate();
    final String requestState = generateState();
    _pkce = pkce;
    _expectedState = requestState;
    state = AsyncData<DriverLoginState>(
      DriverLoginState.ready(buildAuthorizationUrl(config, codeChallenge: pkce.challenge, state: requestState)),
    );
  }

  /// Le chauffeur quitte la page sans se connecter.
  void cancel() {
    _forget();
    state = const AsyncData<DriverLoginState>(DriverLoginState.idle());
  }

  /// Une erreur de chargement de la page (certificat refusé, réseau coupé).
  void pageFailed(DriverLoginFailure failure) {
    if (state.value?.phase != DriverLoginPhase.ready) return;
    _forget();
    state = AsyncData<DriverLoginState>(DriverLoginState.failed(failure));
  }

  /// Adresse de retour interceptée par la vue web : vérifie `state`, échange le
  /// code, contrôle le jeton, puis ouvre la session.
  Future<void> handleReturn(Uri returnUrl) async {
    await future;
    if (state.value?.phase != DriverLoginPhase.ready) return;
    final String? expectedState = _expectedState;
    final PkcePair? pkce = _pkce;
    _forget(); // une demande ne sert qu'une fois
    final Map<String, String> params = returnUrl.queryParameters;
    if (expectedState == null || pkce == null || params['state'] != expectedState) {
      // Retour qui ne correspond à aucune demande : jamais un mot de passe faux.
      return _fail(DriverLoginFailure.serverError);
    }
    final String? error = params['error'];
    if (error != null) {
      return _fail(error == 'access_denied' ? DriverLoginFailure.cancelled : DriverLoginFailure.serverError);
    }
    final String? code = params['code'];
    if (code == null || code.isEmpty) return _fail(DriverLoginFailure.serverError);

    state = const AsyncData<DriverLoginState>(DriverLoginState.exchanging());
    final DriverAuthConfig config = ref.read(driverAuthConfigProvider);
    SessionGrant? grant;
    try {
      grant = await ref.read(tabletCodeExchangerProvider).exchange(
        code: code,
        codeVerifier: pkce.verifier,
        redirectUri: config.redirectUri,
      );
      verifyDriverToken(grant.accessToken, clientId: config.clientId);
      await ref.read(sessionControllerProvider.notifier).signIn(grant);
      state = const AsyncData<DriverLoginState>(DriverLoginState.idle());
      try {
        await ref.read(signedInHookProvider)();
      } on Object {
        // Au mieux : la connexion est faite, un échec du contrôle n'y change rien.
      }
    } on DriverLoginException catch (exception) {
      await _rejectGrant(grant);
      _fail(exception.failure);
    } on NetworkUnavailable {
      await _rejectGrant(grant);
      _fail(DriverLoginFailure.noNetwork);
    } on SessionException {
      await _rejectGrant(grant);
      _fail(DriverLoginFailure.serverError);
    } on Object {
      // Le message d'une exception inconnue pourrait reprendre des données : rien n'en sort.
      await _rejectGrant(grant);
      _fail(DriverLoginFailure.serverError);
    }
  }

  /// Jeton refusé : jamais enregistré. La session de Keycloak est fermée (au
  /// mieux, sans mise en file) et la session web effacée.
  Future<void> _rejectGrant(SessionGrant? grant) async {
    if (grant != null) {
      try {
        await ref.read(sessionEnderProvider).end(grant.refreshToken);
      } on Object {
        // Au mieux : un échec ne change pas le refus.
      }
    }
    try {
      await ref.read(webSessionCleanerProvider).clear();
    } on Object {
      // Idem.
    }
  }

  void _fail(DriverLoginFailure failure) {
    state = AsyncData<DriverLoginState>(DriverLoginState.failed(failure));
  }

  int _offlineStreak() {
    final DriverLoginState? current = state.value;
    return current?.failure == DriverLoginFailure.noNetwork ? current!.failureCount : 0;
  }

  void _forget() {
    _pkce = null;
    _expectedState = null;
  }
}

final AsyncNotifierProvider<DriverLoginController, DriverLoginState> driverLoginControllerProvider =
    AsyncNotifierProvider<DriverLoginController, DriverLoginState>(DriverLoginController.new);
