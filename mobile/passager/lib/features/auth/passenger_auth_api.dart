import 'package:fidju_shared/fidju_shared.dart';

/// Réponse de `requestOtp` : la demande de code, sans secret.
class OtpRequestCreated {
  const OtpRequestCreated({
    required this.otpRequestId,
    required this.expiresAt,
    required this.resendAvailableAt,
  });

  final String otpRequestId;

  /// Fin de validité du code.
  final DateTime expiresAt;

  /// Heure à partir de laquelle un nouveau code peut être demandé.
  final DateTime resendAvailableAt;
}

/// Réponse `2xx` de `verifyOtp` sans jetons lisibles. Le code a été consommé côté
/// serveur : un renvoi de la même vérification recevrait `422 OTP_EXPIRED`. À ne pas
/// confondre avec un `502` du frontal (`ApiProblem`), dont on ignore si le code l'est.
/// Aucun élément de la réponse n'est gardé ni affiché.
class OtpVerificationUnreadable implements Exception {
  const OtpVerificationUnreadable();

  @override
  String toString() => 'OtpVerificationUnreadable()';
}

/// Connexion du passager par code SMS : `requestOtp` et `verifyOtp` du contrat.
///
/// Aucun des deux appels ne joint de jeton et aucun ne passe par la file locale
/// (ADR 0014, point 4). `verifyOtp` ne porte pas d'`Idempotency-Key` (choix du
/// contrat : sa réponse contient les jetons). Le champ `language` de `requestOtp`
/// vaut toujours `fr` : la valeur `wo` du contrat est réservée (ADR 0057).
class PassengerAuthApi {
  PassengerAuthApi(this._client);

  final ApiClient _client;

  /// Demande un code pour [phoneNumber] (forme du contrat). [idempotencyKey]
  /// est généré par l'appelant et gardé en mémoire le temps des renvois de la
  /// même demande ([IdempotencyKey.generate]).
  Future<OtpRequestCreated> requestOtp({
    required String phoneNumber,
    required String idempotencyKey,
  }) async {
    final ApiResponse response = await _client.post(
      ApiOperation.requestOtp.path,
      body: <String, Object?>{'phoneNumber': phoneNumber, 'language': 'fr'},
      idempotencyKey: idempotencyKey,
      authenticated: false,
    );
    final Object? body = response.json;
    if (body is Map<String, Object?>) {
      final Object? id = body['otpRequestId'];
      final DateTime? expiresAt = _date(body['expiresAt']);
      final DateTime? resendAt = _date(body['resendAvailableAt']);
      if (id is String && id.isNotEmpty && expiresAt != null && resendAt != null) {
        return OtpRequestCreated(
          otpRequestId: id,
          expiresAt: expiresAt,
          resendAvailableAt: resendAt,
        );
      }
    }
    throw _unreadable();
  }

  /// Vérifie [code] pour la demande [otpRequestId]. Rend les jetons à remettre
  /// à `SessionController.signIn`.
  Future<SessionGrant> verifyOtp({
    required String otpRequestId,
    required String phoneNumber,
    required String code,
  }) async {
    final ApiResponse response = await _client.post(
      ApiOperation.verifyOtp.path,
      body: <String, Object?>{
        'otpRequestId': otpRequestId,
        'phoneNumber': phoneNumber,
        'code': code,
      },
      authenticated: false,
    );
    final Object? body = response.json;
    if (body is Map<String, Object?>) {
      final Object? access = body['accessToken'];
      final Object? refresh = body['refreshToken'];
      final Object? expiresIn = body['expiresIn'];
      final Object? refreshExpiresIn = body['refreshExpiresIn'];
      if (access is String && refresh is String && expiresIn is int && refreshExpiresIn is int) {
        return SessionGrant(
          accessToken: access,
          refreshToken: refresh,
          expiresIn: expiresIn,
          refreshExpiresIn: refreshExpiresIn,
        );
      }
    }
    throw const OtpVerificationUnreadable();
  }

  static DateTime? _date(Object? value) => value is String ? DateTime.tryParse(value) : null;

  /// Réponse 2xx hors contrat de `requestOtp` : traitée comme une panne du serveur.
  static ApiProblem _unreadable() => const ApiProblem(status: 502);
}
