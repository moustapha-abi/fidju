import 'dart:async';
import 'dart:convert';
import 'dart:io';

import 'package:chauffeur/core/api_providers.dart';
import 'package:chauffeur/core/app_overrides.dart';
import 'package:chauffeur/core/secure_store.dart';
import 'package:chauffeur/data/local/local_databases.dart';
import 'package:chauffeur/features/auth/auth_providers.dart';
import 'package:chauffeur/features/auth/tablet_token_client.dart';
import 'package:chauffeur/features/service/close_gateway.dart';
import 'package:chauffeur/features/service/day_counters.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';
import 'package:path/path.dart' as p;

import '../data/local/database_key_test.dart' show FakeSecureStore;
import '../features/auth/auth_fakes.dart';
import '../features/service/api_close_gateway_test.dart' show shiftId, summaryJson;

/// Compteurs du jour et fin de session (issue #718) : vraies passerelles, vrai
/// `SessionController`, vrai `ServiceScopeListener`, faux transport HTTP du cœur et de
/// Keycloak, tout assemblé comme dans `main()` (`chauffeurAppOverrides`). Aucun écouteur n'est
/// ajouté sur le contrôleur et aucun délai n'est introduit : même modèle que
/// `session_offer_reads_assembly_test.dart`.
///
/// Le test de réponse tardive échoue sans le correctif (génération avancée seulement à la
/// reconstruction, pas à l'invalidation). Le test du renouvellement de jeton est un test de
/// NON-RÉGRESSION (même chauffeur).

class _Signer implements ClientAssertionSigner {
  @override
  Future<String> sign({required Uri endpoint}) async => 'assertion';
}

http.Response _json(int status, Object body) =>
    http.Response(jsonEncode(body), status, headers: <String, String>{'content-type': 'application/json'});

http.Response _tokens(String access) => _json(200, <String, Object?>{
  'access_token': access,
  'refresh_token': 'refresh-2',
  'expires_in': 300,
  'refresh_expires_in': 1800,
});

/// Laisse les envois et nettoyages lancés en arrière-plan se terminer (entrées-sorties réelles).
Future<void> _settle() async {
  for (int i = 0; i < 40; i++) {
    await Future<void>.delayed(const Duration(milliseconds: 5));
  }
}

void main() {
  final ApiConfig apiConfig = ApiConfig(baseUrl: Uri.parse('https://core.exemple.test'), debug: false);
  final DateTime start = DateTime.utc(2026, 12, 17, 8);
  final String tokenA = driverJwt(marker: 'a');
  final String renewedToken = driverJwt(marker: 'b');
  final String summaryPath = shiftSummaryPath(shiftId);

  late Directory tmp;
  late LocalDatabases databases;
  late List<http.Request> core;
  late List<http.Request> keycloak;

  /// Retient la réponse du cœur à la prochaine requête vers [summaryPath] tant qu'il n'est pas terminé.
  Completer<void>? gate;

  /// Réponse du cœur.
  late http.Response Function(http.Request) coreAnswer;

  setUpAll(DakarTime.ensureInitialized);

  setUp(() async {
    tmp = Directory.systemTemp.createTempSync('fidju_day_counters_test_');
    databases = await LocalDatabases.open(
      directory: Directory(p.join(tmp.path, 'fidju_db')),
      keyStore: FakeSecureStore(),
    );
    core = <http.Request>[];
    keycloak = <http.Request>[];
    gate = null;
    coreAnswer = (http.Request request) => http.Response('', 204);
  });

  tearDown(() async {
    await databases.close();
    if (tmp.existsSync()) tmp.deleteSync(recursive: true);
  });

  /// Conteneur de l'app : surcharges de `main()`, transports HTTP doublés.
  Future<ProviderContainer> signedIn() async {
    final ProviderContainer c = ProviderContainer(
      overrides: <Override>[
        ...chauffeurAppOverrides(
          authConfig: testConfig,
          apiConfig: apiConfig,
          databases: databases,
          keycloakHttpClient: MockClient((http.Request request) async {
            keycloak.add(request);
            return _tokens(renewedToken);
          }),
        ),
        apiHttpClientProvider.overrideWithValue(
          MockClient((http.Request request) async {
            core.add(request);
            final Completer<void>? held = gate;
            if (held != null && request.url.path == summaryPath) {
              gate = null;
              await held.future;
            }
            return coreAnswer(request);
          }),
        ),
        clientAssertionSignerProvider.overrideWithValue(_Signer()),
        chauffeurSecureStoreProvider.overrideWithValue(FakeSecureStore()),
        sessionClockProvider.overrideWithValue(() => start),
        webSessionCleanerProvider.overrideWithValue(FakeCleaner(CallLog())),
      ],
    );
    addTearDown(c.dispose);
    await c.read(sessionControllerProvider.future);
    await c.read(sessionControllerProvider.notifier).signIn(
      SessionGrant(
        accessToken: tokenA,
        refreshToken: 'refresh-1',
        expiresIn: 300,
        refreshExpiresIn: 1800,
      ),
    );
    return c;
  }

  Future<void> signInB(ProviderContainer c) => c.read(sessionControllerProvider.notifier).signIn(
    SessionGrant(
      accessToken: driverJwt(sub: 'chauffeur-2', marker: 'b2'),
      refreshToken: 'refresh-b',
      expiresIn: 300,
      refreshExpiresIn: 1800,
    ),
  );

  int reads() => core.where((http.Request r) => r.method == 'GET' && r.url.path == summaryPath).length;

  int renewals() => keycloak.where((http.Request r) => r.bodyFields['grant_type'] == 'refresh_token').length;

  test('lecture de A en vol, session de A terminée avant la réponse : rien de A chez B', () async {
    final ProviderContainer c = await signedIn();
    coreAnswer = (http.Request request) => request.url.path == summaryPath
        ? _json(200, summaryJson(status: 'OPEN', handover: null))
        : http.Response('', 204);
    final DayCountersController controller = c.read(dayCountersProvider.notifier);
    final Completer<void> release = Completer<void>();
    gate = release;
    unawaited(controller.refresh(shiftId));
    await _settle();
    expect(reads(), 1, reason: 'la lecture de A est partie et attend');

    await c.read(sessionControllerProvider.notifier).signOut();
    await signInB(c);
    release.complete();
    await _settle();

    // Le contrôleur n'est lu qu'ici, après la réponse tardive.
    final DayCounters seenByB = c.read(dayCountersProvider);
    expect(seenByB.shiftId, isNull);
    expect(seenByB.rideCount, isNull, reason: 'les courses de A ne sont pas montrées à B');
    expect(seenByB.cashCollectedXof, isNull, reason: 'les espèces de A ne sont pas montrées à B');
  });

  test('même chauffeur, renouvellement de jeton : la lecture aboutit comme avant', () async {
    final ProviderContainer c = await signedIn();
    coreAnswer = (http.Request request) => request.headers['Authorization'] == 'Bearer $renewedToken'
        ? _json(200, summaryJson(status: 'OPEN', handover: null))
        : _json(401, <String, Object?>{'status': 401, 'code': 'UNAUTHENTICATED', 'title': 'refus'});

    await c.read(dayCountersProvider.notifier).refresh(shiftId);

    final DayCounters counters = c.read(dayCountersProvider);
    expect(counters.shiftId, shiftId);
    expect(counters.rideCount, 12);
    expect(counters.cashCollectedXof, 4500);
    expect(renewals(), 1);
    expect(reads(), 2, reason: 'un seul nouvel essai après le renouvellement');
  });
}
