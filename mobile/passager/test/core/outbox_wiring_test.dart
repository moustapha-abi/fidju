import 'dart:async';
import 'dart:convert';
import 'dart:io';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/widgets.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';
import 'package:passager/core/api_providers.dart';
import 'package:passager/core/outbox_config.dart';
import 'package:passager/core/outbox_wiring.dart';
import 'package:passager/data/local/local_databases.dart';
import 'package:passager/features/account/account_local_wipe.dart';
import 'package:passager/features/alert/alert_controller.dart';
import 'package:passager/features/alert/alert_gateway.dart';
import 'package:passager/features/alert/alert_models.dart';
import 'package:passager/features/alert/alert_queue.dart';
import 'package:passager/features/alert/alert_state.dart';
import 'package:path/path.dart' as p;

import '../support/auth_fakes.dart' show MemoryTokenStore;
import '../support/session_rig.dart' show FakeNetwork, ScriptedRefresher;

const String _alertsPath = '/api/v1/safety/alerts';
const String _rideId = 'c0ffee00-1111-4222-8333-444455556666';
const String _userA = 'aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa';
const String _userB = 'bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb';

/// JWT non signé portant `sub` et un repère, pour distinguer deux connexions du même compte.
String _jwt(String sub, String marker) {
  String part(Map<String, Object?> json) => base64Url.encode(utf8.encode(jsonEncode(json))).replaceAll('=', '');
  return '${part(<String, Object?>{'alg': 'none'})}.${part(<String, Object?>{'sub': sub, 'jti': marker})}.sig';
}

/// Un « téléphone » : dossier de la base, jetons et faux cœur qui survivent à un redémarrage
/// de l'app (`stop` puis `start`). La base est un vrai fichier SQLite.
class _Phone {
  _Phone(this.dir);

  final Directory dir;
  final MemoryTokenStore tokens = MemoryTokenStore();
  final FakeNetwork network = FakeNetwork();
  final List<http.Request> core = <http.Request>[];
  final ScriptedRefresher refresher = ScriptedRefresher();

  /// Cœur injoignable : l'appel échoue comme une coupure de réseau.
  bool offline = false;

  /// Le cœur refuse les alertes : `409 RIDE_NOT_ACTIVE` (la course est terminée).
  bool refuseAlerts = false;

  /// Réponse imposée aux alertes (statut, code, en-têtes).
  (int, String, Map<String, String>)? alertProblem;

  DateTime now = DateTime.utc(2026, 12, 18, 8);
  LocalDatabases? databases;
  ProviderContainer? container;

  List<http.Request> get alertCalls =>
      core.where((http.Request r) => r.method == 'POST' && r.url.path == _alertsPath).toList();

  Future<http.Response> _answer(http.Request request) async {
    core.add(request);
    if (offline) throw http.ClientException('coupé');
    final (int, String, Map<String, String>)? imposed = alertProblem;
    if (imposed != null && request.url.path == _alertsPath) {
      return http.Response.bytes(
        utf8.encode(jsonEncode(<String, Object?>{'status': imposed.$1, 'code': imposed.$2, 'title': 'x'})),
        imposed.$1,
        headers: <String, String>{'content-type': 'application/problem+json', ...imposed.$3},
      );
    }
    if (refuseAlerts && request.url.path == _alertsPath) {
      return http.Response.bytes(
        utf8.encode(jsonEncode(<String, Object?>{'status': 409, 'code': 'RIDE_NOT_ACTIVE', 'title': 'x'})),
        409,
        headers: <String, String>{'content-type': 'application/problem+json'},
      );
    }
    return http.Response(
      jsonEncode(<String, Object?>{'ok': true}),
      201,
      headers: <String, String>{'content-type': 'application/json'},
    );
  }

