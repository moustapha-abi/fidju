import 'dart:async';
import 'dart:convert';
import 'dart:io' show SocketException, TlsException;

import 'package:fidju_shared/fidju_shared.dart';
import 'package:http/http.dart' as http;

import 'driver_auth_config.dart';
import 'driver_login_failure.dart';

/// Type d'assertion du client (RFC 7523), méthode « Signed JWT » de Keycloak.
const String clientAssertionType = 'urn:ietf:params:oauth:client-assertion-type:jwt-bearer';

/// Signature de l'assertion JWT du client de la tablette (ADR 0040, point 2).
///
/// L'implémentation de l'app est `KeystoreClientAssertionSigner` (clé EC P-256 de
/// l'Android Keystore), branchée sur `clientAssertionSignerProvider`.
abstract interface class ClientAssertionSigner {
  /// Assertion signée, à usage unique, pour le point d'appel [endpoint]. Toute
  /// exception levée est une panne passagère pour l'appelant.
  Future<String> sign({required Uri endpoint});
}

/// Signataire par défaut : aucune clé n'est branchée.
class UnconfiguredClientAssertionSigner implements ClientAssertionSigner {
  const UnconfiguredClientAssertionSigner();

  @override
  Future<String> sign({required Uri endpoint}) => Future<String>.error(const TokenRefreshUnavailable());
}

/// Points d'appel de Keycloak dérivés de [DriverAuthConfig].
extension DriverAuthEndpoints on DriverAuthConfig {
  Uri get tokenEndpoint =>
      keycloakOrigin.replace(path: '${DriverAuthConfig.realmPath}protocol/openid-connect/token');

  Uri get logoutEndpoint =>
      keycloakOrigin.replace(path: '${DriverAuthConfig.realmPath}protocol/openid-connect/logout');
}

/// Renouvellement des jetons sur le client confidentiel de la tablette : le
/// `client_id` est celui de [DriverAuthConfig] et le client s'authentifie par
/// l'assertion signée.
///
/// - refus définitif du serveur d'identité (4xx au format d'erreur OAuth, sauf
///   408, 429, `invalid_client` et `unauthorized_client`) : [TokenRefreshRejected],
///   la session prend fin ;
/// - coupure, 5xx, redirection, réponse illisible, refus d'authentification du
///   client (ADR 0040, point 7), assertion impossible à signer : panne passagère,
///   la session est conservée.
class TabletTokenRefresher implements TokenRefresher {
  TabletTokenRefresher({
    required this.config,
    required this.signer,
    http.Client? httpClient,
    this.timeout = const Duration(seconds: 15),
  }) : _http = httpClient ?? http.Client();

  final DriverAuthConfig config;
  final ClientAssertionSigner signer;
  final Duration timeout;
  final http.Client _http;

  /// Ferme le transport HTTP (appelé à la libération du fournisseur).
  void close() => _http.close();

  @override
  Future<SessionGrant> refresh(String refreshToken) async {
    final Uri endpoint = config.tokenEndpoint;
    final String assertion;
    try {
      assertion = await signer.sign(endpoint: endpoint);
    } on Object {
      // Contrat de [ClientAssertionSigner] : toute panne de signature est passagère.
      throw const TokenRefreshUnavailable();
    }
    final http.Response response = await _postForm(_http, endpoint, <String, String>{
      'grant_type': 'refresh_token',
      'client_id': config.clientId,
      'client_assertion_type': clientAssertionType,
      'client_assertion': assertion,
      'refresh_token': refreshToken,
    }, timeout);
    final Object? body = _json(response.bodyBytes);
    if (response.statusCode == 200) {
      final SessionGrant? grant = _grantFrom(body);
      if (grant != null) return grant;
      throw const TokenRefreshUnavailable();
    }
    final int status = response.statusCode;
    final Object? error = body is Map<String, Object?> ? body['error'] : null;
    // ADR 0040, point 7 : un refus lié à l'authentification du client (assertion expirée ou
    // pas encore valide, horloge qui dérive) est traité comme une erreur réseau, sans fermer
    // la session. `invalid_grant` et les autres erreurs OAuth 4xx mettent fin à la session.
    if (status >= 400 &&
        status < 500 &&
        status != 408 &&
        status != 429 &&
        error is String &&
        error != 'invalid_client' &&
        error != 'unauthorized_client') {
      throw const TokenRefreshRejected();
    }
    throw const TokenRefreshUnavailable();
  }
}

/// Jetons d'une réponse 200 du point de jeton ; `null` si elle est inutilisable.
SessionGrant? _grantFrom(Object? body) {
  if (body is! Map<String, Object?>) return null;
  final Object? access = body['access_token'];
  final Object? refresh = body['refresh_token'];
  final Object? expiresIn = body['expires_in'];
  final Object? refreshExpiresIn = body['refresh_expires_in'];
  if (access is String && refresh is String && expiresIn is int) {
    return SessionGrant(
      accessToken: access,
      refreshToken: refresh,
      expiresIn: expiresIn,
      refreshExpiresIn: refreshExpiresIn is int ? refreshExpiresIn : 0,
    );
  }
  return null;
}

