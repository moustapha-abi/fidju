import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/foundation.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:passager/features/auth/login_controller.dart';
import 'package:passager/features/auth/passenger_auth_api.dart';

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

    test('403 à la demande : erreur générale, quel que soit le code (rien n’est révélé)', () async {
      for (final ApiProblem refusal in <ApiProblem>[
        problem(403, 'FORBIDDEN'),
        const ApiProblem(status: 403),
        problem(403, 'ACCOUNT_DISABLED'),
      ]) {
        h.api.requestFailure = refusal;
        await h.controller.submitPhone('771234567');
        expect(h.state.error, LoginError.generic, reason: '$refusal');
        expect(h.state.step, LoginStep.phone);
        expect(h.state.codeStatus, CodeStatus.usable, reason: 'aucun code n’a été consommé');
      }
    });

    test('502 IDENTITY_PROVIDER_ERROR à la demande : panne du serveur, pas un code consommé', () async {
      h.api.requestFailure = problem(502, 'IDENTITY_PROVIDER_ERROR');
      await h.controller.submitPhone('771234567');
      expect(h.state.error, LoginError.serviceUnavailable);
      expect(h.state.codeStatus, CodeStatus.usable);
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

    test('OTP_EXPIRED : code mort, jamais renvoyé, nouveau code après l’heure de renvoi', () async {
      h.api.verifyFailure = problem(422, 'OTP_EXPIRED');
      final int resets = h.state.codeResets;
      await h.controller.verify('111111');
      expect(h.state.error, LoginError.otpExpired);
      expect(h.state.codeStatus, CodeStatus.spentRetryable);
      expect(h.state.codeResets, resets + 1);

      h.api.verifyFailure = null;
      await h.controller.verify('222222');
      expect(h.api.verifications, hasLength(1), reason: 'pas de nouvelle vérification avec le code mort');
      await h.controller.resend();
      expect(h.api.requests, hasLength(1), reason: 'heure de renvoi (10 h 01) pas atteinte');

      h.now = h.now.add(const Duration(minutes: 10));
      h.api.requestFailure = const NetworkUnavailable(NetworkFailure.unreachable);
      await h.controller.resend();
      expect(h.api.requests, hasLength(2));
      expect(h.state.codeStatus, CodeStatus.spentRetryable, reason: 'le nouveau code a échoué');
      await h.controller.verify('222222');
      expect(h.api.verifications, hasLength(1));

      h.api.requestFailure = null;
      await h.controller.resend();
      expect(h.state.error, isNull);
      expect(h.state.codeStatus, CodeStatus.usable);
      expect(h.api.requests, hasLength(3));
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

    test('ACCOUNT_DISABLED : code consommé, champ vidé, ni nouvelle vérification ni nouveau code', () async {
      h.api.verifyFailure = problem(403, 'ACCOUNT_DISABLED');
      final int resets = h.state.codeResets;
      await h.controller.verify('111111');
      expect(h.state.error, LoginError.accountDisabled);
      expect(h.state.codeStatus, CodeStatus.spentRefused);
      expect(h.state.codeResets, resets + 1);
      expect(await h.session(), isA<SessionSignedOut>());

      h.api.verifyFailure = null;
      await h.controller.verify('222222');
      await h.controller.resend();
      h.now = h.now.add(const Duration(minutes: 10));
      await h.controller.resend();
      expect(h.api.verifications, hasLength(1), reason: 'le code consommé n’est jamais renvoyé');
      expect(h.api.requests, hasLength(1), reason: 'un nouveau code donnerait le même refus');
      expect(h.state.signedIn, isFalse);

      h.controller.changeNumber();
      expect(h.state.codeStatus, CodeStatus.usable);
      expect(h.state.step, LoginStep.phone);
    });

    test('tout autre 403 : refus sans en supposer la cause, même garde-fou', () async {
      for (final ApiProblem refusal in <ApiProblem>[
        problem(403, 'FORBIDDEN'),
        const ApiProblem(status: 403),
        problem(403, 'CODE_INCONNU'),
      ]) {
        h.controller.changeNumber();
        await h.controller.submitPhone('771234567');
        final int requests = h.api.requests.length;
        final int verifications = h.api.verifications.length;
        h.api.verifyFailure = refusal;
        final int resets = h.state.codeResets;
        await h.controller.verify('111111');
        expect(h.state.error, LoginError.accountRefused, reason: '$refusal');
        expect(h.state.error, isNot(LoginError.accountDisabled));
        expect(h.state.codeStatus, CodeStatus.spentRefused);
        expect(h.state.codeResets, resets + 1);

        h.api.verifyFailure = null;
        await h.controller.verify('222222');
        await h.controller.resend();
        expect(h.api.verifications, hasLength(verifications + 1));
        expect(h.api.requests, hasLength(requests));
        expect(h.state.signedIn, isFalse);
      }
    });

    test('502 IDENTITY_PROVIDER_ERROR : code consommé, jamais renvoyé, nouveau code après l’heure de renvoi', () async {
      h.api.verifyFailure = problem(502, 'IDENTITY_PROVIDER_ERROR');
      final int resets = h.state.codeResets;
      await h.controller.verify('111111');
      expect(h.state.error, LoginError.verifyServiceDown);
      expect(h.state.codeStatus, CodeStatus.spentRetryable);
      expect(h.state.codeResets, resets + 1);
      expect(h.state.busy, isFalse);
      expect(h.state.step, LoginStep.code);

      h.api.verifyFailure = null;
      await h.controller.verify('111111');
      expect(h.api.verifications, hasLength(1), reason: 'pas de nouvelle vérification avec l’ancien code');

      // Avant l'heure de renvoi (10 h 01) : aucun appel.
      await h.controller.resend();
      expect(h.api.requests, hasLength(1));

      h.now = DateTime.utc(2026, 11, 22, 10, 1, 1);
      await h.controller.resend();
      expect(h.api.requests, hasLength(2));
      expect(h.api.requests.last.key, isNot(h.api.requests.first.key), reason: 'nouveau code : nouvelle clé');
      expect(h.state.codeStatus, CodeStatus.usable);
      expect(h.state.error, isNull);
      await h.controller.verify('222222');
      expect(h.state.signedIn, isTrue);
    });

    test('succès illisible de verifyOtp : même traitement que le 502 du fournisseur d’identité', () async {
      h.api.verifyFailure = const OtpVerificationUnreadable();
      await h.controller.verify('111111');
      expect(h.state.error, LoginError.verifyServiceDown);
      expect(h.state.codeStatus, CodeStatus.spentRetryable);
      h.api.verifyFailure = null;
      await h.controller.verify('111111');
      expect(h.api.verifications, hasLength(1));
    });

    test('nouveau code refusé après une panne d’identité : le code consommé n’est jamais renvoyé', () async {
      h.api.verifyFailure = problem(502, 'IDENTITY_PROVIDER_ERROR');
      await h.controller.verify('111111');
      h.api.verifyFailure = null;
      h.now = DateTime.utc(2026, 11, 22, 10, 2);

      h.api.requestFailure = const NetworkUnavailable(NetworkFailure.unreachable);
      await h.controller.resend();
      expect(h.state.error, LoginError.offline);
      expect(h.state.codeStatus, CodeStatus.spentRetryable);
      await h.controller.verify('111111');

      h.api.requestFailure = problem(429, 'RATE_LIMITED', retryAfter: const Duration(seconds: 90));
      await h.controller.resend();
      expect(h.state.error, LoginError.rateLimited);
      expect(h.state.codeStatus, CodeStatus.spentRetryable);
      await h.controller.verify('111111');
      expect(h.api.verifications, hasLength(1));
      final int requests = h.api.requests.length;
      await h.controller.resend();
      expect(h.api.requests, hasLength(requests), reason: 'bloqué le temps de Retry-After');

      h.now = h.now.add(const Duration(seconds: 91));
      h.api.requestFailure = problem(429, 'OTP_RESEND_TOO_SOON', retryAfter: const Duration(seconds: 30));
      await h.controller.resend();
      expect(h.state.codeStatus, CodeStatus.spentRetryable);
      expect(h.state.resendAvailableAt, h.now.add(const Duration(seconds: 30)));
      await h.controller.resend();
      expect(h.api.requests, hasLength(requests + 1), reason: 'pas de nouvel appel avant l’heure de renvoi');

      h.api.requestFailure = null;
      h.now = h.now.add(const Duration(seconds: 31));
      await h.controller.resend();
      expect(h.state.codeStatus, CodeStatus.usable);
      expect(h.api.verifications, hasLength(1));
    });

    test('la clé de la demande est gardée aux renvois après une panne, renouvelée après un succès', () async {
      h.api.verifyFailure = problem(502, 'IDENTITY_PROVIDER_ERROR');
      await h.controller.verify('111111');
      h.now = DateTime.utc(2026, 11, 22, 10, 2);
      h.api.requestFailure = problem(503, 'X');
      await h.controller.resend();
      await h.controller.resend();
      h.api.requestFailure = null;
      await h.controller.resend();
      final List<String> keys = h.api.requests.map((r) => r.key).toList();
      expect(keys, hasLength(4));
      expect(keys[1], keys[2], reason: 'même demande de nouveau code : même clé');
      expect(keys[2], keys[3]);
      expect(keys[1], isNot(keys[0]), reason: 'la clé de la première demande est consommée');
    });

    test('autres pannes (500, 503, 504, 502 sans code, 401) : comportement inchangé, le code reste utilisable', () async {
      final List<ApiProblem> failures = <ApiProblem>[
        problem(500, 'INTERNAL_ERROR'),
        problem(503, 'SERVICE_UNAVAILABLE'),
        problem(504, 'GATEWAY_TIMEOUT'),
        const ApiProblem(status: 502),
        problem(502, 'AUTRE_CODE'),
      ];
      for (final ApiProblem failure in failures) {
        h.api.verifyFailure = failure;
        await h.controller.verify('111111');
        expect(h.state.error, LoginError.serviceUnavailable, reason: '$failure');
        expect(h.state.codeStatus, CodeStatus.usable, reason: '$failure');
      }
      expect(h.api.verifications, hasLength(failures.length), reason: 'chaque essai repart');

      h.api.verifyFailure = const NetworkUnavailable(NetworkFailure.timeout);
      await h.controller.verify('111111');
      expect(h.state.codeStatus, CodeStatus.usable);
      expect(h.api.verifications, hasLength(failures.length + 1));
    });

    test('401 (route fermée) : erreur générale, code utilisable, aucune session touchée', () async {
      h.api.verifyFailure = problem(401, 'UNAUTHENTICATED');
      await h.controller.verify('111111');
      expect(h.state.error, LoginError.generic);
      expect(h.state.codeStatus, CodeStatus.usable);
      expect(h.state.step, LoginStep.code);
      expect(h.state.signedIn, isFalse);
      expect(await h.session(), isA<SessionSignedOut>());
      expect(h.store.tokens, isNull);
    });

    test('jetons inutilisables pour la session : code consommé, nouveau code à demander, rien gardé', () async {
      h.api.opaqueToken = true;
      final int resets = h.state.codeResets;
      await h.controller.verify('123456');

      expect(h.state.error, LoginError.sessionFailed);
      expect(h.state.codeStatus, CodeStatus.spentRetryable);
      expect(h.state.codeResets, resets + 1);
      expect(h.state.signedIn, isFalse);
      expect(h.state.busy, isFalse);
      expect(await h.session(), isA<SessionSignedOut>());
      expect(h.state.toString(), isNot(contains('opaque')));

      await h.controller.verify('123456');
      expect(h.api.verifications, hasLength(1), reason: 'le code accepté n’est jamais renvoyé');
      await h.controller.resend();
      expect(h.api.requests, hasLength(1), reason: 'avant l’heure de renvoi');
      h.now = DateTime.utc(2026, 11, 22, 10, 1, 1);
      h.api.opaqueToken = false;
      await h.controller.resend();
      expect(h.api.requests, hasLength(2));
      await h.controller.verify('654321');
      expect(h.state.signedIn, isTrue);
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
