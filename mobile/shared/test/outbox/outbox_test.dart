import 'package:drift/drift.dart' show Value;
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_test/flutter_test.dart';

import 'outbox_harness.dart';

void main() {
  late OutboxHarness h;

  setUp(() => h = OutboxHarness());
  tearDown(() => h.dispose());

  Future<List<OutboxEntry>> rows() => h.store.all();

  group('enregistrement et renvoi', () {
    test('action enregistrée avec sa clé avant l’envoi, renvoyée avec la même clé après une coupure', () async {
      final EnqueueResult first = await h.repository.enqueue(
        operation: collectPayment,
        body: <String, Object?>{'amountXof': 500},
      );
      expect(first, isA<Queued>());
      final List<OutboxEntry> stored = await rows();
      expect(stored, hasLength(1));
      // L'action gardée rend sa clé : son résultat tardif se reconnaît sur `outcomes`.
      expect((first as Queued).idempotencyKey, stored.single.idempotencyKey);
      expect(IdempotencyKey.isValid(stored.single.idempotencyKey), isTrue);
      expect(stored.single.userId, 'chauffeur-a');
      expect(h.requests.single.key, stored.single.idempotencyKey);

      h.online();
      h.now = h.now.add(const Duration(minutes: 5));
      final List<OutboxOutcome> outcomes = await h.repository.process();

      expect(h.requests, hasLength(2));
      expect(h.requests.last.key, stored.single.idempotencyKey);
      expect(h.requests.last.body, <String, Object?>{'amountXof': 500});
      expect(outcomes.single.idempotencyKey, stored.single.idempotencyKey);
      expect(outcomes.single.result, isA<Sent>());
      expect(await rows(), isEmpty);
    });

    test('envoi réussi du premier coup : Sent, rien ne reste en base', () async {
      h.online();
      final EnqueueResult result = await h.repository.enqueue(operation: collectPayment, body: <String, Object?>{});
      expect(result, isA<Sent>());
      expect(await rows(), isEmpty);
    });

    test('réponse Idempotent-Replayed : succès, action supprimée', () async {
      h.online(() => ok(200, <String, String>{'idempotent-replayed': 'true'}));
      final EnqueueResult result = await h.repository.enqueue(operation: collectPayment, body: <String, Object?>{});
      expect(result, isA<Sent>());
      expect((result as Sent).response.replayed, isTrue);
      expect(await rows(), isEmpty);
    });

    test('409 IDEMPOTENCY_REQUEST_IN_PROGRESS : gardée, renvoyée après Retry-After avec la même clé', () async {
      h.reply = (SeenRequest _) => problem(409, 'IDEMPOTENCY_REQUEST_IN_PROGRESS', headers: <String, String>{'retry-after': '20'});
      expect(await h.repository.enqueue(operation: collectPayment, body: <String, Object?>{}), isA<Queued>());
      final String key = (await rows()).single.idempotencyKey;
      expect((await rows()).single.lastErrorCode, 'IDEMPOTENCY_REQUEST_IN_PROGRESS');

      h.online();
      h.now = h.now.add(const Duration(seconds: 10));
      expect(await h.repository.process(), isEmpty, reason: 'Retry-After pas encore écoulé');
      expect(h.requests, hasLength(1));

      h.now = h.now.add(const Duration(seconds: 11));
      final List<OutboxOutcome> outcomes = await h.repository.process();
      expect(outcomes.single.result, isA<Sent>());
      expect(h.requests.last.key, key);
    });

    test('422 IDEMPOTENCY_KEY_REUSED : refus définitif, action supprimée', () async {
      h.reply = (SeenRequest _) => problem(422, 'IDEMPOTENCY_KEY_REUSED');
      final EnqueueResult result = await h.repository.enqueue(operation: collectPayment, body: <String, Object?>{});
      expect(result, isA<Rejected>());
      expect((result as Rejected).problem.code, 'IDEMPOTENCY_KEY_REUSED');
      expect(await rows(), isEmpty);
      expect(h.requests, hasLength(1), reason: 'jamais renvoyée');
    });

    test('4xx définitive (404) : supprimée aussitôt, résultat publié sur le flux', () async {
      final List<OutboxOutcome> published = <OutboxOutcome>[];
      final sub = h.repository.outcomes.listen(published.add);
      addTearDown(sub.cancel);
      h.reply = (SeenRequest _) => problem(404, 'RESOURCE_NOT_FOUND');
      await h.repository.enqueue(operation: collectPayment, body: <String, Object?>{});
      await Future<void>.delayed(Duration.zero);
      expect(await rows(), isEmpty);
      expect(published.single.result, isA<Rejected>());
    });

    test('5xx : gardée, attente croissante, retour du réseau sans attendre (force)', () async {
      h.reply = (SeenRequest _) => problem(503, 'SERVICE_UNAVAILABLE');
      await h.repository.enqueue(operation: collectPayment, body: <String, Object?>{});
      expect((await rows()).single.attempts, 1);

      h.now = h.now.add(const Duration(seconds: 5));
      await h.repository.process();
      expect(h.requests, hasLength(1), reason: 'attente de 10 s non écoulée');

      h.now = h.now.add(const Duration(seconds: 6));
      await h.repository.process();
      expect(h.requests, hasLength(2));
      expect((await rows()).single.attempts, 2);

      // Deuxième échec : attente doublée (20 s). À +15 s, rien ; avec force, envoi.
      h.now = h.now.add(const Duration(seconds: 15));
      await h.repository.process();
      expect(h.requests, hasLength(2));
      h.online();
      final List<OutboxOutcome> outcomes = await h.repository.process(force: true);
      expect(outcomes.single.result, isA<Sent>());
    });

    test('panne passagère du renouvellement du jeton pendant enqueue : Queued, une seule action, attente enregistrée', () async {
      h.users.refreshUnavailable = true;
      final EnqueueResult result = await h.repository.enqueue(operation: collectPayment, body: <String, Object?>{});

      expect(result, isA<Queued>());
      final List<OutboxEntry> stored = await rows();
      expect(stored, hasLength(1));
      expect(stored.single.attempts, 1);
      expect(stored.single.lastErrorCode, 'TOKEN_REFRESH_UNAVAILABLE');
      expect(h.requests, isEmpty, reason: 'rien n’est parti sans jeton');
      expect(h.processor.isPaused, isFalse, reason: 'ce n’est pas une session expirée');

      // Attente croissante : rien avant 10 s, puis envoi avec la même clé.
      final String key = stored.single.idempotencyKey;
      h.now = h.now.add(const Duration(seconds: 5));
      await h.repository.process();
      expect(h.requests, isEmpty);
      h.users.refreshUnavailable = false;
      h.online();
      h.now = h.now.add(const Duration(seconds: 6));
      final List<OutboxOutcome> outcomes = await h.repository.process();
      expect(outcomes.single.idempotencyKey, key);
      expect(outcomes.single.result, isA<Sent>());
      expect(h.requests.single.key, key);
      expect(await rows(), isEmpty);
    });

    test('panne passagère du renouvellement pendant un renvoi : action gardée, même clé, attente doublée', () async {
      await h.repository.enqueue(operation: collectPayment, body: <String, Object?>{});
      final String key = (await rows()).single.idempotencyKey;

      h.users.refreshUnavailable = true;
      h.now = h.now.add(const Duration(seconds: 11));
      expect(await h.repository.process(), isEmpty);
      final List<OutboxEntry> stored = await rows();
      expect(stored, hasLength(1));
      expect(stored.single.idempotencyKey, key);
      expect(stored.single.attempts, 2);
      expect(stored.single.lastErrorCode, 'TOKEN_REFRESH_UNAVAILABLE');

      // Seconde attente : 20 s. À +15 s, pas de nouvelle tentative.
      h.now = h.now.add(const Duration(seconds: 15));
      await h.repository.process();
      expect((await rows()).single.attempts, 2);

      h.users.refreshUnavailable = false;
      h.online();
      final List<OutboxOutcome> outcomes = await h.repository.process(force: true);
      expect(outcomes.single.idempotencyKey, key);
      expect(outcomes.single.result, isA<Sent>());
    });

    test('401 : pause, action gardée, envoi repris après resume', () async {
      h.reply = (SeenRequest _) => problem(401, 'UNAUTHENTICATED');
      await h.repository.enqueue(operation: collectPayment, body: <String, Object?>{});
      expect(h.processor.isPaused, isTrue);
      expect(await rows(), hasLength(1));

      h.online();
      expect(await h.repository.process(force: true), isEmpty);
      expect(h.requests, hasLength(1), reason: 'en pause : rien n’est envoyé');

      h.processor.resume();
      expect((await h.repository.process(force: true)).single.result, isA<Sent>());
    });

    test('401 tardif d’un compte remplacé : la file du nouveau compte n’est pas mise en pause', () async {
      await h.repository.enqueue(operation: collectPayment, body: <String, Object?>{});
      h.requests.clear();
      h.reply = (SeenRequest _) {
        h.users.userId = 'chauffeur-b';
        return problem(401, 'UNAUTHENTICATED');
      };
      await h.repository.process(force: true);
      expect(h.processor.isPaused, isFalse);

      h.online();
      expect((await h.repository.enqueue(operation: collectPayment, body: <String, Object?>{})), isA<Sent>());
    });

    test('ordre conservé : une fermeture de service reste derrière les encaissements', () async {
      await h.repository.enqueue(operation: collectPayment, body: <String, Object?>{'n': 1});
      await h.repository.enqueue(operation: collectPayment, body: <String, Object?>{'n': 2});
      await h.repository.enqueue(operation: closeShift, body: <String, Object?>{});
      expect(h.requests, hasLength(1), reason: 'la première action en attente retient les suivantes');

      h.requests.clear();
      h.online();
      h.now = h.now.add(const Duration(minutes: 5));
      await h.repository.process();

      expect(h.requests.map((SeenRequest r) => r.path), <String>[
        '/api/v1/test/encaissements',
        '/api/v1/test/encaissements',
        '/api/v1/test/service/fermeture',
      ]);
      expect((h.requests[0].body! as Map<String, Object?>)['n'], 1);
      expect((h.requests[1].body! as Map<String, Object?>)['n'], 2);
      expect(await rows(), isEmpty);
    });

    test('une action refusée ne retient pas les suivantes', () async {
      h.reply = (SeenRequest r) => (r.body is Map && (r.body! as Map<String, Object?>)['n'] == 1)
          ? problem(422, 'VALIDATION_FAILED')
          : ok();
      await h.repository.enqueue(operation: collectPayment, body: <String, Object?>{'n': 1});
      await h.repository.enqueue(operation: collectPayment, body: <String, Object?>{'n': 2});
      expect(await rows(), isEmpty);
      expect(h.requests, hasLength(2));
    });
  });

  group('compte et résultat', () {
    test('le compte change pendant l’envoi : rien ne part, l’action reste intacte, aucune tentative comptée', () async {
      await h.repository.enqueue(operation: collectPayment, body: <String, Object?>{});
      final OutboxEntry before = (await rows()).single;
      h.requests.clear();
      h.online();
      h.now = h.now.add(const Duration(minutes: 5));
      h.users.switchOnSend = 'chauffeur-b';
      final List<OutboxOutcome> outcomes = await h.repository.process(force: true);

      expect(outcomes, isEmpty);
      expect(h.requests, isEmpty, reason: 'aucune requête sous le jeton du nouveau compte');
      final OutboxEntry after = (await rows()).single;
      expect(after.idempotencyKey, before.idempotencyKey);
      expect(after.userId, 'chauffeur-a');
      expect(after.attempts, before.attempts);
    });

    test('deux enregistrements concurrents : chacun reçoit le résultat de sa propre action', () async {
      h.online();
      final List<EnqueueResult> results = await Future.wait(<Future<EnqueueResult>>[
        h.repository.enqueue(operation: collectPayment, body: <String, Object?>{'n': 1}),
        h.repository.enqueue(operation: collectPayment, body: <String, Object?>{'n': 2}),
      ]);
      expect(results, everyElement(isA<Sent>()));
      expect(await rows(), isEmpty);
    });

    test('un refus définitif est rendu à l’appelant même traité par le cycle d’un autre', () async {
      h.reply = (SeenRequest _) => problem(422, 'VALIDATION_FAILED');
      final List<EnqueueResult> results = await Future.wait(<Future<EnqueueResult>>[
        h.repository.enqueue(operation: collectPayment, body: <String, Object?>{'n': 1}),
        h.repository.enqueue(operation: collectPayment, body: <String, Object?>{'n': 2}),
      ]);
      expect(results, everyElement(isA<Rejected>()));
    });
  });

  group('action en attente de l’utilisateur courant', () {
    test('rend la clé de la plus ancienne action en attente de l’opération', () async {
      final EnqueueResult first = await h.repository.enqueue(operation: closeShift, body: <String, Object?>{});
      await h.repository.enqueue(operation: closeShift, body: <String, Object?>{});
      await h.repository.enqueue(operation: collectPayment, body: <String, Object?>{});

      expect(await h.repository.pendingKeyFor(closeShift), (first as Queued).idempotencyKey);
      expect(await h.repository.pendingKeyFor(collectPayment), isNotNull);
    });

    test('chemin à paramètre : la clé est celle de l’action du même chemin réel', () async {
      final EnqueueResult first = await h.repository.enqueue(
        operation: ApiOperation.closeShift,
        path: '/api/v1/driver/shifts/s-1/close',
        body: <String, Object?>{},
      );

      expect(
        await h.repository.pendingKeyFor(ApiOperation.closeShift, path: '/api/v1/driver/shifts/s-1/close'),
        (first as Queued).idempotencyKey,
      );
      expect(
        await h.repository.pendingKeyFor(ApiOperation.closeShift, path: '/api/v1/driver/shifts/s-2/close'),
        isNull,
      );
      expect(await h.repository.pendingKeyFor(ApiOperation.closeShift), isNull);
    });

    test('declareWaveQrPayment : la clé est celle de la course du chemin concret', () async {
      const String path1 = '/api/v1/rides/r-1/payments/wave-qr';
      final EnqueueResult first = await h.repository.enqueue(
        operation: ApiOperation.declareWaveQrPayment,
        path: path1,
        body: <String, Object?>{'amountXof': 500, 'occurredAt': '2026-12-05T10:25:00.000Z'},
      );

      expect(
        await h.repository.pendingKeyFor(ApiOperation.declareWaveQrPayment, path: path1),
        (first as Queued).idempotencyKey,
      );
      expect(
        await h.repository.pendingKeyFor(
          ApiOperation.declareWaveQrPayment,
          path: '/api/v1/rides/r-2/payments/wave-qr',
        ),
        isNull,
      );
    });

    test('pendingKeyForBody : la clé est celle de l’action dont le corps correspond, sur un même chemin', () async {
      final EnqueueResult first = await h.repository.enqueue(
        operation: ApiOperation.recordCashPayment,
        body: <String, Object?>{'rideId': 'r-1', 'amountXof': 500},
      );
      final EnqueueResult second = await h.repository.enqueue(
        operation: ApiOperation.recordCashPayment,
        body: <String, Object?>{'rideId': 'r-2', 'amountXof': 700},
      );
      bool forRide(Object? body, String id) => body is Map<String, Object?> && body['rideId'] == id;

      expect(
        await h.repository.pendingKeyForBody(
          ApiOperation.recordCashPayment,
          bodyMatches: (Object? body) => forRide(body, 'r-1'),
        ),
        (first as Queued).idempotencyKey,
      );
      expect(
        await h.repository.pendingKeyForBody(
          ApiOperation.recordCashPayment,
          bodyMatches: (Object? body) => forRide(body, 'r-2'),
        ),
        (second as Queued).idempotencyKey,
      );
      expect(
        await h.repository.pendingKeyForBody(
          ApiOperation.recordCashPayment,
          bodyMatches: (Object? body) => forRide(body, 'r-3'),
        ),
        isNull,
      );
      // Une autre opération n'est jamais rendue, même si son corps correspond.
      expect(
        await h.repository.pendingKeyForBody(closeShift, bodyMatches: (Object? _) => true),
        isNull,
      );
    });

    test('pendingKeyForBody : jamais l’action d’un autre compte, ni une action isolée, ni un corps illisible', () async {
      Future<String?> ask() => h.repository.pendingKeyForBody(
        ApiOperation.recordCashPayment,
        bodyMatches: (Object? body) => body is Map<String, Object?> && body['rideId'] == 'r-1',
      );

      await h.store.insert(
        OutboxActionsCompanion.insert(
          idempotencyKey: 'k-illisible',
          userId: 'chauffeur-a',
          method: ApiOperation.recordCashPayment.method,
          path: ApiOperation.recordCashPayment.path,
          body: const Value<String?>('pas du json{'),
          createdAt: h.now,
        ),
      );
      expect(await ask(), isNull, reason: 'corps illisible ignoré');

      final EnqueueResult queued = await h.repository.enqueue(
        operation: ApiOperation.recordCashPayment,
        body: <String, Object?>{'rideId': 'r-1', 'amountXof': 500},
      );
      expect(await ask(), (queued as Queued).idempotencyKey);

      h.users.userId = 'chauffeur-b';
      expect(await ask(), isNull, reason: 'action d’un autre compte');

      h.users.userId = 'chauffeur-a';
      expect(await ask(), queued.idempotencyKey);
      await h.repository.onSessionExpired('chauffeur-a');
      expect(await ask(), isNull, reason: 'action isolée');
    });

    test('pendingPathFor : chemin réel de la plus ancienne action qui correspond', () async {
      await h.repository.enqueue(
        operation: ApiOperation.closeShift,
        path: '/api/v1/driver/shifts/s-1/close',
        body: <String, Object?>{},
      );
      await h.repository.enqueue(
        operation: ApiOperation.closeShift,
        path: '/api/v1/driver/shifts/s-2/close',
        body: <String, Object?>{},
      );

      expect(
        await h.repository.pendingPathFor(ApiOperation.closeShift, matches: (String p) => p.endsWith('/close')),
        '/api/v1/driver/shifts/s-1/close',
      );
      expect(
        await h.repository.pendingPathFor(ApiOperation.closeShift, matches: (String p) => p.contains('s-2')),
        '/api/v1/driver/shifts/s-2/close',
      );
      expect(
        await h.repository.pendingPathFor(ApiOperation.closeShift, matches: (String p) => p.contains('s-3')),
        isNull,
      );

      h.users.userId = 'chauffeur-b';
      expect(
        await h.repository.pendingPathFor(ApiOperation.closeShift, matches: (String p) => true),
        isNull,
        reason: 'l’action d’un autre compte n’est jamais rendue',
      );
      h.users.userId = null;
      expect(await h.repository.pendingPathFor(ApiOperation.closeShift, matches: (String p) => true), isNull);
    });

    test('aucune action de cette opération : null', () async {
      await h.repository.enqueue(operation: collectPayment, body: <String, Object?>{});

      expect(await h.repository.pendingKeyFor(closeShift), isNull);
    });

    test('action envoyée et supprimée : null', () async {
      h.online();
      await h.repository.enqueue(operation: closeShift, body: <String, Object?>{});

      expect(await h.repository.pendingKeyFor(closeShift), isNull);
    });

    test('l’action d’un autre compte n’est jamais rendue', () async {
      await h.repository.enqueue(operation: closeShift, body: <String, Object?>{});

      h.users.userId = 'chauffeur-b';
      expect(await h.repository.pendingKeyFor(closeShift), isNull);

      h.users.userId = 'chauffeur-a';
      expect(await h.repository.pendingKeyFor(closeShift), isNotNull);
    });

    test('sans session : null', () async {
      await h.repository.enqueue(operation: closeShift, body: <String, Object?>{});

      h.users.userId = null;
      expect(await h.repository.pendingKeyFor(closeShift), isNull);
    });

    test('action isolée (session expirée) : null', () async {
      await h.repository.enqueue(operation: closeShift, body: <String, Object?>{});
      await h.repository.onSessionExpired('chauffeur-a');

      expect(await h.repository.pendingKeyFor(closeShift), isNull);
    });
  });

  group('action en attente à chemin concret', () {
    const String pathA = '/api/v1/rides/ride-a/arrive';
    const String pathB = '/api/v1/rides/ride-b/arrive';

    test('retrouve l’action de CE chemin exact, jamais celle d’une autre course', () async {
      final EnqueueResult a = await h.repository.enqueue(
        operation: ApiOperation.markRideArrived,
        path: pathA,
        body: <String, Object?>{},
      );
      final EnqueueResult b = await h.repository.enqueue(
        operation: ApiOperation.markRideArrived,
        path: pathB,
        body: <String, Object?>{},
      );

      expect(
        await h.repository.pendingKeyFor(ApiOperation.markRideArrived, path: pathA),
        (a as Queued).idempotencyKey,
      );
      expect(
        await h.repository.pendingKeyFor(ApiOperation.markRideArrived, path: pathB),
        (b as Queued).idempotencyKey,
      );
      expect(
        await h.repository.pendingKeyFor(ApiOperation.markRideArrived, path: '/api/v1/rides/ride-c/arrive'),
        isNull,
      );
    });

    test('le chemin du contrat seul ne trouve pas une action à chemin concret', () async {
      await h.repository.enqueue(
        operation: ApiOperation.markRideArrived,
        path: pathA,
        body: <String, Object?>{},
      );

      expect(await h.repository.pendingKeyFor(ApiOperation.markRideArrived), isNull);
    });

    test('la méthode compte, et une autre opération du même chemin n’est pas confondue', () async {
      await h.repository.enqueue(
        operation: ApiOperation.markRideArrived,
        path: pathA,
        body: <String, Object?>{},
      );

      expect(
        await h.repository.pendingKeyFor(ApiOperation.startRide, path: '/api/v1/rides/ride-a/start'),
        isNull,
      );
    });

    test('action envoyée, autre compte, sans session ou isolée : null', () async {
      await h.repository.enqueue(
        operation: ApiOperation.markRideArrived,
        path: pathA,
        body: <String, Object?>{},
      );

      h.users.userId = 'chauffeur-b';
      expect(await h.repository.pendingKeyFor(ApiOperation.markRideArrived, path: pathA), isNull);
      h.users.userId = null;
      expect(await h.repository.pendingKeyFor(ApiOperation.markRideArrived, path: pathA), isNull);
      h.users.userId = 'chauffeur-a';
      expect(await h.repository.pendingKeyFor(ApiOperation.markRideArrived, path: pathA), isNotNull);

      await h.repository.onSessionExpired('chauffeur-a');
      expect(await h.repository.pendingKeyFor(ApiOperation.markRideArrived, path: pathA), isNull);
    });

    test('action déjà envoyée : null', () async {
      h.online();
      await h.repository.enqueue(
        operation: ApiOperation.markRideArrived,
        path: pathA,
        body: <String, Object?>{},
      );

      expect(await h.repository.pendingKeyFor(ApiOperation.markRideArrived, path: pathA), isNull);
    });
  });

  group('âge maximal', () {
    test('une action de plus de 72 heures est purgée sans être envoyée', () async {
      await h.repository.enqueue(operation: collectPayment, body: <String, Object?>{});
      h.requests.clear();
      h.online();

      h.now = h.now.add(const Duration(hours: 72, seconds: 1));
      final List<OutboxOutcome> outcomes = await h.repository.process();

      expect(outcomes, isEmpty);
      expect(h.requests, isEmpty);
      expect(await rows(), isEmpty);
    });

    test('une action devenue trop ancienne pendant le cycle est supprimée, jamais envoyée', () async {
      await h.repository.enqueue(operation: collectPayment, body: <String, Object?>{'n': 1});
      await h.repository.enqueue(operation: collectPayment, body: <String, Object?>{'n': 2});
      h.requests.clear();
      // Juste avant l'échéance ; l'envoi de la première fait dépasser celle de la seconde.
      h.now = h.now.add(const Duration(hours: 71, minutes: 59));
      h.reply = (SeenRequest _) {
        h.now = h.now.add(const Duration(minutes: 2));
        return ok();
      };
      final List<OutboxOutcome> outcomes = await h.repository.process(force: true);

      expect(outcomes, hasLength(1));
      expect(h.requests, hasLength(1));
      expect(await rows(), isEmpty);
    });

    test('une action de moins de 72 heures est encore envoyée', () async {
      await h.repository.enqueue(operation: collectPayment, body: <String, Object?>{});
      h.online();
      h.now = h.now.add(const Duration(hours: 71));
      expect((await h.repository.process(force: true)).single.result, isA<Sent>());
    });

    test('le délai de 72 heures est un paramètre', () {
      expect(const OutboxConfig(
        baseBackoff: Duration.zero, maxBackoff: Duration.zero,
        defaultRetryAfter: Duration.zero, cycleInterval: Duration.zero,
      ).maxAge, const Duration(hours: 72));
    });
  });

  group('lien à l’utilisateur', () {
    test('changement d’utilisateur : la file du compte précédent est purgée', () async {
      await h.repository.enqueue(operation: collectPayment, body: <String, Object?>{});
      await h.repository.onUserChanged('chauffeur-b');
      h.users.userId = 'chauffeur-b';
      h.requests.clear();
      h.online();

      expect(await rows(), isEmpty);
      expect(await h.repository.process(force: true), isEmpty);
      expect(h.requests, isEmpty);
    });

    test('déconnexion volontaire : la file est purgée', () async {
      await h.repository.enqueue(operation: collectPayment, body: <String, Object?>{});
      await h.repository.onUserChanged(null);
      expect(await rows(), isEmpty);
    });

    test('aucune action n’est renvoyée sous le jeton d’un autre compte', () async {
      await h.repository.enqueue(operation: collectPayment, body: <String, Object?>{});
      h.requests.clear();
      h.users.userId = 'chauffeur-b'; // changement de compte sans notification
      h.online();

      expect(await h.repository.process(force: true), isEmpty);
      expect(h.requests, isEmpty);
    });

    test('une nouvelle action purge d’abord la file d’un autre compte', () async {
      await h.repository.enqueue(operation: collectPayment, body: <String, Object?>{'n': 'a'});
      h.users.userId = 'chauffeur-b';
      await h.repository.enqueue(operation: collectPayment, body: <String, Object?>{'n': 'b'});
      expect((await rows()).map((OutboxEntry e) => e.userId), <String>['chauffeur-b']);
    });

    test('toute action envoyée porte le jeton de son auteur', () async {
      h.online();
      await h.repository.enqueue(operation: collectPayment, body: <String, Object?>{});
      expect(h.requests.single.authorization, 'Bearer jeton-de-chauffeur-a');
    });
  });

  group('session expirée (ADR 0014, arbitrage 3)', () {
    test('expiration pendant un enregistrement : l’action est isolée, jamais ajoutée après le nettoyage', () async {
      final Future<EnqueueResult> pending = h.repository.enqueue(operation: collectPayment, body: <String, Object?>{});
      await h.repository.onSessionExpired('chauffeur-a');
      await pending;

      final List<OutboxEntry> stored = await rows();
      expect(stored, hasLength(1));
      expect(stored.single.isolated, isTrue, reason: 'conservée pour son auteur, non envoyée sous un autre compte');
      h.users.userId = 'chauffeur-b';
      await h.repository.onUserChanged('chauffeur-b');
      expect(await rows(), hasLength(1), reason: 'isolée : la connexion de B ne la purge pas');
    });

    test('expiration sans compte connu pendant un premier enregistrement : l’action est isolée aussi', () async {
      final Future<EnqueueResult> pending = h.repository.enqueue(operation: collectPayment, body: <String, Object?>{});
      await h.repository.onCurrentSessionExpired();
      await pending;

      expect((await rows()).single.isolated, isTrue);
      h.users.userId = 'chauffeur-b';
      await h.repository.onUserChanged(null);
      expect(await rows(), hasLength(1), reason: 'la connexion de B ne la purge pas');
    });

    test('expiration sans compte connu : actions gardées à l’écart, puis envoyées à leur auteur', () async {
      await h.repository.enqueue(operation: collectPayment, body: <String, Object?>{});
      await h.repository.onCurrentSessionExpired();
      expect((await rows()).single.isolated, isTrue);

      h.online();
      await h.repository.onUserChanged('chauffeur-a');
      expect(await h.repository.process(force: true), hasLength(1));
      expect(await rows(), isEmpty);
    });

    test('enregistrement après l’expiration de la session : refusé', () async {
      await h.repository.onSessionExpired('chauffeur-a');
      await expectLater(
        h.repository.enqueue(operation: collectPayment, body: <String, Object?>{}),
        throwsA(isA<OutboxRefusedException>()),
      );
      expect(await rows(), isEmpty);
    });

    Future<void> twoPaymentsQueuedThenExpired() async {
      await h.repository.enqueue(operation: collectPayment, body: <String, Object?>{'n': 1});
      await h.repository.enqueue(operation: collectPayment, body: <String, Object?>{'n': 2});
      await h.repository.onSessionExpired('chauffeur-a');
      h.users.userId = null;
      h.requests.clear();
      h.online();
    }

    test('actions conservées sans envoi, puis envoyées à la reconnexion du même chauffeur', () async {
      await twoPaymentsQueuedThenExpired();
      expect(await rows(), hasLength(2), reason: 'aucune purge');
      expect(await h.repository.process(force: true), isEmpty);
      expect(h.requests, isEmpty);
      expect(await h.repository.pendingCount(), 0, reason: 'isolées : non affichées');

      h.users.userId = 'chauffeur-a';
      await h.repository.onUserChanged('chauffeur-a');
      h.now = h.now.add(const Duration(minutes: 5));
      final List<OutboxOutcome> outcomes = await h.repository.process(force: true);

      expect(outcomes, hasLength(2));
      expect(h.requests.map((SeenRequest r) => (r.body! as Map<String, Object?>)['n']), <Object?>[1, 2]);
      expect(h.requests.every((SeenRequest r) => r.authorization == 'Bearer jeton-de-chauffeur-a'), isTrue);
      expect(await rows(), isEmpty);
    });

    test('un autre chauffeur se connecte : actions isolées, jamais envoyées sous son jeton ni affichées', () async {
      await twoPaymentsQueuedThenExpired();
      h.users.userId = 'chauffeur-b';
      await h.repository.onUserChanged('chauffeur-b');

      expect(await rows(), hasLength(2), reason: 'onUserChanged ne purge jamais des actions isolées');
      expect(await h.repository.process(force: true), isEmpty);
      expect(h.requests, isEmpty);
      expect(await h.repository.pendingCount(), 0);

      // Le chauffeur B travaille, puis se déconnecte : seule sa file est purgée.
      h.online();
      await h.repository.enqueue(operation: collectPayment, body: <String, Object?>{'n': 'b'});
      expect(h.requests.single.authorization, 'Bearer jeton-de-chauffeur-b');
      await h.repository.onUserChanged(null);
      h.users.userId = null;
      expect(await rows(), hasLength(2));

      // Retour de leur auteur : envoyées sous son jeton.
      h.requests.clear();
      h.users.userId = 'chauffeur-a';
      await h.repository.onUserChanged('chauffeur-a');
      final List<OutboxOutcome> outcomes = await h.repository.process(force: true);
      expect(outcomes, hasLength(2));
      expect(h.requests.every((SeenRequest r) => r.authorization == 'Bearer jeton-de-chauffeur-a'), isTrue);
    });

    test('les actions isolées sont purgées à l’échéance des 72 heures', () async {
      await twoPaymentsQueuedThenExpired();
      h.now = h.now.add(const Duration(hours: 72, seconds: 1));
      h.users.userId = 'chauffeur-a';
      await h.repository.onUserChanged('chauffeur-a');
      await h.repository.process(force: true);

      expect(h.requests, isEmpty);
      expect(await rows(), isEmpty);
    });
  });

  group('suppression du compte : jamais en file', () {
    test('requestMyAccountDeletion est refusée, même par son chemin ; rien n’est écrit', () async {
      await expectLater(
        h.repository.enqueue(operation: ApiOperation.requestMyAccountDeletion),
        throwsA(isA<OutboxRefusedException>()),
      );
      await expectLater(
        h.repository.enqueue(operation: collectPayment, path: '/api/v1/me/deletion-request'),
        throwsA(isA<OutboxRefusedException>()),
      );
      expect(await rows(), isEmpty);
      expect(h.requests, isEmpty);
    });

    test('purgeUser efface les actions du compte, isolées comprises, sans rien envoyer', () async {
      await h.repository.enqueue(operation: collectPayment, body: <String, Object?>{});
      await h.repository.onSessionExpired('chauffeur-a');
      h.requests.clear();
      h.online();

      await h.repository.purgeUser('chauffeur-b');
      expect(await rows(), hasLength(1));
      await h.repository.purgeUser('chauffeur-a');
      await h.repository.process(force: true);

      expect(await rows(), isEmpty);
      expect(h.requests, isEmpty);
    });
  });

  group('authentification : jamais en file', () {
    test('requestOtp et verifyOtp sont refusés, même en cas de coupure ; rien n’est écrit', () async {
      for (final ApiOperation operation in <ApiOperation>[requestOtpOperation, verifyOtpOperation]) {
        await expectLater(
          h.repository.enqueue(operation: operation, body: <String, Object?>{'phoneNumber': '+221000000000'}),
          throwsA(isA<OutboxRefusedException>()),
        );
      }
      expect(await rows(), isEmpty);
      expect(h.requests, isEmpty);
    });

    test('toute route sous /api/v1/auth/ est refusée, y compris par un chemin détourné', () async {
      const ApiOperation other = ApiOperation(operationId: 'x', method: 'POST', path: '/api/v1/auth/token/refresh');
      await expectLater(h.repository.enqueue(operation: other), throwsA(isA<OutboxRefusedException>()));
      await expectLater(
        h.repository.enqueue(operation: collectPayment, path: '/api/v1/rides/../auth/otp/requests'),
        throwsA(isA<OutboxRefusedException>()),
      );
      await expectLater(
        h.repository.enqueue(operation: collectPayment, path: '/API/V1/AUTH/otp'),
        throwsA(isA<OutboxRefusedException>()),
      );
      expect(await rows(), isEmpty);
    });

    test('une lecture n’est jamais mise en file', () async {
      await expectLater(
        h.repository.enqueue(operation: ApiOperation.getMyProfile),
        throwsA(isA<OutboxRefusedException>()),
      );
      expect(await rows(), isEmpty);
    });

    test('sans session, rien n’est enregistré', () async {
      h.users.userId = null;
      await expectLater(h.repository.enqueue(operation: collectPayment), throwsA(isA<OutboxRefusedException>()));
      expect(await rows(), isEmpty);
    });
  });

  group('données conservées', () {
    test('la table ne contient aucune colonne de secret', () {
      final Set<String> columns = h.database.outboxActions.$columns.map((c) => c.name).toSet();
      expect(columns, <String>{
        'id', 'idempotency_key', 'user_id', 'method', 'path', 'body', 'created_at',
        'occurred_at', 'attempts', 'last_error_code', 'isolated',
      });
    });

    test('aucun jeton ni en-tête Authorization dans les valeurs enregistrées', () async {
      await h.repository.enqueue(operation: collectPayment, body: <String, Object?>{'amountXof': 500});
      final OutboxEntry entry = (await rows()).single;
      final String all = <Object?>[
        entry.idempotencyKey, entry.userId, entry.method, entry.path, entry.body, entry.lastErrorCode,
      ].join('|');
      expect(all, isNot(contains('jeton')));
      expect(all.toLowerCase(), isNot(contains('authorization')));
      expect(all.toLowerCase(), isNot(contains('bearer')));
    });

    test('un corps illisible est refusé sans retenir les actions suivantes', () async {
      await h.store.insert(OutboxActionsCompanion.insert(
        idempotencyKey: IdempotencyKey.generate(), userId: 'chauffeur-a', method: 'POST',
        path: '/api/v1/test/encaissements', body: const Value<String?>('{pas du json'),
        createdAt: h.now,
      ));
      h.online();
      await h.repository.enqueue(operation: collectPayment, body: <String, Object?>{});
      expect(await rows(), isEmpty);
      expect(h.requests, hasLength(1));
    });
  });
}
