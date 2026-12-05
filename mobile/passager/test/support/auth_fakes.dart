import 'dart:async';
import 'dart:convert';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:passager/features/auth/login_controller.dart';
import 'package:passager/features/auth/passenger_auth_api.dart';
import 'package:passager/features/auth/privacy_policy.dart';

/// JWT non signé portant `sub`, pour la session de test.
String fakeJwt(String subject) {
  String part(Map<String, Object?> json) =>
      base64Url.encode(utf8.encode(jsonEncode(json))).replaceAll('=', '');
  return '${part(<String, Object?>{'alg': 'none'})}.${part(<String, Object?>{'sub': subject})}.sig';
}

const String testUserId = 'aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa';

/// Stockage des jetons en mémoire ; peut retenir la lecture du démarrage.
class MemoryTokenStore implements TokenStore {
  SessionTokens? tokens;
  String? lastUser;
  Completer<void>? readGate;

  @override
  Future<SessionTokens?> read() async {
    await readGate?.future;
    return tokens;
  }

  @override
  Future<void> write(SessionTokens value) async {
    tokens = value;
    lastUser = value.userId;
  }

  @override
  Future<void> clear() async => tokens = null;

  @override
  Future<String?> readLastUserId() async => lastUser;

  @override
  Future<void> clearLastUserId() async => lastUser = null;
}

/// Faux de l'API de connexion : réponses scriptées, appels notés.
class FakeAuthApi implements PassengerAuthApi {
  final List<({String phone, String key})> requests = <({String phone, String key})>[];
  final List<({String id, String phone, String code})> verifications =
      <({String id, String phone, String code})>[];

  Object? requestFailure;
  Object? verifyFailure;

  /// Rend un jeton d'accès sans revendication `sub` (la session le refuse).
  bool opaqueToken = false;
  Completer<void>? requestGate;
  Completer<void>? verifyGate;
  DateTime resendAt = DateTime.utc(2026, 11, 22, 10, 1);

  @override
  Future<OtpRequestCreated> requestOtp({
    required String phoneNumber,
    required String idempotencyKey,
  }) async {
    requests.add((phone: phoneNumber, key: idempotencyKey));
    await requestGate?.future;
    final Object? failure = requestFailure;
    if (failure != null) throw failure;
    return OtpRequestCreated(
      otpRequestId: '11111111-1111-4111-8111-111111111111',
      expiresAt: DateTime.utc(2026, 11, 22, 10, 5),
      resendAvailableAt: resendAt,
    );
  }

  @override
  Future<SessionGrant> verifyOtp({
    required String otpRequestId,
    required String phoneNumber,
    required String code,
  }) async {
    verifications.add((id: otpRequestId, phone: phoneNumber, code: code));
    await verifyGate?.future;
    final Object? failure = verifyFailure;
    if (failure != null) throw failure;
    return SessionGrant(
      accessToken: opaqueToken ? 'opaque' : fakeJwt(testUserId),
      refreshToken: 'renouvellement',
      expiresIn: 300,
      refreshExpiresIn: 1800,
    );
  }
}

ApiProblem problem(int status, String code, {Duration? retryAfter}) =>
    ApiProblem(status: status, code: code, retryAfter: retryAfter);

class AuthHarness {
  AuthHarness({DateTime? start})
    : now = start ?? DateTime.utc(2026, 11, 22, 10) {
    container = ProviderContainer(
      overrides: [
        passengerAuthApiProvider.overrideWithValue(api),
        tokenStoreProvider.overrideWithValue(store),
        sessionClockProvider.overrideWithValue(() => now),
        privacyLinkOpenerProvider.overrideWithValue((Uri uri) async {
          openedLinks.add(uri);
          return true;
        }),
      ],
    );
  }

  DateTime now;
  final FakeAuthApi api = FakeAuthApi();
  final MemoryTokenStore store = MemoryTokenStore();

  /// Adresses ouvertes dans le navigateur du système.
  final List<Uri> openedLinks = <Uri>[];
  late final ProviderContainer container;

  LoginController get controller => container.read(loginControllerProvider.notifier);
  LoginState get state => container.read(loginControllerProvider);
  Future<SessionState> session() => container.read(sessionControllerProvider.future);
  void dispose() => container.dispose();
}