  /// [awaitSession] faux : rend la main avant la lecture de la session, comme `main()`.
  Future<ProviderContainer> start({bool awaitSession = true}) async {
    final LocalDatabases opened = await LocalDatabases.open(directory: dir);
    databases = opened;
    final ApiConfig config = ApiConfig(baseUrl: Uri.parse('https://core.exemple.test'), debug: false);
    final ProviderContainer c = ProviderContainer(
      overrides: [
        apiConfigProvider.overrideWithValue(config),
        apiClientProvider.overrideWith(
          (Ref ref) => ApiClient(
            config: config,
            httpClient: MockClient(_answer),
            tokens: ref.watch(sessionAccessTokenSourceProvider),
          ),
        ),
        tokenStoreProvider.overrideWithValue(tokens),
        tokenRefresherProvider.overrideWithValue(refresher),
        sessionClockProvider.overrideWithValue(() => now),
        outboxClockProvider.overrideWithValue(() => now),
        networkStatusProvider.overrideWithValue(network),
        ...passengerOutboxOverrides(opened),
      ],
    );
    container = c;
    if (awaitSession) await c.read(sessionControllerProvider.future);
    return c;
  }

  /// Arrêt de l'app : le conteneur est libéré et la base fermée.
  Future<void> stop() async {
    container?.dispose();
    container = null;
    await databases?.close();
    databases = null;
  }

  SessionController get session => container!.read(sessionControllerProvider.notifier);
  OutboxStore get store => container!.read(outboxStoreProvider);
  AlertQueue get queue => container!.read(alertQueueProvider)!;

  /// Connexion de [user] ; rend le jeton d'accès de cette connexion.
  Future<String> signIn(String user, {String marker = 'a', int refreshExpiresIn = 1800}) async {
    final String token = _jwt(user, marker);
    await session.signIn(
      SessionGrant(
        accessToken: token,
        refreshToken: 'renouvellement-$user',
        expiresIn: 300,
        refreshExpiresIn: refreshExpiresIn,
      ),
    );
    return token;
  }

  /// Retour du réseau : le cœur répond, la file est relancée.
  Future<void> networkBack() async {
    offline = false;
    network.changes.add(true);
    await settle();
  }
}

/// Session dont la lecture au démarrage se termine quand le test le décide.
class _SlowSession extends SessionController {
  _SlowSession(this.read);

  final Future<SessionState> read;

  @override
  Future<SessionState> build() => read;
}

/// Laisse les envois et nettoyages lancés en arrière-plan se terminer (entrées-sorties réelles).
Future<void> settle() async {
  for (int i = 0; i < 40; i++) {
    await Future<void>.delayed(const Duration(milliseconds: 5));
  }
}

String? _key(http.Request request) => request.headers['Idempotency-Key'];

