import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';

import '../session/support.dart';

const String _userA = 'aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa';
const String _userB = 'bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb';

void main() {
  final DateTime start = DateTime.utc(2026, 11, 22, 10);
  late SessionHarness h;
  late List<http.Request> seen;
  late ApiClient client;
  late CurrentUserSource users;

  setUp(() async {
    h = SessionHarness(store: storeWithSession(_userA, start: start), start: start);
    await h.loaded();
    seen = <http.Request>[];
    client = ApiClient(
      config: ApiConfig(baseUrl: Uri.parse('https://api.exemple.test')),
      httpClient: MockClient((http.Request request) async {
        seen.add(request);
        return http.Response('{}', 200);
      }),
      tokens: SessionAccessTokenSource(h.controller),
    );
    users = h.container.read(sessionCurrentUserSourceProvider);
  });

  tearDown(() => h.dispose());

  test('currentUserId rend le compte de la session', () async {
    expect(await users.currentUserId(), _userA);
  });

  test('runAs envoie sous le jeton de l’auteur', () async {
    await users.runAs(_userA, () => client.post('/api/v1/x', body: <String, Object?>{}));
    expect(seen.single.headers['Authorization'], 'Bearer ${grantFor(_userA).accessToken}');
  });

  test('runAs refuse si le compte courant n’est pas l’auteur : rien ne part', () async {
    await expectLater(
      users.runAs(_userB, () => client.post('/api/v1/x', body: <String, Object?>{})),
      throwsA(isA<OutboxUserChanged>()),
    );
    expect(seen, isEmpty);
  });

  test('le compte change avant la prise du jeton : OutboxUserChanged, aucune requête', () async {
    final Completer<void> release = Completer<void>();
    final Future<ApiResponse> pending = users.runAs(_userA, () async {
      await release.future;
      return client.post('/api/v1/x', body: <String, Object?>{});
    });
    await h.controller.signOut();
    await h.controller.signIn(grantFor(_userB, marker: 'c'));
    release.complete();

    await expectLater(pending, throwsA(isA<OutboxUserChanged>()));
    expect(seen, isEmpty, reason: 'le jeton de B n’est jamais joint à l’action de A');
  });

  group('refusalStillApplies (refus d\'accès reçu en retard)', () {
    test('même session : le refus s\'applique', () {
      final Object? mark = users.currentSessionMark();
      expect(users.refusalStillApplies(_userA, mark), isTrue);
    });

    test('session terminée par le refus, sans reconnexion : le refus s\'applique', () async {
      final Object? mark = users.currentSessionMark();
      await h.controller.endBecause(SessionEndReason.accountDisabled);
      expect(users.refusalStillApplies(_userA, mark), isTrue);
    });

    test('déconnexion volontaire sans reconnexion : le refus s\'applique', () async {
      final Object? mark = users.currentSessionMark();
      await h.controller.signOut();
      expect(users.refusalStillApplies(_userA, mark), isTrue);
    });

    test('nouvelle session du même compte : le refus ne s\'applique plus', () async {
      final Object? mark = users.currentSessionMark();
      await h.controller.endBecause(SessionEndReason.refreshRejected);
      await h.controller.signIn(grantFor(_userA, marker: 'c'));
      expect(users.refusalStillApplies(_userA, mark), isFalse);
    });

    test('reconnexion après une déconnexion volontaire du même compte : ne s\'applique plus', () async {
      final Object? mark = users.currentSessionMark();
      await h.controller.signOut();
      await h.controller.signIn(grantFor(_userA, marker: 'c'));
      expect(users.refusalStillApplies(_userA, mark), isFalse);
    });

    test('un autre compte est connecté : le refus de A s\'applique à ses actions', () async {
      final Object? mark = users.currentSessionMark();
      await h.controller.endBecause(SessionEndReason.refreshRejected);
      await h.controller.signIn(grantFor(_userB, marker: 'c'));
      expect(users.refusalStillApplies(_userA, mark), isTrue);
    });
  });
}
