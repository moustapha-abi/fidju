import 'dart:async';
import 'dart:convert';
import 'dart:io';

import 'package:chauffeur/core/api_providers.dart';
import 'package:chauffeur/core/app_overrides.dart';
import 'package:chauffeur/core/secure_store.dart';
import 'package:chauffeur/data/local/local_databases.dart';
import 'package:chauffeur/features/auth/auth_providers.dart';
import 'package:chauffeur/features/auth/tablet_token_client.dart';
import 'package:chauffeur/features/offer/offer_controller.dart';
import 'package:chauffeur/features/offer/offer_state.dart';
import 'package:chauffeur/features/ride/ride_controller.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';
import 'package:path/path.dart' as p;

import '../data/local/database_key_test.dart' show FakeSecureStore;
import '../features/auth/auth_fakes.dart';
import '../features/offer/offer_fakes.dart' show demoNow, demoRideId, offerJson;
import '../features/ride/api_ride_gateway_test.dart' show rideJson;
import '../features/ride/ride_fakes.dart' as ride_fakes show demoRideId;
import '../features/service/api_shift_gateway_test.dart' show shiftJson;

/// Lectures de la proposition de course et fin de session (issue #717) : vraies passerelles,
/// vrai `SessionController`, vrai `ServiceScopeListener`, faux transport HTTP du cœur et de
/// Keycloak, tout assemblé comme dans `main()` (`chauffeurAppOverrides`). Aucun écouteur n'est
/// ajouté sur le contrôleur et aucun délai n'est introduit : lire le contrôleur après la fin de
/// session le reconstruirait et ferait avancer sa génération, ce qui cacherait le défaut. Les
/// effets sont donc observés là où une lecture tardive les laisse sans reconstruire le
/// contrôleur : minuterie du temps restant démarrée, course à reprendre du chauffeur suivant,
/// message « Actualiser » de la relecture du service.
///
/// Les tests de réponse tardive échouent sans le correctif : la génération du contrôleur n'avance
/// qu'à sa reconstruction (lecture suivante) et la lecture ne compare pas l'époque de la session.
/// Le test du renouvellement de jeton est un test de NON-RÉGRESSION (même chauffeur).

class _Signer implements ClientAssertionSigner {
  @override
  Future<String> sign({required Uri endpoint}) async => 'assertion';
}

/// Stockage des jetons dont l'effacement peut être retenu : tient la fin de session entre
/// l'avance de l'époque et la prévenance des écouteurs.
class _GatedStore extends FakeSecureStore {
  Completer<void>? deleteGate;

  @override
  Future<void> delete(String key) async {
    final Completer<void>? held = deleteGate;
    if (held != null) await held.future;
    return super.delete(key);
  }
}

http.Response _json(int status, Object body) =>
    http.Response(jsonEncode(body), status, headers: <String, String>{'content-type': 'application/json'});

