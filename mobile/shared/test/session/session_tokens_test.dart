import 'dart:convert';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support.dart';

void main() {
  group('jwtSubject', () {
    test('lit la revendication sub sans vérifier la signature', () {
      expect(jwtSubject(fakeJwt('11111111-1111-4111-8111-111111111111')),
          '11111111-1111-4111-8111-111111111111');
    });

    test('refuse un jeton mal formé ou sans sub', () {
      expect(jwtSubject('pas-un-jwt'), isNull);
      expect(jwtSubject('a.b.c'), isNull);
      final String noSub = base64Url.encode(utf8.encode('{"a":1}')).replaceAll('=', '');
      expect(jwtSubject('x.$noSub.y'), isNull);
      final String nonObject = base64Url.encode(utf8.encode('[1]')).replaceAll('=', '');
      expect(jwtSubject('x.$nonObject.y'), isNull);
    });
  });

  group('SessionTokens', () {
    final DateTime now = DateTime.utc(2026, 11, 22, 10);

    test('calcule les expirations depuis les durées reçues', () {
      final SessionTokens tokens = SessionTokens.fromGrant(grantFor('u1'), now: now);
      expect(tokens.userId, 'u1');
      expect(tokens.accessTokenExpiresAt, now.add(const Duration(seconds: 300)));
      expect(tokens.refreshTokenExpiresAt, now.add(const Duration(seconds: 1800)));
      expect(tokens.accessExpiresWithin(const Duration(seconds: 60), now), isFalse);
      expect(
        tokens.accessExpiresWithin(
          const Duration(seconds: 60),
          now.add(const Duration(seconds: 241)),
        ),
        isTrue,
      );
      expect(tokens.isAccessExpired(now.add(const Duration(seconds: 300))), isTrue);
      expect(tokens.isRefreshExpired(now.add(const Duration(seconds: 1799))), isFalse);
    });

    test('refuse des jetons sans identifiant d’utilisateur', () {
      expect(
        () => SessionTokens.fromGrant(
          const SessionGrant(
            accessToken: 'opaque',
            refreshToken: 'r',
            expiresIn: 1,
            refreshExpiresIn: 1,
          ),
          now: now,
        ),
        throwsA(isA<SessionException>()),
      );
    });

    test('se relit depuis JSON, et refuse un contenu incomplet', () {
      final SessionTokens tokens = SessionTokens.fromGrant(grantFor('u1'), now: now);
      final SessionTokens? back = SessionTokens.tryFromJson(
        jsonDecode(jsonEncode(tokens.toJson())),
      );
      expect(back?.userId, 'u1');
      expect(back?.accessToken, tokens.accessToken);
      expect(back?.refreshTokenExpiresAt, tokens.refreshTokenExpiresAt);
      expect(SessionTokens.tryFromJson(<String, Object?>{'accessToken': 'x'}), isNull);
      expect(SessionTokens.tryFromJson('texte'), isNull);
      final Map<String, Object?> badDate = tokens.toJson()..['accessTokenExpiresAt'] = 'demain';
      expect(SessionTokens.tryFromJson(badDate), isNull);
    });

    test('toString ne reprend aucun jeton', () {
      final SessionGrant grant = grantFor('u1', marker: 'secret');
      final SessionTokens tokens = SessionTokens.fromGrant(grant, now: now);
      for (final String text in <String>[tokens.toString(), grant.toString()]) {
        expect(text, isNot(contains(grant.accessToken)));
        expect(text, isNot(contains(grant.refreshToken)));
      }
    });
  });
}
