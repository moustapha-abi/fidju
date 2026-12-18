import 'dart:convert';
import 'dart:io';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';
import 'package:passager/core/api_providers.dart';
import 'package:passager/core/outbox_config.dart';
import 'package:passager/core/outbox_wiring.dart';
import 'package:passager/data/local/local_databases.dart';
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

  DateTime now = DateTime.utc(2026, 12, 18, 8);
  LocalDatabases? databases;
  ProviderContainer? container;

  List<http.Request> get alertCalls =>
      core.where((http.Request r) => r.method == 'POST' && r.url.path == _alertsPath).toList();

  Future<http.Response> _answer(http.Request request) async {
    core.add(request);
    if (offline) throw http.ClientException('coupé');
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

  Future<ProviderContainer> start() async {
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
    await c.read(sessionControllerProvider.future);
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

  /// Connexion de [user] ; rend le jeton d'accès de cette connexion.
  Future<String> signIn(String user, {String marker = 'a'}) async {
    final String token = _jwt(user, marker);
    await session.signIn(
      SessionGrant(accessToken: token, refreshToken: 'renouvellement-$user', expiresIn: 300, refreshExpiresIn: 1800),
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
    test('la base, les réglages, le compte courant et le relanceur se résolvent', () async {
      final ProviderContainer c = await phone.start();

      expect(c.read(outboxDatabaseProvider), same(phone.databases!.outbox));
      expect(c.read(outboxConfigProvider), same(passengerOutboxConfig));
      expect(c.read(currentUserSourceProvider), isA<SessionCurrentUserSource>());
      expect(c.read(outboxApiClientProvider), same(c.read(apiClientProvider)));
      expect(c.read(outboxRepositoryProvider), isA<OutboxRepository>());
      expect(c.read(outboxRunnerProvider), isA<OutboxRunner>());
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

    test('sans base ouverte : aucune surcharge, la file n\'existe pas', () {
      final ProviderContainer c = ProviderContainer();
      addTearDown(c.dispose);

      expect(passengerOutboxOverrides(null), isEmpty);
      expect(c.read(userScopeListenersProvider), isEmpty);
    });

    test('main.dart ouvre la base sans bloquer le démarrage et branche la file', () {
      final String source = File('lib/main.dart').readAsStringSync();

      expect(source, contains('Future<void> main() async'));
      expect(source, contains('await tryOpenLocalDatabases()'));
      expect(source, contains('passengerOutboxOverrides(databases)'));
      expect(source, contains('passengerSessionAndFirstLaunchOverrides()'));
      expect(source, contains('OutboxHost(child: PassagerApp())'));
      // Sans base, ni file ni suivi : l'app est montée telle quelle.
      expect(source, contains('databases == null'));
    });

    test('la base ne sert qu\'une fois ouverte : le fichier est créé avec la file', () async {
      await phone.start();

      expect(File(p.join(phone.dir.path, outboxDatabaseFileName)).existsSync(), isTrue);
    });
  });
}