http.Response _problem(int status, String code) =>
    _json(status, <String, Object?>{'status': status, 'code': code, 'title': 'refus'});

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
  final String offersPath = ApiOperation.getCurrentDispatchOffer.path;
  final String shiftPath = ApiOperation.getCurrentShift.path;

  late Directory tmp;
  late LocalDatabases databases;
  late _GatedStore tokenStorage;
  late List<http.Request> core;
  late List<http.Request> keycloak;
  late List<Timer> timers;

  /// Nombre de minuteries du temps restant démarrées par le contrôleur.
  late int timerStarts;

  /// Retient la réponse du cœur à la prochaine requête vers [gatePath] tant qu'il n'est pas terminé.
  Completer<void>? gate;
  String? gatePath;

  /// Réponse du cœur ; par défaut `204` aux lectures.
  late http.Response Function(http.Request) coreAnswer;

  setUpAll(DakarTime.ensureInitialized);

  setUp(() async {
    tmp = Directory.systemTemp.createTempSync('fidju_offer_reads_test_');
    databases = await LocalDatabases.open(
      directory: Directory(p.join(tmp.path, 'fidju_db')),
      keyStore: FakeSecureStore(),
    );
    tokenStorage = _GatedStore();
    core = <http.Request>[];
    keycloak = <http.Request>[];
    timers = <Timer>[];
    timerStarts = 0;
    gate = null;
    gatePath = null;
    coreAnswer = (http.Request request) => http.Response('', 204);
  });

  tearDown(() async {
    for (final Timer timer in timers) {
      timer.cancel();
    }
    await databases.close();
    if (tmp.existsSync()) tmp.deleteSync(recursive: true);
  });

  /// Conteneur de l'app : surcharges de `main()`, transports HTTP doublés. Seules l'horloge de la
  /// proposition et la fabrique de minuterie sont remplacées (pour compter les minuteries et pour
  /// que la proposition ne soit pas déjà échue).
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
            if (held != null && request.url.path == gatePath) {
              gate = null;
              await held.future;
            }
            return coreAnswer(request);
          }),
        ),
        clientAssertionSignerProvider.overrideWithValue(_Signer()),
        chauffeurSecureStoreProvider.overrideWithValue(tokenStorage),
        sessionClockProvider.overrideWithValue(() => start),
        webSessionCleanerProvider.overrideWithValue(FakeCleaner(CallLog())),
        offerClockProvider.overrideWithValue(() => demoNow),
        offerTimerFactoryProvider.overrideWithValue((Duration period, void Function(Timer timer) callback) {
          timerStarts++;
          final Timer timer = Timer.periodic(const Duration(days: 1), callback);
          timers.add(timer);
          return timer;
        }),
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

  SessionState? sessionOf(ProviderContainer c) => c.read(sessionControllerProvider).value;

  bool fromA(http.Request request) => request.headers['Authorization'] == 'Bearer $tokenA';

  int gets(String path) => core.where((http.Request r) => r.method == 'GET' && r.url.path == path).length;

  int renewals() => keycloak.where((http.Request r) => r.bodyFields['grant_type'] == 'refresh_token').length;

  group('lecture de A en vol, session de A terminée avant la réponse', () {
    test('proposition en attente rendue à A après sa déconnexion : ni minuterie ni état pour B', () async {
      final ProviderContainer c = await signedIn();
      coreAnswer = (http.Request request) => fromA(request) ? _json(200, offerJson()) : http.Response('', 204);
      final Completer<void> release = Completer<void>();
      gate = release;
      gatePath = offersPath;

      // Première lecture du contrôleur : sa construction lance la lecture de la proposition.
      c.read(offerControllerProvider);
      await _settle();
      expect(gets(offersPath), 1, reason: 'la lecture de A est partie et attend');

      await c.read(sessionControllerProvider.notifier).signOut();
      await signInB(c);
      release.complete();
      await _settle();

      expect(timerStarts, 0, reason: 'la proposition de A n\'est jamais armée pour B');
      expect(sessionOf(c), isA<SessionSignedIn>());
      expect((sessionOf(c)! as SessionSignedIn).userId, 'chauffeur-2');
      expect(renewals(), 0);
      // B lit son propre contrôleur : rien de A.
      expect(c.read(offerControllerProvider).phase, isNot(OfferPhase.offered));
      expect(c.read(offerControllerProvider).offer, isNull);
    });

    test('même réponse arrivée pendant la fin de session, avant que les écouteurs soient prévenus (époque)', () async {
      final ProviderContainer c = await signedIn();
      coreAnswer = (http.Request request) => fromA(request) ? _json(200, offerJson()) : http.Response('', 204);
      final Completer<void> release = Completer<void>();
      gate = release;
      gatePath = offersPath;
      c.read(offerControllerProvider);
      await _settle();
      expect(gets(offersPath), 1);

      // La déconnexion avance l'époque puis attend l'effacement des jetons : les écouteurs
      // (`ServiceScopeListener`) ne sont pas encore prévenus, le contrôleur n'est pas invalidé.
      final Completer<void> deleteGate = Completer<void>();
      tokenStorage.deleteGate = deleteGate;
      final Future<void> signingOut = c.read(sessionControllerProvider.notifier).signOut();
      await _settle();
      release.complete();
      await _settle();

      expect(timerStarts, 0, reason: 'la session de A a fini : sa réponse est tardive');

      tokenStorage.deleteGate = null;
      deleteGate.complete();
      await signingOut;
      await _settle();
      expect(timerStarts, 0);
    });

    test('course à reprendre : la réponse tardive de A ne règle pas la reprise de B', () async {
      final ProviderContainer c = await signedIn();
      coreAnswer = (http.Request request) =>
          fromA(request) ? _problem(404, 'RIDE_NOT_FOUND') : http.Response('', 204);
      c.read(offerResumeRideIdProvider.notifier).set(demoRideId);
      final OfferController controller = c.read(offerControllerProvider.notifier);
      final Completer<void> release = Completer<void>();
      gate = release;
      gatePath = '/api/v1/rides/$demoRideId';
      controller.markResumeReady();
      unawaited(controller.catchUp());
      await _settle();
      expect(gets(gatePath!), 1, reason: 'la relecture de la course de A est partie et attend');

      await c.read(sessionControllerProvider.notifier).signOut();
      await signInB(c);
      // Le service de B publie sa propre course à reprendre (comme `ServiceController`).
      c.read(offerResumeRideIdProvider.notifier).set('0192b6f0-7777-7000-8000-0000000000bb');
      release.complete();
      await _settle();

      expect(
        c.read(offerResumeRideIdProvider),
        '0192b6f0-7777-7000-8000-0000000000bb',
        reason: 'la lecture de A ne règle pas la reprise de B',
      );
      expect(sessionOf(c), isA<SessionSignedIn>());
    });

    test('relecture du service en échec pour A : « Actualiser » n\'est pas montré à B', () async {
      final ProviderContainer c = await signedIn();
      coreAnswer = (http.Request request) =>
          fromA(request) && request.url.path == shiftPath ? _problem(503, 'UNAVAILABLE') : http.Response('', 204);
      final OfferController controller = c.read(offerControllerProvider.notifier);
      await _settle();
      final Completer<void> release = Completer<void>();
      gate = release;
      gatePath = shiftPath;
      unawaited(controller.catchUp());
      await _settle();
      expect(gets(shiftPath), 1, reason: 'la relecture du service de A est partie et attend');

      await c.read(sessionControllerProvider.notifier).signOut();
      await signInB(c);
      release.complete();
      await _settle();

      expect(c.read(offerRecoverNoticeProvider), isNull);
      expect(sessionOf(c), isA<SessionSignedIn>());
      expect(renewals(), 0);
    });

    /// Rien de A n'est visible chez B : contrôleur reconstruit au repos, aucune course transmise
    /// à l'écran de la course, aucun parcours de course ouvert, aucun message de relecture.
    void expectNothingOfA(ProviderContainer c) {
      expect(c.exists(rideControllerProvider), isFalse, reason: 'aucune course ouverte chez B');
      expect(c.read(offerRecoverNoticeProvider), isNull);
      final OfferController controller = c.read(offerControllerProvider.notifier);
      final OfferState state = c.read(offerControllerProvider);
      expect(state.phase, isNot(OfferPhase.accepted));
      expect(state.rideId, isNull);
      expect(state.offer, isNull);
      expect(controller.resumedRideFor(ride_fakes.demoRideId), isNull);
      expect(c.exists(rideControllerProvider), isFalse);
    }

    test('course à reprendre rendue avec succès à A (passager, lieux) après la connexion de B : rien chez B', () async {
      final ProviderContainer c = await signedIn();
      coreAnswer = (http.Request request) =>
          fromA(request) ? _json(200, rideJson()) : http.Response('', 204);
      c.read(offerResumeRideIdProvider.notifier).set(ride_fakes.demoRideId);
      final OfferController controller = c.read(offerControllerProvider.notifier);
      final Completer<void> release = Completer<void>();
      gate = release;
      gatePath = '/api/v1/rides/${ride_fakes.demoRideId}';
      controller.markResumeReady();
      unawaited(controller.catchUp());
      await _settle();
      expect(gets(gatePath!), 1, reason: 'la relecture de la course de A est partie et attend');

      await c.read(sessionControllerProvider.notifier).signOut();
      await signInB(c);
      c.read(offerResumeRideIdProvider.notifier).set('0192b6f0-7777-7000-8000-0000000000bb');
      release.complete();
      await _settle();

      expect(c.read(offerResumeRideIdProvider), '0192b6f0-7777-7000-8000-0000000000bb');
      expectNothingOfA(c);
      expect(sessionOf(c), isA<SessionSignedIn>());
    });

    test('course en cours du service rendue avec succès à A (sa seconde lecture) après la connexion de B : rien chez B', () async {
      final ProviderContainer c = await signedIn();
      coreAnswer = (http.Request request) {
        if (!fromA(request)) return http.Response('', 204);
        if (request.url.path == shiftPath) {
          return _json(200, <String, Object?>{...shiftJson(), 'currentRideId': ride_fakes.demoRideId});
        }
        return _json(200, rideJson());
      };
      final OfferController controller = c.read(offerControllerProvider.notifier);
      await _settle();
      final Completer<void> release = Completer<void>();
      gate = release;
      gatePath = '/api/v1/rides/${ride_fakes.demoRideId}';
      unawaited(controller.catchUp());
      await _settle();
      expect(gets(shiftPath), 1, reason: 'le service de A est lu');
      expect(gets(gatePath!), 1, reason: 'la seconde lecture, celle de la course de A, attend');

      await c.read(sessionControllerProvider.notifier).signOut();
      await signInB(c);
      release.complete();
      await _settle();

      expectNothingOfA(c);
      expect(sessionOf(c), isA<SessionSignedIn>());
      expect(renewals(), 0);
    });
  });

  group('même chauffeur, toujours connecté (critère 2)', () {
    test('un 401 renouvelle le jeton une fois, la proposition est lue et armée comme avant', () async {
      final ProviderContainer c = await signedIn();
      coreAnswer = (http.Request request) => request.headers['Authorization'] == 'Bearer $renewedToken'
          ? _json(200, offerJson())
          : _problem(401, 'UNAUTHENTICATED');

      c.read(offerControllerProvider);
      await _settle();

      final OfferState state = c.read(offerControllerProvider);
      expect(state.phase, OfferPhase.offered);
      expect(state.offer, isNotNull);
      expect(timerStarts, 1);
      expect(renewals(), 1);
      expect(gets(offersPath), 2);
      expect(sessionOf(c), isA<SessionSignedIn>());
    });
  });
}
