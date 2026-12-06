import 'dart:async';
import 'dart:convert';
import 'dart:io' show SocketException, TlsException;

import 'package:flutter/foundation.dart' show kDebugMode;
import 'package:http/http.dart' as http;

import '../api/api_config.dart';
import '../api/api_problem.dart';
import 'session_tokens.dart';

/// Le serveur d'identité refuse définitivement le jeton de renouvellement
/// (`invalid_grant` : expiré, révoqué, session fermée) ou la requête elle-même
/// (autre réponse 4xx au format d'erreur OAuth : `invalid_client`, `unauthorized_client`, erreur de
/// configuration durable). La session est finie.
///
/// Toute autre exception levée par un [TokenRefresher] (réseau, serveur) est
/// une panne passagère : la session est conservée.
class TokenRefreshRejected implements Exception {
  const TokenRefreshRejected();

  @override
  String toString() => 'TokenRefreshRejected';
}

/// Panne passagère du point de jeton (réponse 5xx, 408, 429 ou illisible).
class TokenRefreshUnavailable implements Exception {
  const TokenRefreshUnavailable();

  @override
  String toString() => 'TokenRefreshUnavailable';
}

/// Obtient de nouveaux jetons avec le jeton de renouvellement. Choisi par chaque
/// app : le contrôleur de session ne dépend d'aucun client précis.
///
/// - jetons renvoyés : le nouveau jeton de renouvellement remplace l'ancien ;
/// - [TokenRefreshRejected] : échec définitif ;
/// - toute autre exception : panne passagère, la session est conservée.
abstract interface class TokenRefresher {
  Future<SessionGrant> refresh(String refreshToken);
}

/// Met fin à la session auprès du serveur d'identité (point de fin de session).
/// Au mieux : un échec n'est jamais remonté, l'appel n'est jamais mis en file.
abstract interface class SessionEnder {
  Future<void> end(String refreshToken);
}

/// Adresse de l'émetteur Keycloak (royaume FIDJU) et client public de l'app.
///
/// L'émetteur vient de `--dart-define=FIDJU_KEYCLOAK_ISSUER=<adresse du royaume>`
/// (par exemple `https://<hôte>/realms/fidju`). Le code ne contient aucune
/// adresse de recette ni de production.
class KeycloakConfig {
  const KeycloakConfig({
    required this.issuer,
    required this.clientId,
    this.requestTimeout = const Duration(seconds: 15),
    this.debug = kDebugMode,
  });

  /// Adresse de développement : Keycloak du `docker compose` local, vu depuis
  /// un émulateur Android. Utilisée en mode debug seulement, sans définition.
  static const String developmentEmulatorIssuer = 'http://10.0.2.2:8180/realms/fidju';

  static const String _fromEnvironment = String.fromEnvironment('FIDJU_KEYCLOAK_ISSUER');

  /// Lit `FIDJU_KEYCLOAK_ISSUER`, avec les mêmes règles que [ApiConfig.fromEnvironment] :
  /// hors mode debug, une adresse absente ou qui n'est pas en `https` est refusée
  /// au démarrage ([ApiConfigException]), sans repli. [issuer] et [debug] sont
  /// injectables pour les tests.
  factory KeycloakConfig.fromEnvironment({
    required String clientId,
    Duration requestTimeout = const Duration(seconds: 15),
    bool debug = kDebugMode,
    String issuer = _fromEnvironment,
  }) {
    if (issuer.isEmpty) {
      if (!debug) {
        throw const ApiConfigException(
          'FIDJU_KEYCLOAK_ISSUER est absente : une version de publication exige une adresse https.',
        );
      }
      return KeycloakConfig(
        issuer: Uri.parse(developmentEmulatorIssuer),
        clientId: clientId,
        requestTimeout: requestTimeout,
        debug: debug,
      );
    }
    final Uri? uri = Uri.tryParse(issuer);
    if (uri == null || !uri.hasAuthority || uri.host.isEmpty) {
      throw const ApiConfigException('FIDJU_KEYCLOAK_ISSUER n\'est pas une adresse valide.');
    }
    final KeycloakConfig config = KeycloakConfig(
      issuer: uri,
      clientId: clientId,
      requestTimeout: requestTimeout,
      debug: debug,
    );
    if (!config.allowsCredentials) {
      throw const ApiConfigException(
        'FIDJU_KEYCLOAK_ISSUER doit être en https (http est admis seulement en mode debug vers un hôte local).',
      );
    }
    return config;
  }

  /// Adresse du royaume, sans barre oblique finale.
  final Uri issuer;

  /// Client public de l'app (`fidju-passenger-app`, `fidju-driver-app`).
  final String clientId;

  final Duration requestTimeout;
  final bool debug;

  /// Vrai si l'adresse permet d'envoyer un jeton : `https`, ou, en mode debug
  /// seulement, `http` vers un hôte local.
  bool get allowsCredentials =>
      issuer.scheme == 'https' ||
      (debug && issuer.scheme == 'http' && ApiConfig.localHosts.contains(issuer.host));

  Uri get tokenEndpoint => _endpoint('token');
  Uri get logoutEndpoint => _endpoint('logout');

