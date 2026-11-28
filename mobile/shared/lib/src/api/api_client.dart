import 'dart:async';
import 'dart:convert';
import 'dart:io' show SocketException, TlsException;

import 'package:http/http.dart' as http;

import 'access_token_source.dart';
import 'api_config.dart';
import 'api_problem.dart';
import 'idempotency_key.dart';

/// Réponse réussie (2xx) du cœur.
class ApiResponse {
  const ApiResponse({
    required this.status,
    required this.headers,
    this.json,
    this.replayed = false,
  });

  final int status;

  /// En-têtes de la réponse, clés en minuscules.
  final Map<String, String> headers;

  /// Corps JSON décodé (`Map`, `List`, valeur simple) ; `null` si le corps est vide.
  final Object? json;

  /// Vrai si le serveur a rejoué une réponse mémorisée (`Idempotent-Replayed: true`).
  final bool replayed;
}

/// Client HTTP JSON du cœur FIDJU, au-dessus d'un [http.Client] injectable.
///
/// - Joint `Authorization: Bearer` fourni par [AccessTokenSource] : il ne lit
///   ni ne stocke aucun jeton.
/// - Joint l'`Idempotency-Key` donnée par l'appelant, inchangée à chaque
///   renvoi : l'appelant la génère une fois par action ([IdempotencyKey.generate]).
/// - Lève [ApiProblem] pour une réponse non 2xx et [NetworkUnavailable] pour
///   une coupure ou un délai dépassé.
/// - Ne joint le jeton que si [ApiConfig.allowsCredentials] ; ne suit aucune
///   redirection (une 3xx devient un [ApiProblem] inconnu).
/// - N'écrit aucun journal. Aucun message d'exception ne reprend le corps de
///   la requête ni l'en-tête `Authorization`.
class ApiClient {
  ApiClient({
    required this.config,
    http.Client? httpClient,
    this.tokens,
    this.now,
  }) : _http = httpClient ?? http.Client();

  final ApiConfig config;
  final AccessTokenSource? tokens;
  final http.Client _http;

  /// Horloge utilisée pour lire un `Retry-After` en date ; l'heure du système
  /// par défaut.
  final DateTime Function()? now;

  Future<ApiResponse> get(
    String path, {
    Map<String, String>? query,
    Duration? timeout,
    bool authenticated = true,
  }) => _send('GET', path, query: query, timeout: timeout, authenticated: authenticated);

  Future<ApiResponse> post(
    String path, {
    Object? body,
    String? idempotencyKey,
    Map<String, String>? query,
    Duration? timeout,
    bool authenticated = true,
  }) => _send(
    'POST', path, body: body, idempotencyKey: idempotencyKey, query: query,
    timeout: timeout, authenticated: authenticated,
  );

  Future<ApiResponse> put(
    String path, {
    Object? body,
    String? idempotencyKey,
    Map<String, String>? query,
    Duration? timeout,
    bool authenticated = true,
  }) => _send(
    'PUT', path, body: body, idempotencyKey: idempotencyKey, query: query,
    timeout: timeout, authenticated: authenticated,
  );

  Future<ApiResponse> patch(
    String path, {
    Object? body,
    String? idempotencyKey,
    Map<String, String>? query,
    Duration? timeout,
    bool authenticated = true,
  }) => _send(
    'PATCH', path, body: body, idempotencyKey: idempotencyKey, query: query,
    timeout: timeout, authenticated: authenticated,
  );

  Future<ApiResponse> delete(
    String path, {
    String? idempotencyKey,
    Map<String, String>? query,
    Duration? timeout,
    bool authenticated = true,
  }) => _send(
    'DELETE', path, idempotencyKey: idempotencyKey, query: query,
    timeout: timeout, authenticated: authenticated,
  );

  /// Libère le client HTTP sous-jacent.
  void close() => _http.close();

  Uri _uri(String path, Map<String, String>? query) {
    final Uri base = config.baseUrl;
    final String basePath = base.path.endsWith('/')
        ? base.path.substring(0, base.path.length - 1)
        : base.path;
    return base.replace(
      path: '$basePath${path.startsWith('/') ? path : '/$path'}',
      queryParameters: query == null || query.isEmpty ? null : query,
    );
  }

  Future<ApiResponse> _send(
    String method,
    String path, {
    Object? body,
    String? idempotencyKey,
    Map<String, String>? query,
    Duration? timeout,
    required bool authenticated,
  }) async {
    assert(
      idempotencyKey == null || IdempotencyKey.isValid(idempotencyKey),
      'La clé d\'idempotence doit être un UUID v4 généré par IdempotencyKey.generate().',
    );
    final Map<String, String> headers = <String, String>{
      'Accept': 'application/json, application/problem+json',
      'Accept-Language': config.acceptLanguage,
    };
    // Le jeton ne part qu'en https (http vers un hôte local en debug seulement).
    if (authenticated && tokens != null && config.allowsCredentials) {
      final String? token = await tokens!.accessToken();
      if (token != null && token.isNotEmpty) headers['Authorization'] = 'Bearer $token';
    }
    if (idempotencyKey != null) headers['Idempotency-Key'] = idempotencyKey;

    final http.Request request = http.Request(method, _uri(path, query));
    if (body != null) {
      headers['Content-Type'] = 'application/json; charset=utf-8';
      request.body = jsonEncode(body);
    }
    request.headers.addAll(headers);
    // Le cœur n'émet aucune redirection : une 3xx est une réponse inconnue, jamais suivie.
    request.followRedirects = false;

    final http.Response response;
    try {
      // Un seul délai pour l'envoi, les en-têtes et la lecture complète du corps.
      response = await (() async => http.Response.fromStream(await _http.send(request)))()
          .timeout(timeout ?? config.requestTimeout);
    } on TimeoutException {
      throw const NetworkUnavailable(NetworkFailure.timeout);
    } on SocketException {
      throw const NetworkUnavailable(NetworkFailure.unreachable);
    } on TlsException {
      throw const NetworkUnavailable(NetworkFailure.unreachable);
    } on http.ClientException {
      throw const NetworkUnavailable(NetworkFailure.unreachable);
    }

    final Map<String, String> responseHeaders = <String, String>{
      for (final MapEntry<String, String> entry in response.headers.entries)
        entry.key.toLowerCase(): entry.value,
    };
    final Object? decoded = _decode(response.bodyBytes);
    if (response.statusCode >= 200 && response.statusCode < 300) {
      return ApiResponse(
        status: response.statusCode,
        headers: responseHeaders,
        json: decoded,
        replayed: responseHeaders['idempotent-replayed']?.toLowerCase() == 'true',
      );
    }
    throw ApiProblem.fromResponse(
      status: response.statusCode,
      headers: responseHeaders,
      body: decoded,
      now: now,
    );
  }

  /// Corps JSON, ou `null` s'il est vide ou n'est pas du JSON.
  static Object? _decode(List<int> bytes) {
    if (bytes.isEmpty) return null;
    try {
      return jsonDecode(utf8.decode(bytes, allowMalformed: true));
    } on FormatException {
      return null;
    }
  }
}