void main() {
  late Directory tmp;
  late _Phone phone;

  setUpAll(DakarTime.ensureInitialized);
  setUp(() {
    tmp = Directory.systemTemp.createTempSync('fidju_passager_wiring_');
    phone = _Phone(Directory(p.join(tmp.path, localDatabaseDirectoryName)));
  });
  tearDown(() async {
    await phone.stop();
    if (tmp.existsSync()) tmp.deleteSync(recursive: true);
  });

  group('assemblage des surcharges de main()', () {
    test('la base, les réglages, le compte courant, le relanceur et la file de l\'alerte se résolvent', () async {
      final ProviderContainer c = await phone.start();

      expect(c.read(outboxDatabaseProvider), same(phone.databases!.outbox));
      expect(c.read(outboxConfigProvider), same(passengerOutboxConfig));
      expect(c.read(currentUserSourceProvider), isA<SessionCurrentUserSource>());
      expect(c.read(outboxApiClientProvider), same(c.read(apiClientProvider)));
      expect(c.read(outboxRepositoryProvider), isA<OutboxRepository>());
      expect(c.read(outboxRunnerProvider), isA<OutboxRunner>());
      expect(c.read(alertQueueProvider), isA<OutboxAlertQueue>());
      expect(c.read(userScopeListenersProvider).whereType<OutboxUserScopeListener>(), hasLength(1));
      // Le cycle de vie de la file se lit sans exception.
      c.read(outboxLifecycleProvider);
    });

    test('réglages de la file : mêmes valeurs que le chauffeur, âge maximal de 72 heures (ADR 0014)', () {
      expect(passengerOutboxConfig.maxAge, const Duration(hours: 72));
      expect(passengerOutboxConfig.baseBackoff, const Duration(seconds: 5));
      expect(passengerOutboxConfig.maxBackoff, const Duration(minutes: 5));
      expect(passengerOutboxConfig.defaultRetryAfter, const Duration(seconds: 30));
      expect(passengerOutboxConfig.cycleInterval, const Duration(seconds: 30));
      expect(
        passengerOutboxConfig.independentOperations.map((ApiOperation o) => o.operationId),
        <String>['triggerSafetyAlert'],
      );
    });

    test('sans base ouverte : aucune surcharge, la file n\'existe pas, l\'alerte reste directe', () {
      final ProviderContainer c = ProviderContainer();
      addTearDown(c.dispose);

      expect(passengerOutboxOverrides(null), isEmpty);
      expect(c.read(alertQueueProvider), isNull);
      expect(c.read(userScopeListenersProvider), isEmpty);
    });

    test('main.dart ouvre la base sans bloquer le démarrage et branche la file et le suivi de l\'alerte', () {
      final String source = File('lib/main.dart').readAsStringSync();

      expect(source, contains('Future<void> main() async'));
      expect(source, contains('await tryOpenLocalDatabases()'));
      expect(source, contains('passengerOutboxOverrides(databases)'));
      expect(source, contains('passengerSessionAndFirstLaunchOverrides()'));
      expect(source, contains('AlertHost(child: OutboxHost('));
      // Sans base, ni file ni suivi : l'app est montée telle quelle.
      expect(source, contains('databases == null'));
    });

    test('la base ne sert qu\'une fois ouverte : le fichier est créé avec la file', () async {
      await phone.start();

      expect(File(p.join(phone.dir.path, outboxDatabaseFileName)).existsSync(), isTrue);
    });
  });

  group('OutboxHost', () {
    testWidgets('la file ne démarre qu\'une fois la session lue', (WidgetTester tester) async {
      final Completer<SessionState> session = Completer<SessionState>();
      int started = 0;

      await tester.pumpWidget(
        ProviderScope(
          overrides: [
            sessionControllerProvider.overrideWith(() => _SlowSession(session.future)),
            outboxLifecycleProvider.overrideWith((Ref ref) {
              started++;
            }),
          ],
          child: const OutboxHost(child: SizedBox()),
        ),
      );
      expect(started, 0);

      session.complete(const SessionSignedOut());
      await tester.pump();
      await tester.pump();

      expect(started, 1);
    });
  });

  group('alerte gardée sans réseau', () {
    test('gardée avant tout envoi, un double geste la retrouve, elle part seule avec sa clé au retour du réseau', () async {
      final ProviderContainer c = await phone.start();
      final String token = await phone.signIn(_userA);
      c.read(outboxLifecycleProvider);
      phone.offline = true;

      final AlertResult first = await phone.queue.send(_rideId);
      final AlertResult second = await phone.queue.send(_rideId);

      expect(first, isA<AlertQueued>());
      final String key = (first as AlertQueued).idempotencyKey!;
      expect(second, isA<AlertQueued>().having((AlertQueued r) => r.idempotencyKey, 'clé', key));
      // Dans la base, une seule ligne, avec la course et rien d'autre (position non jointe).
      final List<OutboxEntry> kept = await phone.store.all();
      expect(kept.map((OutboxEntry e) => e.idempotencyKey), <String>[key]);
      expect(kept.single.path, _alertsPath);
      expect(jsonDecode(kept.single.body!), <String, Object?>{'rideId': _rideId});
      expect(phone.alertCalls.map(_key).toSet(), <String?>{key});

      await phone.networkBack();

      expect(phone.alertCalls.map(_key).toSet(), <String?>{key}, reason: 'une seule clé, jamais une seconde');
      expect(phone.alertCalls.last.headers['Authorization'], 'Bearer $token');
      expect(await phone.store.all(), isEmpty);
    });

    test('l\'écran dit « en attente », puis « envoyée » seulement sur la réponse 201 du cœur', () async {
      final ProviderContainer c = await phone.start();
      c.listen(alertControllerProvider, (AlertState? _, AlertState _) {});
      await phone.signIn(_userA);
      c.read(outboxLifecycleProvider);
      phone.offline = true;

      c.read(alertControllerProvider.notifier).open(_rideId);
      await c.read(alertControllerProvider.notifier).send();

      expect(c.read(alertControllerProvider).phase, AlertPhase.queued);
      expect(c.read(alertControllerProvider).showsNotice, isFalse, reason: 'la fenêtre est ouverte');

      await phone.networkBack();

      expect(c.read(alertControllerProvider).phase, AlertPhase.sent);
      expect(phone.alertCalls.map(_key).toSet(), hasLength(1));
    });

    test('redémarrage : l\'alerte est toujours gardée, relue depuis la file, puis elle part avec sa clé d\'origine', () async {
      await phone.start();
      final String token = await phone.signIn(_userA);
      phone.offline = true;
      final AlertResult queued = await phone.queue.send(_rideId);
      final String key = (queued as AlertQueued).idempotencyKey!;
      await phone.stop();
      phone.core.clear();

      final ProviderContainer c = await phone.start();
      c.listen(alertControllerProvider, (AlertState? _, AlertState _) {});
      await settle();

      expect(c.read(alertControllerProvider).phase, AlertPhase.queued);
      expect(c.read(alertControllerProvider).rideId, _rideId);
      expect(c.read(alertControllerProvider).showsNotice, isTrue);
      expect((await phone.store.all()).single.idempotencyKey, key);

      phone.offline = false;
      c.read(outboxLifecycleProvider);
      await settle();

      expect(phone.alertCalls.map(_key).toSet(), <String?>{key});
      expect(phone.alertCalls.single.headers['Authorization'], 'Bearer $token');
      expect(c.read(alertControllerProvider).phase, AlertPhase.sent);
      expect(await phone.store.all(), isEmpty);
    });

    test('redémarrage, suivi posé avant la lecture de la session : le refus de l\'envoi est lu', () async {
      await phone.start();
      await phone.signIn(_userA);
      phone.offline = true;
      await phone.queue.send(_rideId);
      await phone.stop();
      phone.offline = false;
      phone.refuseAlerts = true;

      final ProviderContainer c = await phone.start(awaitSession: false);
      c.listen(alertControllerProvider, (AlertState? _, AlertState _) {});
      await c.read(sessionControllerProvider.future);
      c.read(outboxLifecycleProvider);
      await settle();

      expect(c.read(alertControllerProvider).phase, AlertPhase.failed);
      expect(c.read(alertControllerProvider).failure, AlertFailure.notActive);
      expect(c.read(alertControllerProvider).showsNotice, isTrue);
    });

    test('redémarrage après 72 heures : jamais envoyée, et dite non envoyée', () async {
      await phone.start();
      // Session de 30 jours, comme au cœur : elle est encore ouverte après 72 heures.
      await phone.signIn(_userA, refreshExpiresIn: 2592000);
      phone.offline = true;
      await phone.queue.send(_rideId);
      await phone.stop();
      phone.core.clear();
      phone.offline = false;
      phone.now = phone.now.add(const Duration(hours: 73));

      final ProviderContainer c = await phone.start(awaitSession: false);
      c.listen(alertControllerProvider, (AlertState? _, AlertState _) {});
      await c.read(sessionControllerProvider.future);
      // Ordre de `OutboxHost` : la file démarre à l'image qui suit la lecture de la session.
      await Future<void>.delayed(const Duration(milliseconds: 20));
      c.read(outboxLifecycleProvider);
      await settle();

      expect(phone.alertCalls, isEmpty);
      expect(await phone.store.all(), isEmpty);
      expect(c.read(alertControllerProvider).phase, AlertPhase.failed);
      expect(c.read(alertControllerProvider).failure, AlertFailure.expired);
      expect(c.read(alertControllerProvider).showsNotice, isTrue);
    });

    test('refus définitif au renvoi (course terminée) : lisible au suivi, la ligne quitte la file', () async {
      final ProviderContainer c = await phone.start();
      c.listen(alertControllerProvider, (AlertState? _, AlertState _) {});
      await phone.signIn(_userA);
      c.read(outboxLifecycleProvider);
      phone.offline = true;
      c.read(alertControllerProvider.notifier).open(_rideId);
      await c.read(alertControllerProvider.notifier).send();
      c.read(alertControllerProvider.notifier).close();

      phone.refuseAlerts = true;
      await phone.networkBack();

      expect(c.read(alertControllerProvider).phase, AlertPhase.failed);
      expect(c.read(alertControllerProvider).failure, AlertFailure.notActive);
      expect(c.read(alertControllerProvider).showsNotice, isTrue);
      expect(await phone.store.all(), isEmpty);
    });

    test('refus au premier essai, réseau présent : « non envoyée », rien n\'est gardé', () async {
      await phone.start();
      await phone.signIn(_userA);
      phone.refuseAlerts = true;

      final AlertResult result = await phone.queue.send(_rideId);

      expect(result, isA<AlertRefused>().having((AlertRefused r) => r.failure, 'raison', AlertFailure.notActive));
      expect(await phone.store.all(), isEmpty);
    });

    test('sans session ouverte : rien n\'est enregistré, « non envoyée »', () async {
      await phone.start();

      final AlertResult result = await phone.queue.send(_rideId);

      expect(result, isA<AlertRefused>().having((AlertRefused r) => r.failure, 'raison', AlertFailure.sessionRequired));
      expect(await phone.store.all(), isEmpty);
    });

    test('au-delà de 72 heures : purgée sans être envoyée, donnée comme trop ancienne', () async {
      final ProviderContainer c = await phone.start();
      await phone.signIn(_userA);
      phone.offline = true;
      await phone.queue.send(_rideId);
      phone.core.clear();
      phone.offline = false;

      phone.now = phone.now.add(const Duration(hours: 73));
      expect(phone.queue.isExpired(DateTime.utc(2026, 12, 18, 8)), isTrue);
      expect(phone.queue.isExpired(phone.now.subtract(const Duration(hours: 71))), isFalse);
      await c.read(outboxRepositoryProvider).process(force: true);

      expect(phone.alertCalls, isEmpty, reason: 'jamais envoyée au-delà de l\'âge maximal');
      expect(await phone.store.all(), isEmpty);
    });
  });

  group('retour au premier plan', () {
    test('après une coupure : l\'alerte gardée repart sans attendre l\'attente croissante', () async {
      final ProviderContainer c = await phone.start();
      await phone.signIn(_userA);
      phone.offline = true;
      await phone.queue.send(_rideId);
      phone.offline = false;
      phone.core.clear();

      await c.read(outboxForegroundRetryProvider)();
      await settle();

      expect(phone.alertCalls, hasLength(1));
      expect(await phone.store.all(), isEmpty);
    });

    test('un Retry-After du cœur reste respecté', () async {
      final ProviderContainer c = await phone.start();
      await phone.signIn(_userA);
      phone.alertProblem = (429, 'RATE_LIMITED', <String, String>{'retry-after': '120'});
      await phone.queue.send(_rideId);
      await settle();
      phone.alertProblem = null;
      phone.core.clear();

      await c.read(outboxForegroundRetryProvider)();
      await settle();

      expect(phone.alertCalls, isEmpty);
      expect(await phone.store.all(), hasLength(1));
    });

    /// Alerte retenue par un 429 `Retry-After: 120` ; le cœur est ensuite disponible et dix
    /// secondes passent. Rend la clé de l'alerte.
    Future<String> holdAlert(ProviderContainer c) async {
      c.read(outboxLifecycleProvider);
      await phone.signIn(_userA);
      phone.alertProblem = (429, 'RATE_LIMITED', <String, String>{'retry-after': '120'});
      await phone.queue.send(_rideId);
      await settle();
      final String key = _key(phone.alertCalls.single)!;
      phone.alertProblem = null;
      phone.core.clear();
      phone.now = phone.now.add(const Duration(seconds: 10));
      return key;
    }

    test('alerte en 429 : renvoyée dès le retour du réseau, avec la même clé', () async {
      final ProviderContainer c = await phone.start();
      final String key = await holdAlert(c);

      await phone.networkBack();

      expect(phone.alertCalls, hasLength(1));
      expect(_key(phone.alertCalls.single), key);
      expect(await phone.store.all(), isEmpty);
    });

    test('alerte en 429 : renvoyée dès la reconnexion, avec la même clé', () async {
      final ProviderContainer c = await phone.start();
      final String key = await holdAlert(c);

      await phone.session.endBecause(SessionEndReason.refreshRejected);
      await phone.signIn(_userA, marker: 'b');
      await settle();

      expect(phone.alertCalls, hasLength(1));
      expect(_key(phone.alertCalls.single), key);
      expect(await phone.store.all(), isEmpty);
    });

    testWidgets('OutboxHost relance la file quand l\'app revient au premier plan', (WidgetTester tester) async {
      int retries = 0;

      await tester.pumpWidget(
        ProviderScope(
          overrides: [
            sessionControllerProvider.overrideWith(
              () => _SlowSession(Future<SessionState>.value(const SessionSignedOut())),
            ),
            outboxLifecycleProvider.overrideWith((Ref ref) {}),
            outboxForegroundRetryProvider.overrideWithValue(() async {
              retries++;
            }),
          ],
          child: const OutboxHost(child: SizedBox()),
        ),
      );
      await tester.pump();
      await tester.pump();
      expect(retries, 0);

      for (final AppLifecycleState state in <AppLifecycleState>[
        AppLifecycleState.inactive,
        AppLifecycleState.hidden,
        AppLifecycleState.paused,
        AppLifecycleState.hidden,
        AppLifecycleState.inactive,
        AppLifecycleState.resumed,
      ]) {
        tester.binding.handleAppLifecycleStateChanged(state);
      }
      await tester.pump();

      expect(retries, 1);
    });
  });

  group('compte désactivé avec une alerte en attente', () {
    test('« non envoyée » est dite, l\'action reste à l\'écart, rien sous un autre compte', () async {
      final ProviderContainer c = await phone.start();
      c.listen(alertControllerProvider, (AlertState? _, AlertState _) {});
      await phone.signIn(_userA);
      c.read(outboxLifecycleProvider);
      phone.offline = true;
      c.read(alertControllerProvider.notifier).open(_rideId);
      await c.read(alertControllerProvider.notifier).send();
      c.read(alertControllerProvider.notifier).close();

      phone.alertProblem = (403, 'ACCOUNT_DISABLED', <String, String>{});
      await phone.networkBack();

      expect(c.read(alertControllerProvider).failure, AlertFailure.accountDisabled);
      expect(c.read(alertControllerProvider).showsNotice, isTrue);
      expect((await phone.store.all()).single.isolated, isTrue);

      phone.alertProblem = null;
      phone.core.clear();
      await phone.signIn(_userB);
      await settle();

      expect(c.read(alertControllerProvider).showsNotice, isFalse);
      expect(phone.alertCalls, isEmpty);
    });
  });

  group('changement de compte', () {
    test('l\'alerte du premier compte (session expirée) n\'est ni envoyée, ni vue sous le second', () async {
      final ProviderContainer c = await phone.start();
      c.read(outboxLifecycleProvider);
      await phone.signIn(_userA);
      phone.offline = true;
      final String keyA = ((await phone.queue.send(_rideId)) as AlertQueued).idempotencyKey!;
      await phone.session.endBecause(SessionEndReason.refreshRejected);
      phone.offline = false;
      phone.core.clear();

      final String tokenB = await phone.signIn(_userB);
      await settle();

      expect(phone.alertCalls.map(_key), isNot(contains(keyA)));
      expect(phone.alertCalls.where((http.Request r) => r.headers['Authorization'] != 'Bearer $tokenB'), isEmpty);
      expect(await phone.queue.watchPending().first, isEmpty);
      final List<OutboxEntry> kept = await phone.store.all();
      expect(kept.map((OutboxEntry e) => e.idempotencyKey), <String>[keyA]);
      expect(kept.single.isolated, isTrue);
    });

    test('déconnexion volontaire puis autre compte : l\'alerte du premier est purgée, jamais envoyée', () async {
      final ProviderContainer c = await phone.start();
      c.read(outboxLifecycleProvider);
      await phone.signIn(_userA);
      phone.offline = true;
      await phone.queue.send(_rideId);
      await phone.session.signOut();
      phone.offline = false;
      phone.core.clear();

      await phone.signIn(_userB);
      await settle();

      expect(phone.alertCalls, isEmpty);
      expect(await phone.store.all(), isEmpty);
    });

    test('l\'écran du second compte ne reprend pas l\'alerte du premier', () async {
      final ProviderContainer c = await phone.start();
      c.listen(alertControllerProvider, (AlertState? _, AlertState _) {});
      c.read(outboxLifecycleProvider);
      await phone.signIn(_userA);
      phone.offline = true;
      c.read(alertControllerProvider.notifier).open(_rideId);
      await c.read(alertControllerProvider.notifier).send();
      c.read(alertControllerProvider.notifier).close();
      expect(c.read(alertControllerProvider).phase, AlertPhase.queued);
      await phone.session.endBecause(SessionEndReason.refreshRejected);
      await settle();
      expect(
        c.read(alertControllerProvider).session,
        AlertSessionStatus.awaitingLogin,
        reason: 'session expirée : « en attente de reconnexion », jamais « envoyée »',
      );
      expect(c.read(alertControllerProvider).phase, AlertPhase.queued);

      await phone.signIn(_userB);
      await settle();

      expect(c.read(alertControllerProvider).rideId, isNull);
      expect(c.read(alertControllerProvider).showsNotice, isFalse);
    });

    test('le même compte se reconnecte : son alerte repart sous son nouveau jeton, avec sa clé d\'origine', () async {
      final ProviderContainer c = await phone.start();
      c.read(outboxLifecycleProvider);
      await phone.signIn(_userA);
      phone.offline = true;
      final String key = ((await phone.queue.send(_rideId)) as AlertQueued).idempotencyKey!;
      await phone.session.endBecause(SessionEndReason.refreshRejected);
      phone.offline = false;
      phone.core.clear();

      final String renewed = await phone.signIn(_userA, marker: 'b');
      await settle();

      expect(phone.alertCalls, hasLength(1));
      expect(_key(phone.alertCalls.single), key);
      expect(phone.alertCalls.single.headers['Authorization'], 'Bearer $renewed');
      expect(await phone.store.all(), isEmpty);
    });
  });

  group('suppression du compte (L1-ACC-03)', () {
    test('l\'effacement vide la file du compte, actions mises à l\'écart comprises', () async {
      final ProviderContainer c = await phone.start();
      c.read(outboxLifecycleProvider);
      await phone.signIn(_userA);
      phone.offline = true;
      await phone.queue.send(_rideId);
      await phone.session.endBecause(SessionEndReason.accountDisabled);
      await settle();
      expect((await phone.store.all()).single.isolated, isTrue);

      await c.read(accountLocalWipeProvider)(_userA);
      await settle();

      expect(await phone.store.all(), isEmpty);
    });

    test('réseau ouvert : aucune action du compte ne part pendant l\'effacement', () async {
      final ProviderContainer c = await phone.start();
      c.read(outboxLifecycleProvider);
      await phone.signIn(_userA);
      phone.offline = true;
      await phone.queue.send(_rideId);
      // Actions à l'écart alors que leur auteur est encore connecté : le pire cas, où une
      // remise en état d'envoi les ferait partir.
      final OutboxRepository repository = c.read(outboxRepositoryProvider);
      await repository.onSessionExpired(_userA);
      await settle();
      phone.offline = false;
      phone.core.clear();

      final Future<void> wipe = c.read(accountLocalWipeProvider)(_userA);
      phone.network.changes.add(true);
      await Future.wait(<Future<Object?>>[wipe, repository.process(force: true)]);
      await settle();

      expect(phone.alertCalls, isEmpty);
      expect(await phone.store.all(), isEmpty);
    });
  });
}
