import 'dart:async';
import 'dart:convert';
import 'dart:io';

import 'package:chauffeur/core/api_providers.dart';
import 'package:chauffeur/core/app_overrides.dart';
import 'package:chauffeur/core/secure_store.dart';
import 'package:chauffeur/data/local/local_databases.dart';
import 'package:chauffeur/features/auth/auth_providers.dart';
import 'package:chauffeur/features/auth/tablet_token_client.dart';
import 'package:chauffeur/features/cancel/cancel_controller.dart';
import 'package:chauffeur/features/cancel/cancel_gateway.dart';
import 'package:chauffeur/features/cancel/cancel_state.dart';
import 'package:chauffeur/features/offer/offer_controller.dart';
import 'package:chauffeur/features/offer/offer_gateway.dart';
import 'package:chauffeur/features/offer/offer_models.dart';
import 'package:chauffeur/features/offer/offer_state.dart';
import 'package:chauffeur/features/report/report_controller.dart';
import 'package:chauffeur/features/report/report_gateway.dart';
import 'package:chauffeur/features/report/report_state.dart';
import 'package:chauffeur/features/session/session_end_guard.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';
import 'package:path/path.dart' as p;

import '../data/local/database_key_test.dart' show FakeSecureStore;
import '../features/auth/auth_fakes.dart';
import '../features/offer/offer_fakes.dart' show demoNow, demoOfferId, offerJson;
import '../features/payment/cash_fakes.dart' show FakeNetworkStatus;
import '../features/ride/api_ride_gateway_test.dart' show rideJson;
import '../features/ride/ride_fakes.dart' show demoRide, demoRideId;

/// Envois directs du cœur et fin de session (issue #699, suite de #697) : vraies passerelles
/// (réponse à une proposition, annulation, signalement), vrai `SessionController`, vraie file
/// locale, faux transport HTTP du cœur et de Keycloak, tout assemblé comme dans `main()`
/// (`chauffeurAppOverrides`).
///
/// Sans l'enveloppe de session (`SessionReads`), ces envois partent sans passer par
/// `SessionRequestRunner` : un `401` ne renouvelle rien et ne termine rien, un
/// `403 TABLET_REVOKED` non plus, et une panne du point de jeton de Keycloak lève une exception
/// que la passerelle ne rend pas. Les cas de refus propres à la course (`403 FORBIDDEN`, `404`,
/// `409`, `503`, coupure) sont des tests de NON-RÉGRESSION : ils passaient déjà.

class _Signer implements ClientAssertionSigner {
  @override
  Future<String> sign({required Uri endpoint}) async => 'assertion';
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

/// Un des quatre envois directs : sa route, sa réponse de succès, et comment lire son résultat.
class _Send {
  const _Send({
    required this.name,
    required this.path,
    required this.send,
    required this.okResponse,
    required this.conflict,
    required this.isDone,
    required this.isSessionRefusal,
    required this.isForbidden,
    required this.isRetryOffline,
    required this.isRetryNotSent,
    required this.isRetryUnconfirmed,
  });

  final String name;
  final String path;

  /// Envoie le geste sous la clé [key] et rend son résultat.
  final Future<Object> Function(ProviderContainer c, String key) send;

  /// Réponse de succès du cœur.
  final http.Response Function() okResponse;

  /// Refus `409` propre au geste.
  final http.Response Function() conflict;

  final bool Function(Object result) isDone;

  /// Refus définitif « session » (`401`).
  final bool Function(Object result) isSessionRefusal;

  /// Refus définitif « accès » (`403`).
  final bool Function(Object result) isForbidden;

  /// Coupure du réseau, à renvoyer avec la même clé.
  final bool Function(Object result) isRetryOffline;

  /// Réseau coupé AVANT que la requête ne parte (jeton à renouveler, renouvellement après un
  /// `401`) : le cœur n'a rien reçu. Pour une réponse à une proposition, c'est « sans réseau »
  /// sans suspens (jamais « envoyée, en attente de confirmation ») ; l'annulation et le
  /// signalement disent déjà « pas de réseau, rien n'est parti ».
  final bool Function(Object result) isRetryNotSent;

