import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/foundation.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:passager/features/auth/login_controller.dart';

import '../support/auth_fakes.dart';

void main() {
  late AuthHarness h;

  setUp(() {
    h = AuthHarness();
    // Garde l'état en vie (fournisseur détruit sans écouteur).
    h.container.listen(loginControllerProvider, (LoginState? a, LoginState b) {});
  });
  tearDown(() => h.dispose());

  group('demande du code', () {
    test('un numéro valide : la demande part, l’écran du code a le délai de renvoi', () async {
      await h.controller.submitPhone('77 123 45 67');

      expect(h.api.requests.single.phone, '+221771234567');
      expect(h.state.step, LoginStep.code);
      expect(h.state.resendAvailableAt, DateTime.utc(2026, 11, 22, 10, 1));
      expect(h.state.error, isNull);
      expect(h.state.busy, isFalse);
    });

    test('un numéro invalide est refusé localement, sans appel', () async {
      await h.controller.submitPhone('77 123');

      expect(h.api.requests, isEmpty);
      expect(h.state.error, LoginError.invalidPhone);
      expect(h.state.step, LoginStep.phone);
    });

    test('422 : numéro invalide', () async {
      h.api.requestFailure = problem(422, 'INVALID_PHONE_NUMBER');
      await h.controller.submitPhone('771234567');
      expect(h.state.error, LoginError.invalidPhone);
    });

    test('la même clé est renvoyée après une erreur, une nouvelle après un succès', () async {
      h.api.requestFailure = problem(503, 'SERVICE_UNAVAILABLE');
      await h.controller.submitPhone('771234567');
      await h.controller.submitPhone('771234567');
      h.api.requestFailure = null;
      await h.controller.submitPhone('771234567');
      final List<String> keys = h.api.requests.map((r) => r.key).toList();
      expect(keys, hasLength(3));
      expect(keys.toSet(), hasLength(1), reason: 'même tentative : même clé');
      expect(IdempotencyKey.isValid(keys.first), isTrue);

      h.now = DateTime.utc(2026, 11, 22, 10, 2);
      await h.controller.resend();
      expect(h.api.requests.last.key, isNot(keys.first), reason: 'nouveau code : nouvelle clé');
    });

    test('un autre numéro prend une autre clé', () async {
      h.api.requestFailure = problem(503, 'X');
      await h.controller.submitPhone('771234567');
      await h.controller.submitPhone('781234567');
      expect(h.api.requests[0].key, isNot(h.api.requests[1].key));
    });

    test('fournisseur ou serveur en erreur : message neutre, la demande peut être refaite', () async {
      for (final int status in <int>[500, 502, 503]) {
        h.api.requestFailure = problem(status, 'PROVIDER_ERROR');
        await h.controller.submitPhone('771234567');
        expect(h.state.error, LoginError.serviceUnavailable, reason: '$status');
        expect(h.state.step, LoginStep.phone);
        expect(h.state.busy, isFalse);
      }
      h.api.requestFailure = null;
      await h.controller.submitPhone('771234567');
      expect(h.state.step, LoginStep.code, reason: 'la demande n’est jamais perdue en silence');
    });

    test('sans réseau : erreur « réseau », rien n’est gardé', () async {
      h.api.requestFailure = const NetworkUnavailable(NetworkFailure.unreachable);
      await h.controller.submitPhone('771234567');
      expect(h.state.error, LoginError.offline);
      expect(h.state.step, LoginStep.phone);
    });

    test('OTP_RESEND_TOO_SOON : temps restant lu dans Retry-After', () async {
      await h.controller.submitPhone('771234567');
      h.api.requestFailure = problem(429, 'OTP_RESEND_TOO_SOON', retryAfter: const Duration(seconds: 30));
      await h.controller.resend();
      expect(h.state.error, LoginError.resendTooSoon);
      expect(h.state.retryAfter, const Duration(seconds: 30));
      expect(h.state.resendAvailableAt, h.now.add(const Duration(seconds: 30)));
    });

    test('RATE_LIMITED : saisie bloquée le temps de Retry-After', () async {
      h.api.requestFailure = problem(429, 'RATE_LIMITED', retryAfter: const Duration(seconds: 90));
      await h.controller.submitPhone('771234567');
      expect(h.state.error, LoginError.rateLimited);
      expect(h.state.blockedUntil, h.now.add(const Duration(seconds: 90)));
      final int calls = h.api.requests.length;
      await h.controller.submitPhone('771234567');
      expect(h.api.requests, hasLength(calls), reason: 'aucune demande pendant le blocage');
      h.now = h.now.add(const Duration(seconds: 91));
      await h.controller.submitPhone('771234567');
      expect(h.api.requests, hasLength(calls + 1));
    });

    test('OTP_LOCKED à la demande : bloqué', () async {
      h.api.requestFailure = problem(429, 'OTP_LOCKED', retryAfter: const Duration(minutes: 15));
      await h.controller.submitPhone('771234567');
      expect(h.state.error, LoginError.otpLocked);
      expect(h.state.blockedUntil, isNotNull);
    });

    test('changer de numéro revient à la saisie et oublie la demande', () async {
      await h.controller.submitPhone('771234567');
      h.controller.changeNumber();
      expect(h.state.step, LoginStep.phone);
      expect(h.state.phoneNumber, isNull);
      expect(h.state.otpRequestId, isNull);
    });

    test('la réponse d’une demande abandonnée est écartée', () async {
      await h.controller.submitPhone('771234567');
      h.api.requestGate = Completer<void>();
      final Future<void> slow = h.controller.resend();
      h.controller.changeNumber();
      h.api.requestGate!.complete();
      await slow;
      expect(h.state.step, LoginStep.phone);
      expect(h.state.otpRequestId, isNull);
      expect(h.state.busy, isFalse);
    });

    test('l’erreur d’une demande abandonnée ne touche pas la nouvelle tentative', () async {
      await h.controller.submitPhone('771234567');
      h.api.requestGate = Completer<void>();
      h.api.requestFailure = problem(429, 'RATE_LIMITED', retryAfter: const Duration(minutes: 5));
      final Future<void> slow = h.controller.resend();
      h.controller.changeNumber();
      h.api.requestGate!.complete();
      await slow;
      expect(h.state.error, isNull);
      expect(h.state.blockedUntil, isNull);
    });
  });

  group('vérification du code', () {
    setUp(() async => h.controller.submitPhone('771234567'));

    test('le succès d’une vérification remplacée n’ouvre pas la session', () async {
      h.api.verifyGate = Completer<void>();
      final Future<void> slow = h.controller.verify('123456');
      h.controller.changeNumber();
      h.api.verifyGate!.complete();
      await slow;
      expect(await h.session(), isA<SessionSignedOut>());
      expect(h.state.signedIn, isFalse);
      expect(h.state.step, LoginStep.phone);
    });

    test('code correct : session ouverte avec les jetons, route d’accueil demandée', () async {
      await h.controller.verify('123456');

      expect(h.api.verifications.single.code, '123456');
      expect(h.api.verifications.single.id, '11111111-1111-4111-8111-111111111111');
      expect(h.api.verifications.single.phone, '+221771234567');
      expect(h.state.signedIn, isTrue);
      expect(h.state.phoneNumber, isNull, reason: 'le numéro ne reste pas en mémoire');
      expect(await h.session(), isA<SessionSignedIn>());
      expect(((await h.session()) as SessionSignedIn).userId, testUserId);
      expect(h.store.tokens?.refreshToken, 'renouvellement');
    });

    test('le code est tolérant aux espaces et ne fixe pas sa longueur (4 à 8 chiffres)', () async {
      await h.controller.verify('1234');
      expect(h.api.verifications.last.code, '1234');
    });

    test('code mal formé : refusé sans appel, champ effacé', () async {
      final int resets = h.state.codeResets;
      for (final String raw in <String>['', '123', '123456789', '12a456']) {
        await h.controller.verify(raw);
        expect(h.state.error, LoginError.otpInvalid, reason: raw);
      }
      expect(h.api.verifications, isEmpty);
      expect(h.state.codeResets, greaterThan(resets));
    });

    test('OTP_INVALID : champ effacé, saisie de nouveau possible', () async {
      h.api.verifyFailure = problem(422, 'OTP_INVALID');
      final int resets = h.state.codeResets;
      await h.controller.verify('111111');
      expect(h.state.error, LoginError.otpInvalid);
      expect(h.state.codeResets, resets + 1);
      expect(h.state.busy, isFalse);
      expect(h.state.step, LoginStep.code);
      h.api.verifyFailure = null;
      await h.controller.verify('222222');
      expect(h.state.signedIn, isTrue);
    });

    test('OTP_EXPIRED : on propose de redemander un code', () async {
      h.api.verifyFailure = problem(422, 'OTP_EXPIRED');
      await h.controller.verify('111111');
      expect(h.state.error, LoginError.otpExpired);
      h.api.verifyFailure = null;
      h.now = h.now.add(const Duration(minutes: 10));
      await h.controller.resend();
      expect(h.state.error, isNull);
      expect(h.api.requests, hasLength(2));
    });

    test('OTP_LOCKED : saisie bloquée, temps restant tiré de Retry-After', () async {
      h.api.verifyFailure = problem(429, 'OTP_LOCKED', retryAfter: const Duration(minutes: 15));
      final int resets = h.state.codeResets;
      await h.controller.verify('111111');
      expect(h.state.error, LoginError.otpLocked);
      expect(h.state.codeResets, resets + 1, reason: 'le code saisi est effacé au blocage');
      expect(h.state.blockedUntil, h.now.add(const Duration(minutes: 15)));

      h.api.verifyFailure = null;
      await h.controller.verify('222222');
      expect(h.api.verifications, hasLength(1), reason: 'aucune vérification pendant le blocage, même avec un code correct');
      expect(h.state.signedIn, isFalse);

      h.now = h.now.add(const Duration(minutes: 16));
      await h.controller.verify('222222');
      expect(h.state.signedIn, isTrue);
    });

    test('RATE_LIMITED à la vérification', () async {
      h.api.verifyFailure = problem(429, 'RATE_LIMITED', retryAfter: const Duration(seconds: 20));
      await h.controller.verify('111111');
      expect(h.state.error, LoginError.rateLimited);
      expect(h.state.retryAfter, const Duration(seconds: 20));
    });

    test('ACCOUNT_DISABLED', () async {
      h.api.verifyFailure = problem(403, 'ACCOUNT_DISABLED');
      await h.controller.verify('111111');
      expect(h.state.error, LoginError.accountDisabled);
      expect(await h.session(), isA<SessionSignedOut>());
    });

    test('5xx : message neutre ; sans réseau : erreur « réseau », le code reste à saisir', () async {
      h.api.verifyFailure = problem(502, 'PAYMENT_PROVIDER_ERROR');
      await h.controller.verify('111111');
      expect(h.state.error, LoginError.serviceUnavailable);
      h.api.verifyFailure = const NetworkUnavailable(NetworkFailure.timeout);
      await h.controller.verify('111111');
      expect(h.state.error, LoginError.offline);
      expect(h.state.step, LoginStep.code);
      expect(h.state.busy, isFalse);
    });

    test('jetons inutilisables pour la session : erreur dédiée, pas de session ouverte', () async {
      h.api.opaqueToken = true;
      await h.controller.verify('123456');

      expect(h.state.error, LoginError.sessionFailed);
      expect(h.state.signedIn, isFalse);
      expect(h.state.busy, isFalse);
      expect(await h.session(), isA<SessionSignedOut>());
    });
  });

  group('rien de sensible dans les journaux', () {
    test('ni numéro, ni code, ni jeton dans debugPrint, print ou toString', () async {
      final List<String> output = <String>[];
      final DebugPrintCallback previous = debugPrint;
      debugPrint = (String? message, {int? wrapWidth}) => output.add(message ?? '');
      addTearDown(() => debugPrint = previous);

      await runZoned(
        () async {
          await h.controller.submitPhone('77 123 45 67');
          h.api.verifyFailure = problem(422, 'OTP_INVALID');
          await h.controller.verify('987654');
          h.api.verifyFailure = null;
          await h.controller.verify('987654');
          output.add(h.state.toString());
          output.add(problem(422, 'OTP_INVALID').toString());
        },
        zoneSpecification: ZoneSpecification(
          print: (Zone self, ZoneDelegate parent, Zone zone, String line) => output.add(line),
        ),
      );

      final String all = output.join('\n');
      for (final String secret in <String>['771234567', '987654', fakeJwt(testUserId), 'renouvellement']) {
        expect(all, isNot(contains(secret)));
      }
    });
  });
}