  Uri _endpoint(String name) {
    final String base = issuer.path.endsWith('/')
        ? issuer.path.substring(0, issuer.path.length - 1)
        : issuer.path;
    return issuer.replace(path: '$base/protocol/openid-connect/$name');
  }
}

/// POST de formulaire sans suivre de redirection ; les erreurs réseau
/// deviennent [NetworkUnavailable], sans reprendre le texte de l'exception.
Future<http.Response> _postForm(
  http.Client client,
  Uri url,
  Map<String, String> fields,
  Duration timeout,
) async {
  final http.Request request = http.Request('POST', url)
    ..followRedirects = false
    ..headers['Accept'] = 'application/json'
    ..bodyFields = fields;
  try {
    return await (() async => http.Response.fromStream(await client.send(request)))().timeout(
      timeout,
    );
  } on TimeoutException {
    throw const NetworkUnavailable(NetworkFailure.timeout);
  } on SocketException {
    throw const NetworkUnavailable(NetworkFailure.unreachable);
  } on TlsException {
    throw const NetworkUnavailable(NetworkFailure.unreachable);
  } on http.ClientException {
    throw const NetworkUnavailable(NetworkFailure.unreachable);
  }
}

/// Renouvellement par un client public (app passager) : `POST` sur le point de
/// jeton avec `grant_type=refresh_token` et le `client_id` de l'app.
///
/// L'app chauffeur n'utilise pas cette classe : son renouvellement passe par le
/// client confidentiel de la tablette et une assertion signée (ADR 0040).
class PublicClientTokenRefresher implements TokenRefresher {
  PublicClientTokenRefresher({required this.config, http.Client? httpClient})
    : _http = httpClient ?? http.Client() {
    if (!config.allowsCredentials) {
      throw const ApiConfigException('L\'adresse de l\'émetteur n\'autorise pas l\'envoi de jetons.');
    }
  }

  final KeycloakConfig config;
  final http.Client _http;

  @override
  Future<SessionGrant> refresh(String refreshToken) async {
    final http.Response response = await _postForm(
      _http,
      config.tokenEndpoint,
      <String, String>{
        'grant_type': 'refresh_token',
        'client_id': config.clientId,
        'refresh_token': refreshToken,
      },
      config.requestTimeout,
    );
    final Object? body = _json(response.bodyBytes);
    if (response.statusCode == 200 && body is Map<String, Object?>) {
      final Object? access = body['access_token'];
      final Object? refresh = body['refresh_token'];
      final Object? expiresIn = body['expires_in'];
      final Object? refreshExpiresIn = body['refresh_expires_in'];
      if (access is String && refresh is String && expiresIn is int) {
        return SessionGrant(
          accessToken: access,
          refreshToken: refresh,
          expiresIn: expiresIn,
          // Keycloak met 0 pour un jeton hors ligne ; ici le jeton expire avec la session.
          refreshExpiresIn: refreshExpiresIn is int ? refreshExpiresIn : 0,
        );
      }
      throw const TokenRefreshUnavailable();
    }
    // Refus : une réponse 4xx au format d'erreur OAuth (objet JSON avec un champ `error`
    // texte, RFC 6749 §5.2) est une décision du serveur
    // d'identité, pas une panne : `invalid_grant` (jeton expiré ou révoqué),
    // mais aussi `invalid_client`, `unauthorized_client` ou toute autre erreur de
    // configuration, qui ne disparaissent pas en réessayant. La session est
    // terminée, sans retenter. 408 et 429 sont transitoires : panne passagère.
    // Pannes passagères : 5xx, 408, 429, réponse illisible (corps non JSON, vide,
    // JSON sans champ `error` : pare-feu, proxy ; ou 200 incomplet), redirection (portail captif, proxy).
    final int status = response.statusCode;
    if (status >= 400 && status < 500 && status != 408 && status != 429 &&
        body is Map<String, Object?> &&
        body['error'] is String) {
      throw const TokenRefreshRejected();
    }
    throw const TokenRefreshUnavailable();
  }

  static Object? _json(List<int> bytes) {
    if (bytes.isEmpty) return null;
    try {
      return jsonDecode(utf8.decode(bytes, allowMalformed: true));
    } on FormatException {
      return null;
    }
  }
}

/// Fin de session auprès de Keycloak : `POST` sur le point de fin de session
/// avec le jeton de renouvellement. Au mieux, avec un délai court ; jamais mis
/// en file (ADR 0014, point 4).
class KeycloakSessionEnder implements SessionEnder {
  KeycloakSessionEnder({
    required this.config,
    http.Client? httpClient,
    this.timeout = const Duration(seconds: 5),
  }) : _http = httpClient ?? http.Client() {
    if (!config.allowsCredentials) {
      throw const ApiConfigException('L\'adresse de l\'émetteur n\'autorise pas l\'envoi de jetons.');
    }
  }

  final KeycloakConfig config;
  final Duration timeout;
  final http.Client _http;

  @override
  Future<void> end(String refreshToken) async {
    try {
      await _postForm(
        _http,
        config.logoutEndpoint,
        <String, String>{'client_id': config.clientId, 'refresh_token': refreshToken},
        timeout,
      );
    } on NetworkUnavailable {
      // Sans réseau : les jetons sont déjà effacés de l'appareil, rien n'est mis en file.
    }
  }
}