  /// Envoi non confirmé, à renvoyer avec la même clé, sans parler de réseau.
  final bool Function(Object result) isRetryUnconfirmed;
}

final String _acceptPath = ApiOfferGateway.pathFor(ApiOperation.acceptDispatchOffer, demoOfferId);
final String _declinePath = ApiOfferGateway.pathFor(ApiOperation.declineDispatchOffer, demoOfferId);
final String _cancelPath = ApiCancelGateway.pathFor(demoRideId);
final String _reportPath = ApiReportGateway.path;

bool _offerRefused(Object r, OfferFailure failure) => r is OfferAnswerRefused && r.failure == failure;

bool _cancelRefused(Object r, CancelFailure failure) => r is CancelRefused && r.failure == failure;

final List<_Send> _sends = <_Send>[
  _Send(
    name: 'accepter une proposition',
    path: _acceptPath,
    send: (ProviderContainer c, String key) =>
        c.read(offerGatewayProvider).accept(demoOfferId, idempotencyKey: key),
    okResponse: () => _json(200, rideJson()),
    conflict: () => _problem(409, 'OFFER_ALREADY_ANSWERED'),
    isDone: (Object r) => r is OfferAccepted,
    isSessionRefusal: (Object r) => _offerRefused(r, OfferFailure.sessionRequired),
    isForbidden: (Object r) => _offerRefused(r, OfferFailure.forbidden),
    isRetryOffline: (Object r) => r is OfferAnswerRetry && r.offline,
    isRetryNotSent: (Object r) => r is OfferAnswerRetry && r.offline && r.neverRecorded,
    isRetryUnconfirmed: (Object r) => r is OfferAnswerRetry && !r.offline && r.neverRecorded,
  ),
  _Send(
    name: 'refuser une proposition',
    path: _declinePath,
    send: (ProviderContainer c, String key) =>
        c.read(offerGatewayProvider).decline(demoOfferId, idempotencyKey: key),
    okResponse: () => _json(200, <String, Object?>{}),
    conflict: () => _problem(409, 'OFFER_ALREADY_ANSWERED'),
    isDone: (Object r) => r is OfferDeclined,
    isSessionRefusal: (Object r) => _offerRefused(r, OfferFailure.sessionRequired),
    isForbidden: (Object r) => _offerRefused(r, OfferFailure.forbidden),
    isRetryOffline: (Object r) => r is OfferAnswerRetry && r.offline,
    isRetryNotSent: (Object r) => r is OfferAnswerRetry && r.offline && r.neverRecorded,
    isRetryUnconfirmed: (Object r) => r is OfferAnswerRetry && !r.offline && r.neverRecorded,
  ),
  _Send(
    name: 'annuler une course',
    path: _cancelPath,
    send: (ProviderContainer c, String key) =>
        c.read(cancelGatewayProvider).cancel(demoRideId, reason: 'Passager absent', idempotencyKey: key),
    okResponse: () => _json(200, <String, Object?>{}),
    conflict: () => _problem(409, 'RIDE_NOT_CANCELLABLE'),
    isDone: (Object r) => r is CancelDone,
    isSessionRefusal: (Object r) => _cancelRefused(r, CancelFailure.sessionRequired),
    isForbidden: (Object r) => _cancelRefused(r, CancelFailure.forbidden),
    isRetryOffline: (Object r) => r is CancelRetry && r.offline,
    isRetryNotSent: (Object r) => r is CancelRetry && r.offline,
    isRetryUnconfirmed: (Object r) =>
        r is CancelRetry && !r.offline && r.failure == CancelFailure.serverBusy,
  ),
  _Send(
    name: 'signaler un passager',
    path: _reportPath,
    send: (ProviderContainer c, String key) =>
        c.read(reportGatewayProvider).report(demoRideId, description: 'Il a refusé de payer', idempotencyKey: key),
    okResponse: () => _json(201, <String, Object?>{}),
    conflict: () => _problem(409, 'RIDE_NOT_FINISHED'),
    isDone: (Object r) => r is ReportSaved,
    isSessionRefusal: (Object r) => r is ReportRefused && r.failure == ReportFailure.sessionRequired,
    isForbidden: (Object r) => r is ReportDeclined && r.decline == ReportDecline.forbidden,
    isRetryOffline: (Object r) => r is ReportRetry && r.offline,
    isRetryNotSent: (Object r) => r is ReportRetry && r.offline,
    isRetryUnconfirmed: (Object r) =>
        r is ReportRetry && !r.offline && r.failure == ReportFailure.serverBusy,
  ),
];

void main() {
  final ApiConfig apiConfig = ApiConfig(baseUrl: Uri.parse('https://core.exemple.test'), debug: false);
  final DateTime start = DateTime.utc(2026, 12, 17, 8);

  late Directory tmp;
  late LocalDatabases databases;
  late FakeSecureStore tokenStorage;
  late List<http.Request> core;
  late List<http.Request> keycloak;

  /// Horloge du téléphone ; avancée pour faire expirer le jeton d'accès.
  late DateTime clockNow;

  /// Retient la réponse du cœur tant qu'il n'est pas terminé (envoi en vol).
  Completer<void>? gate;

  /// Réponse du cœur ; par défaut une coupure.
  late http.Response Function(http.Request) coreAnswer;

  /// Réponse du point de jeton de Keycloak ; par défaut un renouvellement qui réussit.
  late http.Response Function(http.Request) keycloakAnswer;
  final String renewedToken = driverJwt(marker: 'b');
  final String tokenA = driverJwt(marker: 'a');

  setUpAll(DakarTime.ensureInitialized);

  setUp(() async {
    tmp = Directory.systemTemp.createTempSync('fidju_sends_test_');
    databases = await LocalDatabases.open(
      directory: Directory(p.join(tmp.path, 'fidju_db')),
      keyStore: FakeSecureStore(),
    );
    tokenStorage = FakeSecureStore();
    core = <http.Request>[];
    keycloak = <http.Request>[];
    clockNow = start;
    gate = null;
    coreAnswer = (http.Request request) => throw http.ClientException('coupé');
    keycloakAnswer = (http.Request request) => _tokens(renewedToken);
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
            return keycloakAnswer(request);
          }),
        ),
        apiHttpClientProvider.overrideWithValue(
          MockClient((http.Request request) async {
            core.add(request);
            final Completer<void>? held = gate;
            gate = null;
            await held?.future;
            return coreAnswer(request);
          }),
        ),
        clientAssertionSignerProvider.overrideWithValue(_Signer()),
        chauffeurSecureStoreProvider.overrideWithValue(tokenStorage),
        sessionClockProvider.overrideWithValue(() => clockNow),
        webSessionCleanerProvider.overrideWithValue(FakeCleaner(CallLog())),
        networkStatusProvider.overrideWithValue(FakeNetworkStatus()),
        offerClockProvider.overrideWithValue(() => demoNow),
      ],
    );
    addTearDown(c.dispose);
    await c.read(sessionControllerProvider.future);
    await c.read(sessionControllerProvider.notifier).signIn(
      SessionGrant(accessToken: tokenA, refreshToken: 'refresh-1', expiresIn: 300, refreshExpiresIn: 1800),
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

  int renewals() => keycloak.where((http.Request r) => r.bodyFields['grant_type'] == 'refresh_token').length;

  /// Envois partis vers la route de [gesture] (les envois de la file n'y comptent pas).
  List<http.Request> sent(_Send gesture) =>
      core.where((http.Request r) => r.method == 'POST' && r.url.path == gesture.path).toList();

  /// Le cœur ne sert que sous le jeton renouvelé : `401` sinon, ce qui oblige à passer par Keycloak.
  void coreServesOnlyRenewed(_Send gesture) {
    coreAnswer = (http.Request request) => request.headers['Authorization'] == 'Bearer $renewedToken'
        ? gesture.okResponse()
        : _problem(401, 'UNAUTHENTICATED');
  }

  /// Garde une action sans réseau (ouverture de service) et rend sa clé d'idempotence.
  Future<String> queueOpenShift(ProviderContainer c) async {
    final EnqueueResult result = await c.read(outboxRepositoryProvider).enqueue(
      operation: ApiOperation.openShift,
      body: <String, Object>{'startOdometerKm': 12486},
    );
    expect(result, isA<Queued>());
    return (result as Queued).idempotencyKey!;
  }

  for (final _Send gesture in _sends) {
    group(gesture.name, () {
      test('401 puis succès : un seul renouvellement, un seul renvoi, même clé et même corps', () async {
        final ProviderContainer c = await signedIn();
        coreServesOnlyRenewed(gesture);
        final String key = IdempotencyKey.generate();

        final Object result = await gesture.send(c, key);

        expect(gesture.isDone(result), isTrue);
        final List<http.Request> posts = sent(gesture);
        expect(posts, hasLength(2), reason: 'un seul nouvel essai');
        expect(posts.map((http.Request r) => r.headers['Idempotency-Key']).toSet(), <String?>{key});
        expect(posts.map((http.Request r) => r.body).toSet(), hasLength(1), reason: 'même corps');
        expect(posts.first.headers['Authorization'], 'Bearer $tokenA');
        expect(posts.last.headers['Authorization'], 'Bearer $renewedToken');
        expect(renewals(), 1);
        expect(sessionOf(c), isA<SessionSignedIn>());
        expect(sessionEndLocation(sessionOf(c)), isNull);
      });

      test('401 deux fois : la session se termine (écran « session expirée »), un seul renvoi', () async {
        final ProviderContainer c = await signedIn();
        coreAnswer = (http.Request request) => _problem(401, 'UNAUTHENTICATED');
        final String key = IdempotencyKey.generate();

        final Object result = await gesture.send(c, key);
        await _settle();

        expect(gesture.isSessionRefusal(result), isTrue);
        final List<http.Request> posts = sent(gesture);
        expect(posts, hasLength(2));
        expect(posts.map((http.Request r) => r.headers['Idempotency-Key']).toSet(), <String?>{key});
        expect(renewals(), 1);
        expect(sessionOf(c), const SessionExpired(SessionEndReason.unauthorized));
        expect(sessionEndLocation(sessionOf(c)), sessionExpiredLocation);
        expect(sent(gesture), hasLength(2), reason: 'rien ne boucle');
      });

      test('renouvellement refusé par Keycloak (invalid_grant) : session expirée, pas de renvoi', () async {
        final ProviderContainer c = await signedIn();
        coreAnswer = (http.Request request) => _problem(401, 'UNAUTHENTICATED');
        keycloakAnswer = (http.Request request) => _json(400, <String, Object?>{'error': 'invalid_grant'});

        final Object result = await gesture.send(c, IdempotencyKey.generate());
        await _settle();

        expect(gesture.isSessionRefusal(result), isTrue);
        expect(sent(gesture), hasLength(1));
        expect(sessionOf(c), const SessionExpired(SessionEndReason.refreshRejected));
      });

      for (final (String code, SessionEndReason reason) in <(String, SessionEndReason)>[
        ('TABLET_REVOKED', SessionEndReason.tabletRevoked),
        ('ACCOUNT_DISABLED', SessionEndReason.accountDisabled),
        ('TABLET_IDENTITY_REQUIRED', SessionEndReason.tabletIdentityRequired),
      ]) {
        test('403 $code : la session se termine, sans renouvellement ni renvoi', () async {
          final ProviderContainer c = await signedIn();
          coreAnswer = (http.Request request) => _problem(403, code);

          final Object result = await gesture.send(c, IdempotencyKey.generate());
          await _settle();

          expect(gesture.isDone(result), isFalse);
          expect(sent(gesture), hasLength(1));
          expect(renewals(), 0);
          expect(sessionOf(c), SessionExpired(reason));
          if (reason == SessionEndReason.tabletRevoked) {
            expect(sessionEndLocation(sessionOf(c)), deviceDisabledLocation);
          }
        });
      }

      test('Keycloak en panne : session ouverte, résultat « renvoyable », puis renvoi sous la même clé', () async {
        final ProviderContainer c = await signedIn();
        coreServesOnlyRenewed(gesture);
        keycloakAnswer = (http.Request request) => _json(503, <String, Object?>{'error': 'unavailable'});
        final String key = IdempotencyKey.generate();

        final Object failed = await gesture.send(c, key);
        await _settle();

        expect(gesture.isRetryUnconfirmed(failed), isTrue, reason: '$failed');
        expect(gesture.isRetryOffline(failed), isFalse, reason: 'pas une coupure du réseau');
        expect(sent(gesture), hasLength(1), reason: 'le renvoi n\'a pas eu lieu');
        expect(renewals(), 1);
        expect(sessionOf(c), isA<SessionSignedIn>());

        keycloakAnswer = (http.Request request) => _tokens(renewedToken);
        final Object result = await gesture.send(c, key);

        expect(gesture.isDone(result), isTrue);
        final List<http.Request> posts = sent(gesture);
        expect(posts, hasLength(3));
        expect(posts.map((http.Request r) => r.headers['Idempotency-Key']).toSet(), <String?>{key});
        expect(posts.map((http.Request r) => r.body).toSet(), hasLength(1));
        expect(sessionOf(c), isA<SessionSignedIn>());
      });

      test('coupure du réseau pendant le renouvellement : renvoyable sans réseau, session ouverte', () async {
        final ProviderContainer c = await signedIn();
        coreAnswer = (http.Request request) => _problem(401, 'UNAUTHENTICATED');
        keycloakAnswer = (http.Request request) => throw http.ClientException('coupé');

        final Object result = await gesture.send(c, IdempotencyKey.generate());
        await _settle();

        // Le premier envoi a reçu un `401` (rien d'enregistré), le renouvellement a échoué faute
        // de réseau : rien n'est parti, la réponse à une proposition ne dit pas « envoyée ».
        expect(gesture.isRetryNotSent(result), isTrue, reason: '$result');
        expect(sent(gesture), hasLength(1));
        expect(sessionOf(c), isA<SessionSignedIn>());
      });

      test('jeton expiré sur le téléphone, réseau coupé pendant son renouvellement : rien ne part', () async {
        final ProviderContainer c = await signedIn();
        coreServesOnlyRenewed(gesture);
        keycloakAnswer = (http.Request request) => throw http.ClientException('coupé');
        clockNow = start.add(const Duration(minutes: 10));
        final String key = IdempotencyKey.generate();

        final Object result = await gesture.send(c, key);
        await _settle();

        expect(gesture.isRetryNotSent(result), isTrue, reason: '$result');
        expect(sent(gesture), isEmpty, reason: 'la requête n\'est pas partie');
        expect(sessionOf(c), isA<SessionSignedIn>());

        // Le réseau revient : le même geste repart sous la même clé.
        keycloakAnswer = (http.Request request) => _tokens(renewedToken);
        final Object again = await gesture.send(c, key);

        expect(gesture.isDone(again), isTrue);
        expect(sent(gesture).map((http.Request r) => r.headers['Idempotency-Key']).toSet(), <String?>{key});
      });

      test('coupure pendant l\'envoi lui-même (jeton valable) : issue incertaine, jamais « pas partie »', () async {
        final ProviderContainer c = await signedIn();
        coreAnswer = (http.Request request) => throw http.ClientException('coupé');

        final Object result = await gesture.send(c, IdempotencyKey.generate());
        await _settle();

        expect(gesture.isRetryOffline(result), isTrue, reason: '$result');
        if (result is OfferAnswerRetry) expect(result.neverRecorded, isFalse);
        expect(sent(gesture), hasLength(1), reason: 'la requête est partie, le cœur a pu la recevoir');
        expect(renewals(), 0);
        expect(sessionOf(c), isA<SessionSignedIn>());
      });

      for (final (String label, http.Response Function(_Send) answer) in <(String, http.Response Function(_Send))>[
        ('403 FORBIDDEN', (_Send g) => _problem(403, 'FORBIDDEN')),
        ('404 RESOURCE_NOT_FOUND', (_Send g) => _problem(404, 'RESOURCE_NOT_FOUND')),
        ('409 propre au geste', (_Send g) => g.conflict()),
        ('503', (_Send g) => _problem(503, 'SERVICE_UNAVAILABLE')),
        ('coupure du cœur', (_Send g) => throw http.ClientException('coupé')),
      ]) {
        test('$label : comportement inchangé, aucun renouvellement, session ouverte, action en file intacte', () async {
          final ProviderContainer c = await signedIn();
          final String queued = await queueOpenShift(c);
          coreAnswer = (http.Request request) => answer(gesture);

          final Object result = await gesture.send(c, IdempotencyKey.generate());
          await _settle();

          expect(gesture.isDone(result), isFalse);
          expect(sent(gesture), hasLength(1));
          expect(renewals(), 0);
          expect(sessionOf(c), isA<SessionSignedIn>());
          final List<OutboxEntry> kept = await c.read(outboxStoreProvider).all();
          expect(kept.map((OutboxEntry e) => e.idempotencyKey), contains(queued));
          expect(kept.where((OutboxEntry e) => e.isolated), isEmpty);
        });
      }

      for (final (String label, http.Response Function() answer) in <(String, http.Response Function())>[
        ('401 deux fois', () => _problem(401, 'UNAUTHENTICATED')),
        ('403 TABLET_REVOKED', () => _problem(403, 'TABLET_REVOKED')),
      ]) {
        test('$label : l\'action gardée en file n\'est ni supprimée ni envoyée (#687)', () async {
          final ProviderContainer c = await signedIn();
          final String queued = await queueOpenShift(c);
          coreAnswer = (http.Request request) => answer();

          await gesture.send(c, IdempotencyKey.generate());
          await _settle();

          expect(sessionOf(c), isA<SessionExpired>());
          final List<OutboxEntry> kept = await c.read(outboxStoreProvider).all();
          expect(kept.map((OutboxEntry e) => e.idempotencyKey), contains(queued));
          expect(kept.singleWhere((OutboxEntry e) => e.idempotencyKey == queued).isolated, isTrue);
        });
      }

      test('session changée pendant l\'envoi : jamais rejoué sous l\'autre compte, aucun renouvellement', () async {
        final ProviderContainer c = await signedIn();
        coreAnswer = (http.Request request) => _problem(401, 'UNAUTHENTICATED');
        final Completer<void> release = Completer<void>();
        gate = release;
        final Future<Object> pending = gesture.send(c, IdempotencyKey.generate());
        await _settle();
        expect(sent(gesture), hasLength(1), reason: 'l\'envoi est parti et attend la réponse');
        await c.read(sessionControllerProvider.notifier).signOut();
        await signInB(c);
        release.complete();

        final Object result = await pending;
        await _settle();

        expect(gesture.isSessionRefusal(result), isTrue);
        expect(sent(gesture), hasLength(1), reason: 'jamais rejoué sous une autre session');
        expect(renewals(), 0);
        expect((sessionOf(c)! as SessionSignedIn).userId, 'chauffeur-2');
      });
    });
  }

  group('offre : Keycloak en panne, l\'acceptation n\'est pas « en suspens » (rien n\'est parti)', () {
    test('accepter : texte « n\'est pas partie », pas de suspens, pas de rejeu automatique, même clé au renvoi', () async {
      final ProviderContainer c = await signedIn();
      coreAnswer = (http.Request request) {
        if (request.method == 'GET') {
          return request.url.path == ApiOperation.getCurrentDispatchOffer.path
              ? _json(200, offerJson())
              : http.Response('', 204);
        }
        return request.headers['Authorization'] == 'Bearer $renewedToken'
            ? _json(200, rideJson())
            : _problem(401, 'UNAUTHENTICATED');
      };
      keycloakAnswer = (http.Request request) => _json(503, <String, Object?>{'error': 'unavailable'});
      c.read(offerControllerProvider);
      await _settle();
      expect(c.read(offerControllerProvider).phase, OfferPhase.offered);

      await c.read(offerControllerProvider.notifier).accept();
      await _settle();

      final OfferState failed = c.read(offerControllerProvider);
      expect(failed.phase, OfferPhase.offered);
      expect(failed.failure, OfferFailure.serverBusy);
      expect(failed.acceptPending, isFalse);
      expect(failed.offline, isFalse);
      expect(failed.canAccept, isTrue);
      expect(sessionOf(c), isA<SessionSignedIn>());
      final int afterFirst = core.where((http.Request r) => r.method == 'POST').length;
      expect(afterFirst, 1);

      keycloakAnswer = (http.Request request) => _tokens(renewedToken);
      await c.read(offerControllerProvider.notifier).accept();
      await _settle();

      expect(c.read(offerControllerProvider).phase, OfferPhase.accepted);
      final List<http.Request> posts = core.where((http.Request r) => r.method == 'POST').toList();
      expect(posts, hasLength(3));
      expect(posts.map((http.Request r) => r.headers['Idempotency-Key']).toSet(), hasLength(1));
    });
  });

  group('offre : réseau coupé pendant le renouvellement du jeton, l\'acceptation n\'est pas « envoyée » (état « sans réseau »)', () {
    /// Le cœur ne sert que sous le jeton renouvelé ; la proposition se lit sans jeton neuf.
    void coreServesOffer() {
      coreAnswer = (http.Request request) {
        if (request.method == 'GET') {
          return request.url.path == ApiOperation.getCurrentDispatchOffer.path
              ? _json(200, offerJson())
              : http.Response('', 204);
        }
        return request.headers['Authorization'] == 'Bearer $renewedToken'
            ? _json(200, rideJson())
            : _problem(401, 'UNAUTHENTICATED');
      };
    }

    void expectNotSent(OfferState state) {
      expect(state.phase, OfferPhase.offered);
      expect(state.offline, isTrue, reason: 'état validé « sans réseau » (offerOfflineReason)');
      expect(state.acceptPending, isFalse, reason: 'jamais « Réponse envoyée, en attente de confirmation »');
      expect(state.failure, isNull);
      expect(state.canAccept, isFalse);
    }

    for (final bool expired in <bool>[true, false]) {
      test(
        expired
            ? 'jeton expiré : « sans réseau », pas de suspens, bouton de retour avec le réseau, même clé au renvoi'
            : 'renouvellement après un 401 : « sans réseau », pas de suspens, bouton de retour avec le réseau, même clé au renvoi',
        () async {
          final ProviderContainer c = await signedIn();
          coreServesOffer();
          keycloakAnswer = (http.Request request) => throw http.ClientException('coupé');
          c.read(offerControllerProvider);
          await _settle();
          expect(c.read(offerControllerProvider).phase, OfferPhase.offered);
          // Jeton expiré : le renouvellement est tenté avant l'envoi. Sinon le jeton est encore
          // valable pour le téléphone, le cœur répond `401` et le renouvellement échoue ensuite.
          if (expired) clockNow = start.add(const Duration(minutes: 10));

          await c.read(offerControllerProvider.notifier).accept();
          await _settle();

          expectNotSent(c.read(offerControllerProvider));
          expect(sessionOf(c), isA<SessionSignedIn>());
          final int afterFirst = core.where((http.Request r) => r.method == 'POST').length;
          expect(afterFirst, expired ? 0 : 1);

          // Le réseau est de retour (l'état du réseau du téléphone dit « en ligne ») : la minuterie
          // réaligne l'indicateur, le bouton revient sans geste, aucun rejeu automatique n'a eu lieu.
          for (int i = 0; i < 6; i++) {
            c.read(offerControllerProvider.notifier).tick();
            await Future<void>.delayed(const Duration(milliseconds: 20));
          }
          expect(c.read(offerControllerProvider).offline, isFalse);
          expect(c.read(offerControllerProvider).canAccept, isTrue);
          expect(core.where((http.Request r) => r.method == 'POST').length, afterFirst);

          keycloakAnswer = (http.Request request) => _tokens(renewedToken);
          await c.read(offerControllerProvider.notifier).accept();
          await _settle();

          expect(c.read(offerControllerProvider).phase, OfferPhase.accepted);
          final List<http.Request> posts = core.where((http.Request r) => r.method == 'POST').toList();
          expect(posts.map((http.Request r) => r.headers['Idempotency-Key']).toSet(), hasLength(1));
        },
      );
    }
  });

  group('réponse tardive d\'une session précédente (A terminée, B connecté), contrôleurs réels', () {
    /// A reçoit [lateForA] à son envoi, B reçoit « 204 » ; la proposition se lit pour tous.
    void answers(http.Response lateForA) {
      coreAnswer = (http.Request request) {
        if (request.method == 'GET') {
          return request.url.path == ApiOperation.getCurrentDispatchOffer.path
              ? _json(200, offerJson())
              : http.Response('', 204);
        }
        return request.headers['Authorization'] == 'Bearer $tokenA' ? lateForA : http.Response('', 204);
      };
    }

    /// Envoi de A retenu, A terminé, B connecté. Rend après la réponse tardive de A.
    Future<void> lateAnswer(
      ProviderContainer c, {
      required Future<void> Function() startA,
      required void Function() readB,
      required bool bReadsFirst,
    }) async {
      final Completer<void> release = Completer<void>();
      gate = release;
      unawaited(startA());
      await _settle();
      expect(core.where((http.Request r) => r.method == 'POST'), hasLength(1), reason: 'l\'envoi de A attend');
      await c.read(sessionControllerProvider.notifier).signOut();
      await signInB(c);
      if (bReadsFirst) {
        readB();
        await _settle();
      }
      release.complete();
      await _settle();
      if (!bReadsFirst) {
        readB();
        await _settle();
      }
      expect(core.where((http.Request r) => r.method == 'POST'), hasLength(1), reason: 'jamais rejoué');
      expect(renewals(), 0);
      expect((sessionOf(c)! as SessionSignedIn).userId, 'chauffeur-2');
    }

    for (final bool bReadsFirst in <bool>[true, false]) {
      final String when = bReadsFirst ? 'B déjà à l\'écran' : 'B arrive après';
      for (final bool late401 in <bool>[false, true]) {
        final String what = late401 ? '401' : 'succès';

        test('annulation : $what tardif de A, $when : rien n\'est montré à B', () async {
          final ProviderContainer c = await signedIn();
          answers(late401 ? _problem(401, 'UNAUTHENTICATED') : _json(200, <String, Object?>{}));
          final CancelController cancel = c.read(cancelControllerProvider.notifier)
            ..open(demoRide())
            ..setReason('Passager absent');
          await _settle();

          await lateAnswer(
            c,
            startA: cancel.confirm,
            readB: () => c.read(cancelControllerProvider),
            bReadsFirst: bReadsFirst,
          );

          final CancelState after = c.read(cancelControllerProvider);
          expect(after.rideId, isNull);
          expect(after.phase, CancelPhase.editing);
          expect(after.failure, isNull);
          expect(after.reason, isEmpty);
        });

        test('signalement : $what tardif de A, $when : rien n\'est montré à B', () async {
          final ProviderContainer c = await signedIn();
          answers(late401 ? _problem(401, 'UNAUTHENTICATED') : _json(201, <String, Object?>{}));
          final ReportController report = c.read(reportControllerProvider.notifier)
            ..open(rideId: demoRideId, origin: ReportOrigin.paid)
            ..setText('Il a refusé de payer');
          await _settle();

          await lateAnswer(
            c,
            startA: report.send,
            readB: () => c.read(reportControllerProvider),
            bReadsFirst: bReadsFirst,
          );

          final ReportState after = c.read(reportControllerProvider);
          expect(after.rideId, isNull);
          expect(after.phase, ReportPhase.editing);
          expect(after.failure, isNull);
          expect(after.text, isEmpty);
          expect(c.read(reportedRidesProvider), isEmpty);
        });

        test('acceptation : $what tardif de A, $when : la course de A n\'est pas ouverte pour B', () async {
          final ProviderContainer c = await signedIn();
          answers(late401 ? _problem(401, 'UNAUTHENTICATED') : _json(200, rideJson()));
          c.read(offerControllerProvider);
          await _settle();
          expect(c.read(offerControllerProvider).phase, OfferPhase.offered);

          await lateAnswer(
            c,
            startA: c.read(offerControllerProvider.notifier).accept,
            readB: () => c.read(offerControllerProvider),
            bReadsFirst: bReadsFirst,
          );

          final OfferState after = c.read(offerControllerProvider);
          expect(after.phase, isNot(OfferPhase.accepted));
          expect(after.rideId, isNull);
          expect(after.acceptPending, isFalse);
          expect(after.failure, isNull);
        });
      }
    }
  });
}
