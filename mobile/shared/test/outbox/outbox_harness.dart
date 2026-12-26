import 'dart:async';
import 'dart:convert';
import 'dart:io' show SocketException;

import 'package:drift/drift.dart';
import 'package:drift/native.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';

/// Opérations de test (non déclarées dans `ApiOperation.declared`).
const ApiOperation collectPayment = ApiOperation(
  operationId: 'testCollectPayment',
  method: 'POST',
  path: '/api/v1/test/encaissements',
);
const ApiOperation closeShift = ApiOperation(
  operationId: 'testCloseShift',
  method: 'POST',
  path: '/api/v1/test/service/fermeture',
);
const ApiOperation requestOtpOperation = ApiOperation(
  operationId: 'requestOtp',
  method: 'POST',
  path: '/api/v1/auth/otp/requests',
);
const ApiOperation verifyOtpOperation = ApiOperation(
  operationId: 'verifyOtp',
  method: 'POST',
  path: '/api/v1/auth/otp/verifications',
);

const OutboxConfig testConfig = OutboxConfig(
  baseBackoff: Duration(seconds: 10),
  maxBackoff: Duration(minutes: 2),
  defaultRetryAfter: Duration(seconds: 30),
  cycleInterval: Duration(seconds: 60),
);

class FakeUsers implements CurrentUserSource, AccessTokenSource {
  FakeUsers(this.userId);
  String? userId;

  /// Si renseigné, le compte devient celui-ci juste avant l'envoi : changement
  /// de compte pendant l'acquisition du jeton.
  String? switchOnSend;

  /// Si vrai, le renouvellement du jeton est en panne passagère (Keycloak 503).
  bool refreshUnavailable = false;

  @override
  Future<String?> currentUserId() async => userId;

  /// Comme la session : refuse si le compte n'est plus celui de l'auteur.
  @override
  Future<T> runAs<T>(String expected, Future<T> Function() send) async {
    if (switchOnSend != null) userId = switchOnSend;
    if (userId != expected) throw const OutboxUserChanged();
    if (refreshUnavailable) throw const TokenRefreshUnavailable();
    return send();
  }

  @override
  Object? currentSessionMark() => 0;

  /// Sans session réelle, le refus vise toujours la session courante.
  @override
  bool refusalStillApplies(String userId, Object? mark) => true;

  /// Jeton propre à l'utilisateur courant : permet de vérifier sous quel
  /// compte une requête part.
  @override
  Future<String?> accessToken() async => userId == null ? null : 'jeton-de-$userId';
}

class FakeNetwork implements NetworkStatus {
  final StreamController<bool> _changes = StreamController<bool>.broadcast();
  bool online = true;

  @override
  Future<bool> get isOnline async => online;

  @override
  Stream<bool> get onlineChanges => _changes.stream;

  void set(bool value) {
    online = value;
    _changes.add(value);
  }
}

/// Requête vue par le faux serveur.
class SeenRequest {
  SeenRequest(http.Request request)
    : method = request.method,
      path = request.url.path,
      key = request.headers['Idempotency-Key'],
      authorization = request.headers['Authorization'],
      body = request.body.isEmpty ? null : jsonDecode(request.body);

  final String method;
  final String path;
  final String? key;
  final String? authorization;
  final Object? body;
}

typedef ServerReply = FutureOr<http.Response> Function(SeenRequest request);

http.Response ok([int status = 200, Map<String, String>? headers]) =>
    http.Response('{}', status, headers: <String, String>{'content-type': 'application/json', ...?headers});

http.Response problem(int status, String code, {Map<String, String>? headers}) => http.Response.bytes(
  utf8.encode(jsonEncode(<String, Object?>{'status': status, 'code': code, 'title': 'x'})),
  status,
  headers: <String, String>{'content-type': 'application/problem+json', ...?headers},
);

/// Tout ce qu'il faut pour tester la file, avec une base en mémoire, une
/// horloge réglable et un faux serveur.
class OutboxHarness {
  OutboxHarness({String? user = 'chauffeur-a', OutboxConfig config = testConfig, QueryInterceptor? interceptor})
    : users = FakeUsers(user) {
    final QueryExecutor memory = NativeDatabase.memory();
    database = OutboxDatabase(interceptor == null ? memory : memory.interceptWith(interceptor));
    store = OutboxStore(database);
    client = ApiClient(
      config: ApiConfig(baseUrl: Uri.parse('https://api.exemple.test')),
      httpClient: MockClient((http.Request request) async {
        final SeenRequest seen = SeenRequest(request);
        requests.add(seen);
        return reply(seen);
      }),
      tokens: users,
      now: () => now,
    );
    processor = OutboxProcessor(
      store: store,
      client: client,
      users: users,
      config: config,
      now: () => now,
    );
    repository = OutboxRepository(store: store, processor: processor, users: users, now: () => now);
  }

  final FakeUsers users;
  late final OutboxDatabase database;
  late final OutboxStore store;
  late final ApiClient client;
  late final OutboxProcessor processor;
  late final OutboxRepository repository;

  DateTime now = DateTime.utc(2026, 11, 22, 10);
  final List<SeenRequest> requests = <SeenRequest>[];

  /// Réponse du faux serveur ; par défaut, la coupure réseau.
  ServerReply reply = (SeenRequest _) => throw const SocketException('coupure');

  void offline() => reply = (SeenRequest _) => throw const SocketException('coupure');
  void online([http.Response Function()? response]) => reply = (SeenRequest _) => (response ?? ok)();

  Future<void> dispose() async {
    await processor.dispose();
    await database.close();
  }
}