/// Échange du code d'autorisation contre des jetons, sur le client confidentiel
/// de la tablette (ADR 0040, point 2) : `authorization_code` avec le
/// vérificateur PKCE et une assertion neuve signée par la clé du Keystore. Aucun
/// secret client. Le contrôle du jeton (rôle, `azp`) reste fait par l'appelant.
///
/// - 200 exploitable : [SessionGrant] ;
/// - coupure ou délai : [NetworkUnavailable] ;
/// - refus de Keycloak (`invalid_grant`, `invalid_client`, `unauthorized_client`,
///   autre 4xx), redirection, 5xx, réponse illisible, assertion impossible à
///   signer : [DriverLoginException] `serverError`. Le chauffeur ne peut rien
///   corriger lui-même, il relance la connexion avec un code neuf ;
/// - jamais de nouvel essai du même code (à usage unique).
///
/// Ni le code, ni le vérificateur, ni l'assertion, ni les jetons n'apparaissent
/// dans une exception ou dans [toString].
class TabletKeycloakCodeExchanger implements TabletCodeExchanger {
  TabletKeycloakCodeExchanger({
    required this.config,
    required this.signer,
    http.Client? httpClient,
    this.timeout = const Duration(seconds: 15),
  }) : _http = httpClient ?? http.Client();

  final DriverAuthConfig config;
  final ClientAssertionSigner signer;
  final Duration timeout;
  final http.Client _http;

  /// Ferme le transport HTTP (appelé à la libération du fournisseur).
  void close() => _http.close();

  @override
  Future<SessionGrant> exchange({
    required String code,
    required String codeVerifier,
    required Uri redirectUri,
  }) async {
    final Uri endpoint = config.tokenEndpoint;
    final String assertion;
    try {
      assertion = await signer.sign(endpoint: endpoint);
    } on Object {
      throw const DriverLoginException(DriverLoginFailure.serverError);
    }
    final http.Response response = await _postForm(_http, endpoint, <String, String>{
      'grant_type': 'authorization_code',
      'client_id': config.clientId,
      'client_assertion_type': clientAssertionType,
      'client_assertion': assertion,
      'code': code,
      'code_verifier': codeVerifier,
      'redirect_uri': redirectUri.toString(),
    }, timeout);
    if (response.statusCode == 200) {
      final SessionGrant? grant = _grantFrom(_json(response.bodyBytes));
      if (grant != null) return grant;
    }
    throw const DriverLoginException(DriverLoginFailure.serverError);
  }

  @override
  String toString() => 'TabletKeycloakCodeExchanger()';
}

/// Fin de session auprès de Keycloak sur le client de la tablette. Au mieux :
/// jamais d'exception, jamais de mise en file (ADR 0014, point 4).
class TabletSessionEnder implements SessionEnder {
  TabletSessionEnder({
    required this.config,
    required this.signer,
    http.Client? httpClient,
    this.timeout = const Duration(seconds: 5),
  }) : _http = httpClient ?? http.Client();

  final DriverAuthConfig config;
  final ClientAssertionSigner signer;
  final Duration timeout;
  final http.Client _http;

  /// Ferme le transport HTTP (appelé à la libération du fournisseur).
  void close() => _http.close();

  @override
  Future<void> end(String refreshToken) async {
    try {
      final Uri endpoint = config.logoutEndpoint;
      final String assertion = await signer.sign(endpoint: endpoint);
      await _postForm(_http, endpoint, <String, String>{
        'client_id': config.clientId,
        'client_assertion_type': clientAssertionType,
        'client_assertion': assertion,
        'refresh_token': refreshToken,
      }, timeout);
    } on Object {
      // Les jetons sont déjà effacés de l'appareil : un échec ne change rien.
    }
  }
}

Object? _json(List<int> bytes) {
  if (bytes.isEmpty) return null;
  try {
    return jsonDecode(utf8.decode(bytes, allowMalformed: true));
  } on FormatException {
    return null;
  }
}

/// POST de formulaire sans suivre de redirection ; les erreurs réseau deviennent
/// [NetworkUnavailable], sans reprendre le texte de l'exception.
Future<http.Response> _postForm(http.Client client, Uri url, Map<String, String> fields, Duration timeout) async {
  final http.Request request = http.Request('POST', url)
    ..followRedirects = false
    ..headers['Accept'] = 'application/json'
    ..bodyFields = fields;
  try {
    return await (() async => http.Response.fromStream(await client.send(request)))().timeout(timeout);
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
