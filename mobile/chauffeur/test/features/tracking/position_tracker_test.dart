import 'dart:async';

import 'package:chauffeur/features/tracking/position_tracker.dart';
import 'package:chauffeur/features/tracking/tracking_models.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_test/flutter_test.dart';

import 'tracking_fakes.dart';

void main() {
  const TrackingInputs closedShift = TrackingInputs(userId: demoUser);

  group('mesure : service ouvert et cadences', () {
    test('aucune mesure sans service ouvert, à aucune heure', () async {
      final TrackerHarness h = TrackerHarness(input: closedShift);

      for (final int hour in <int>[3, 8, 14, 23]) {
        h.now = DateTime.utc(2026, 12, 6, hour);
        await h.tracker.tick();
      }

      expect(h.location.reads, 0);
      expect(h.location.requests, 0);
      expect(h.memory.rows, isEmpty);
      expect(h.gateway.submitted, isEmpty);
      expect(h.tracker.status, TrackingStatus.noShift);
    });

    test('sans cadence reçue, ni mesure ni envoi même en service ; la configuration est relue', () async {
      final TrackerHarness h = TrackerHarness(config: const TrackingConfig());
      // Un point resté dans la file ne part pas non plus : la taille de lot est inconnue.
      await h.addPoint(0);

      await h.advance(Duration.zero);
      await h.advance(const Duration(minutes: 1));

      expect(h.location.reads, 0);
      expect(h.gateway.submitted, isEmpty);
      expect(h.memory.rows, hasLength(1));
      expect(h.tracker.status, TrackingStatus.noIntervals);
      expect(h.gateway.configReads, 1);

      // Moment prévu : la configuration est relue ; les cadences saisies entre-temps s'appliquent.
      h.gateway.config = const TrackingConfig(intervals: testIntervals, maxBatchSize: 100);
      await h.advance(TrackerHarness.refresh);

      expect(h.gateway.configReads, 2);
      expect(h.location.reads, 1);
      expect(h.tracker.status, TrackingStatus.measuring);
    });

    test('cadence en service au repos, plus rapide en course', () async {
      final TrackerHarness h = TrackerHarness();

      await h.advance(Duration.zero);
      expect(h.location.reads, 1);
      await h.advance(const Duration(seconds: 5));
      expect(h.location.reads, 1, reason: 'au repos : 15 s');
      await h.advance(const Duration(seconds: 10));
      expect(h.location.reads, 2);

      h.input = const TrackingInputs(userId: demoUser, shiftId: demoShiftId, onRide: true);
      await h.advance(const Duration(seconds: 4));
      expect(h.location.reads, 2);
      await h.advance(const Duration(seconds: 1));
      expect(h.location.reads, 3, reason: 'en course : 5 s');
      await h.advance(const Duration(seconds: 5));
      expect(h.location.reads, 4);

      h.input = const TrackingInputs(userId: demoUser, shiftId: demoShiftId);
      await h.advance(const Duration(seconds: 5));
      expect(h.location.reads, 4);
      await h.advance(const Duration(seconds: 10));
      expect(h.location.reads, 5);
    });

    test('chaque point est envoyé avec le service ouvert, sous le chauffeur qui l\'a mesuré', () async {
      final TrackerHarness h = TrackerHarness();

      await h.advance(Duration.zero);

      expect(h.gateway.submitted, hasLength(1));
      expect(h.gateway.submitted.single.shiftId, demoShiftId);
      expect(h.gateway.submitted.single.userId, demoUser);
      expect(h.gateway.submitted.single.size, 1);
      expect(h.memory.rows, isEmpty);
    });

    test('un point par heure de mesure : jamais deux points au même `recordedAt`', () async {
      final TrackerHarness h = TrackerHarness();
      h.gateway.fallback = const BatchRetry();

      await h.advance(Duration.zero);
      // Même instant : la cadence retient la seconde mesure.
      await h.tracker.tick();
      await h.advance(const Duration(seconds: 15));

      final List<DateTime> times = h.memory.rows.map((StoredPosition p) => p.recordedAt).toList();
      expect(times.toSet(), hasLength(times.length));
      expect(times, hasLength(2));
    });
  });

  group('rattrapage et session', () {
    test('la file est vidée après la fermeture du service, sans nouvelle mesure', () async {
      final TrackerHarness h = TrackerHarness();
      h.gateway.fallback = const BatchRetry();
      await h.advance(Duration.zero);
      await h.advance(const Duration(seconds: 15));
      expect(h.location.reads, 2);
      expect(h.memory.rows, hasLength(2));
      final int before = h.gateway.submitted.length;

      // Le cœur a fermé le service ; le réseau revient.
      h.input = closedShift;
      h.gateway.fallback = const BatchAccepted();
      h.tracker.onNetworkRestored();
      await h.advance(const Duration(hours: 1));

      expect(h.location.reads, 2, reason: 'aucune mesure sans service ouvert');
      expect(h.memory.rows, isEmpty);
      final List<Submitted> catchUp = h.gateway.submitted.sublist(before);
      expect(catchUp, isNotEmpty);
      expect(catchUp.every((Submitted s) => s.shiftId == demoShiftId), isTrue);
      expect(catchUp.fold<int>(0, (int sum, Submitted s) => sum + s.size), 2);
    });

    test('sans session, rien ne part ; les points attendent le retour du chauffeur', () async {
      final TrackerHarness h = TrackerHarness(input: const TrackingInputs());
      await h.addPoint(0);

      await h.advance(const Duration(minutes: 10));

      expect(h.gateway.submitted, isEmpty);
      expect(h.gateway.configReads, 0);
      expect(h.memory.rows, hasLength(1));
      expect(h.tracker.status, TrackingStatus.noSession);

      h.input = closedShift;
      await h.advance(Duration.zero);

      expect(h.gateway.submitted.single.size, 1);
      expect(h.memory.rows, isEmpty);
    });

    test('un autre chauffeur qui se connecte ne reçoit jamais les points du précédent : ils sont supprimés', () async {
      final TrackerHarness h = TrackerHarness(input: closedShift);
      await h.addPoint(0, user: 'chauffeur-2');
      await h.addPoint(1);

      await h.advance(Duration.zero);

      expect(h.gateway.submitted.single.userId, demoUser);
      expect(h.gateway.submitted.single.size, 1);
      expect(h.memory.rows, isEmpty, reason: 'les points de chauffeur-2 sont supprimés');
    });

    test('les points du même chauffeur attendent sa reconnexion', () async {
      final TrackerHarness h = TrackerHarness(input: closedShift);
      h.gateway.fallback = const BatchRetry();
      await h.addPoint(0);
      await h.advance(Duration.zero);
      h.input = const TrackingInputs();
      await h.advance(const Duration(hours: 1));
      expect(h.memory.rows, hasLength(1));

      h.gateway.fallback = const BatchAccepted();
      h.input = closedShift;
      h.tracker.onNetworkRestored();
      await h.advance(Duration.zero);

      expect(h.memory.rows, isEmpty);
      expect(h.gateway.submitted.last.userId, demoUser);
    });

    test('au-delà de l\'âge maximal, les points sont supprimés, même sans session', () async {
      final TrackerHarness h = TrackerHarness(input: const TrackingInputs());
      await h.addPoint(0);

      await h.advance(TrackerHarness.maxAge - const Duration(minutes: 2));
      expect(h.memory.rows, hasLength(1), reason: 'encore dans l\'âge maximal');
      await h.advance(const Duration(minutes: 3));

      expect(h.memory.rows, isEmpty);
      expect(h.gateway.submitted, isEmpty);
    });

    test('au-delà de l\'âge maximal, les points sont supprimés aussi après une révocation', () async {
      final TrackerHarness h = TrackerHarness(input: closedShift);
      await h.addPoint(0);
      h.gateway.script.add(const BatchRevoked());
      await h.advance(Duration.zero);
      expect(h.tracker.status, TrackingStatus.tabletRevoked);
      expect(h.memory.rows, hasLength(1));

      await h.advance(TrackerHarness.maxAge + const Duration(minutes: 1));

      expect(h.memory.rows, isEmpty);
      expect(h.gateway.submitted, hasLength(1));
    });

    test('`recordedAt` reprend l\'heure de la mesure GPS, jamais dans le futur, strictement croissante', () async {
      final TrackerHarness h = TrackerHarness();
      h.gateway.fallback = const BatchRetry();
      final DateTime gps = h.now.subtract(const Duration(seconds: 2));
      h.location.measuredAt = gps;

      await h.advance(Duration.zero);
      expect(h.memory.rows.single.recordedAt, gps);

      // Même heure GPS rendue deux fois : le second point est écarté.
      await h.advance(const Duration(seconds: 15));
      expect(h.memory.rows, hasLength(1));

      h.location.measuredAt = h.now.add(const Duration(minutes: 5));
      await h.advance(const Duration(seconds: 15));
      expect(h.memory.rows.last.recordedAt, h.now);
    });
  });

  group('lots, clés d\'idempotence', () {
    test('lots de `maxBatchSize` points au plus, chacun sous sa clé', () async {
      final TrackerHarness h = TrackerHarness(
        config: const TrackingConfig(intervals: testIntervals, maxBatchSize: 2),
        input: closedShift,
      );
      for (int i = 0; i < 5; i++) {
        await h.addPoint(i);
      }

      await h.advance(Duration.zero);

      expect(h.gateway.submitted.map((Submitted s) => s.size), <int>[2, 2, 1]);
      expect(h.gateway.submitted.map((Submitted s) => s.key).toSet(), hasLength(3));
      final List<DateTime> all = h.gateway.submitted.expand((Submitted s) => s.times).toList();
      expect(all.toSet(), hasLength(5), reason: 'aucun point envoyé deux fois');
      expect(h.memory.rows, isEmpty);
    });

    test('le même lot renvoyé après un échec garde sa clé et ses points', () async {
      final TrackerHarness h = TrackerHarness(input: closedShift);
      h.gateway.script.add(const BatchRetry());
      for (int i = 0; i < 3; i++) {
        await h.addPoint(i);
      }

      await h.advance(Duration.zero);
      expect(h.gateway.submitted, hasLength(1));
      await h.advance(const Duration(seconds: 5));
      expect(h.gateway.submitted, hasLength(1), reason: 'attente avant le deuxième essai');
      await h.advance(const Duration(seconds: 5));

      expect(h.gateway.submitted, hasLength(2));
      expect(h.gateway.submitted[1].key, h.gateway.submitted[0].key);
      expect(h.gateway.submitted[1].times, h.gateway.submitted[0].times);
      expect(h.memory.rows, isEmpty);
    });

    test('la clé du lot survit au redémarrage de l\'app', () async {
      final TrackerHarness h = TrackerHarness(input: closedShift);
      h.gateway.script.add(const BatchRetry());
      await h.addPoint(0);
      await h.advance(Duration.zero);
      final String firstKey = h.gateway.submitted.single.key;

      // Nouveau suivi sur la même file : l'app a été relancée.
      h.tracker = h.buildTracker();
      await h.advance(const Duration(seconds: 10));

      expect(h.gateway.submitted, hasLength(2));
      expect(h.gateway.submitted.last.key, firstKey);
      expect(h.memory.rows, isEmpty);
    });

    test('`422 POSITION_BATCH_TOO_LARGE` : configuration relue, lot redécoupé sous de nouvelles clés', () async {
      final TrackerHarness h = TrackerHarness(
        config: const TrackingConfig(intervals: testIntervals, maxBatchSize: 4),
        input: closedShift,
      );
      for (int i = 0; i < 4; i++) {
        await h.addPoint(i);
      }
      h.gateway.script.add(const BatchTooLarge());
      h.gateway.onSubmit = (Submitted s) {
        if (h.gateway.submitted.length == 1) {
          h.gateway.config = const TrackingConfig(intervals: testIntervals, maxBatchSize: 2);
        }
      };

      await h.advance(Duration.zero);

      expect(h.gateway.configReads, 2);
      expect(h.gateway.submitted.map((Submitted s) => s.size), <int>[4, 2, 2]);
      expect(h.gateway.submitted.map((Submitted s) => s.key).toSet(), hasLength(3));
      expect(h.memory.rows, isEmpty);
    });

    test('`422` sans taille plus petite à la relecture : pas de boucle, points gardés, nouvelle clé plus tard', () async {
      final TrackerHarness h = TrackerHarness(input: closedShift);
      for (int i = 0; i < 3; i++) {
        await h.addPoint(i);
      }
      h.gateway.script.add(const BatchTooLarge());

      await h.advance(Duration.zero);

      expect(h.gateway.submitted, hasLength(1));
      expect(h.memory.rows, hasLength(3));
      await h.advance(const Duration(seconds: 10));
      expect(h.gateway.submitted, hasLength(2));
      expect(h.gateway.submitted[1].key, isNot(h.gateway.submitted[0].key));
    });
  });

  group('réponses du cœur', () {
    test('`200` avec points rejetés : tous les points du lot quittent la file', () async {
      final TrackerHarness h = TrackerHarness(input: closedShift);
      await h.addPoint(0);
      await h.addPoint(1);
      h.gateway.script.add(
        const BatchAccepted(
          rejected: <RejectedPosition>[RejectedPosition(index: 1, reason: 'OUTSIDE_SHIFT_PERIOD')],
          carriesIntervals: true,
          intervals: testIntervals,
        ),
      );

      await h.advance(Duration.zero);
      await h.advance(const Duration(minutes: 1));

      expect(h.gateway.submitted, hasLength(1), reason: 'les points rejetés ne sont pas renvoyés');
      expect(h.memory.rows, isEmpty);
    });

    test('`404` et refus du lot : les points du lot sont retirés, la file continue', () async {
      final TrackerHarness h = TrackerHarness(
        config: const TrackingConfig(intervals: testIntervals, maxBatchSize: 1),
        input: closedShift,
      );
      await h.addPoint(0);
      await h.addPoint(1);
      await h.addPoint(2);
      h.gateway.script
        ..add(const BatchNotFound())
        ..add(const BatchMalformed());

      await h.advance(Duration.zero);

      expect(h.gateway.submitted, hasLength(3));
      expect(h.memory.rows, isEmpty);
    });

    test('`403 TABLET_REVOKED` : plus d\'envoi ni de mesure, points gardés, pas de boucle', () async {
      final TrackerHarness h = TrackerHarness(input: closedShift);
      await h.addPoint(0);
      h.gateway.script.add(const BatchRevoked());

      await h.advance(Duration.zero);
      h.input = const TrackingInputs(userId: demoUser, shiftId: demoShiftId);
      await h.advance(const Duration(days: 1));
      await h.advance(const Duration(days: 1));

      expect(h.gateway.submitted, hasLength(1));
      expect(h.location.reads, 0);
      expect(h.memory.rows, hasLength(1));
      expect(h.tracker.status, TrackingStatus.tabletRevoked);
    });

    test('tablette révoquée à la lecture de la configuration : rien n\'est mesuré ni envoyé', () async {
      final TrackerHarness h = TrackerHarness();
      h.gateway.configError = const ApiProblem(status: 403, code: 'TABLET_REVOKED');

      await h.advance(Duration.zero);
      await h.advance(const Duration(hours: 1));

      expect(h.gateway.configReads, 1);
      expect(h.location.reads, 0);
      expect(h.gateway.submitted, isEmpty);
      expect(h.tracker.status, TrackingStatus.tabletRevoked);
    });

    test('erreur serveur ou réseau : points gardés, renvoi avec une attente qui double puis se plafonne', () async {
      final TrackerHarness h = TrackerHarness(input: closedShift);
      h.gateway.fallback = const BatchRetry();
      await h.addPoint(0);

      await h.advance(Duration.zero);
      expect(h.gateway.submitted, hasLength(1));
      await h.advance(const Duration(seconds: 9));
      expect(h.gateway.submitted, hasLength(1));
      await h.advance(const Duration(seconds: 1));
      expect(h.gateway.submitted, hasLength(2));
      await h.advance(const Duration(seconds: 19));
      expect(h.gateway.submitted, hasLength(2));
      await h.advance(const Duration(seconds: 1));
      expect(h.gateway.submitted, hasLength(3));
      await h.advance(const Duration(seconds: 39));
      expect(h.gateway.submitted, hasLength(3));
      await h.advance(const Duration(seconds: 1));
      expect(h.gateway.submitted, hasLength(4));
      // Plafond de 80 s.
      await h.advance(const Duration(seconds: 79));
      expect(h.gateway.submitted, hasLength(4));
      await h.advance(const Duration(seconds: 1));
      expect(h.gateway.submitted, hasLength(5));
      await h.advance(const Duration(seconds: 80));
      expect(h.gateway.submitted, hasLength(6));
      expect(h.memory.rows, hasLength(1));
    });

    test('le retour du réseau lève l\'attente', () async {
      final TrackerHarness h = TrackerHarness(input: closedShift);
      h.gateway.script.add(const BatchRetry());
      await h.addPoint(0);
      await h.advance(Duration.zero);

      h.tracker.onNetworkRestored();
      await h.advance(const Duration(seconds: 1));

      expect(h.gateway.submitted, hasLength(2));
      expect(h.memory.rows, isEmpty);
    });

    test('un refus mémorisé par le cœur (`409 TABLET_NOT_ASSOCIATED`) change la clé du prochain essai', () async {
      final TrackerHarness h = TrackerHarness(input: closedShift);
      h.gateway.script.add(const BatchRetry(freshKey: true));
      await h.addPoint(0);

      await h.advance(Duration.zero);
      await h.advance(const Duration(seconds: 10));

      expect(h.gateway.submitted, hasLength(2));
      expect(h.gateway.submitted[1].key, isNot(h.gateway.submitted[0].key));
    });
  });

  group('service peut-être fermé ailleurs (points rejetés hors de la période du service)', () {
    const BatchAccepted outsidePeriod = BatchAccepted(
      rejected: <RejectedPosition>[RejectedPosition(index: 0, reason: 'OUTSIDE_SHIFT_PERIOD')],
      carriesIntervals: true,
      intervals: testIntervals,
    );

    test('rejet pour la période d\'un service tenu pour ouvert : signalé une fois, avec ce service', () async {
      final TrackerHarness h = TrackerHarness();
      await h.addPoint(0);
      await h.addPoint(1);
      h.gateway.script.add(outsidePeriod);

      await h.advance(Duration.zero);
      await h.advance(const Duration(minutes: 1));

      expect(h.shiftPeriodRefusals, <String>[demoShiftId]);
      expect(h.memory.rows, isEmpty, reason: 'les points rejetés quittent la file comme avant');
    });

    test('un autre motif de rejet ne signale rien', () async {
      final TrackerHarness h = TrackerHarness();
      await h.addPoint(0);
      h.gateway.script.add(
        const BatchAccepted(
          rejected: <RejectedPosition>[
            RejectedPosition(index: 0, reason: 'BEFORE_TABLET_ASSOCIATION'),
            RejectedPosition(index: 1, reason: 'OUTSIDE_OPERATING_HOURS'),
          ],
          carriesIntervals: true,
          intervals: testIntervals,
        ),
      );

      await h.advance(Duration.zero);

      expect(h.shiftPeriodRefusals, isEmpty);
    });

    test('lot sans rejet : rien n\'est signalé', () async {
      final TrackerHarness h = TrackerHarness();
      await h.addPoint(0);

      await h.advance(Duration.zero);

      expect(h.gateway.submitted, hasLength(1));
      expect(h.shiftPeriodRefusals, isEmpty);
    });

    test('service plus tenu pour ouvert (rattrapage après la fermeture) : rien n\'est signalé', () async {
      final TrackerHarness h = TrackerHarness(input: closedShift);
      await h.addPoint(0);
      h.gateway.script.add(outsidePeriod);

      await h.advance(Duration.zero);

      expect(h.gateway.submitted, hasLength(1));
      expect(h.shiftPeriodRefusals, isEmpty);
    });

    test('réponse arrivée après un changement de chauffeur : jamais signalée au suivant', () async {
      final TrackerHarness h = TrackerHarness();
      await h.addPoint(0);
      h.gateway.script.add(outsidePeriod);
      h.gateway.onSubmit = (Submitted _) {
        h.input = const TrackingInputs(userId: 'chauffeur-2', shiftId: demoShiftId);
      };

      await h.advance(Duration.zero);

      expect(h.gateway.submitted, hasLength(1));
      expect(h.shiftPeriodRefusals, isEmpty);
    });

    test('les points mesurés pendant le service et encore en file partent après le signalement', () async {
      final TrackerHarness h = TrackerHarness(
        config: const TrackingConfig(intervals: testIntervals, maxBatchSize: 1),
      );
      await h.addPoint(0);
      await h.addPoint(1);
      await h.addPoint(2);
      h.gateway.script.add(outsidePeriod);
      // Le service est relu et trouvé clos entre le premier et le deuxième lot.
      h.gateway.onSubmit = (Submitted _) {
        if (h.gateway.submitted.length == 2) h.input = closedShift;
      };

      await h.advance(Duration.zero);

      // Les trois points gardés et celui de la première mesure : un lot chacun, tous envoyés.
      expect(h.gateway.submitted.map((Submitted lot) => lot.size), <int>[1, 1, 1, 1]);
      expect(h.memory.rows, isEmpty);
      expect(h.shiftPeriodRefusals, <String>[demoShiftId], reason: 'seul le premier lot est signalé');
    });
  });

  group('purge d\'un lot déjà tenté', () {
    test('purge d\'âge partielle : les survivants repartent sous une nouvelle clé, sans être supprimés', () async {
      final TrackerHarness h = TrackerHarness(input: closedShift);
      h.gateway.script.add(const BatchRetry());
      await h.addPoint(0);
      await h.addPoint(60);
      await h.addPoint(61);
      await h.advance(Duration.zero);
      final Submitted first = h.gateway.submitted.single;
      expect(first.size, 3);

      // Le premier point dépasse l'âge maximal ; les deux autres restent valides.
      await h.advance(TrackerHarness.maxAge - const Duration(seconds: 30));

      expect(h.gateway.submitted, hasLength(2));
      final Submitted second = h.gateway.submitted[1];
      expect(second.key, isNot(first.key));
      expect(second.times, first.times.skip(1).toList());
      expect(h.memory.rows, isEmpty);
    });

    test('`422 IDEMPOTENCY_KEY_REUSED` : points gardés, nouvelle clé', () async {
      final TrackerHarness h = TrackerHarness(input: closedShift);
      h.gateway.script.add(const BatchRetry(freshKey: true));
      await h.addPoint(0);
      await h.addPoint(1);

      await h.advance(Duration.zero);
      expect(h.memory.rows, hasLength(2));
      await h.advance(const Duration(seconds: 10));

      expect(h.gateway.submitted, hasLength(2));
      expect(h.gateway.submitted[1].key, isNot(h.gateway.submitted[0].key));
      expect(h.gateway.submitted[1].times, h.gateway.submitted[0].times);
      expect(h.memory.rows, isEmpty);
    });
  });

  group('cadences à jour sans réinstallation', () {
    test('les cadences d\'une réponse d\'envoi s\'appliquent aussitôt', () async {
      final TrackerHarness h = TrackerHarness();
      h.gateway.fallback = const BatchAccepted(
        carriesIntervals: true,
        intervals: ReportingIntervals(idle: Duration(seconds: 30), onRide: Duration(seconds: 10)),
      );

      await h.advance(Duration.zero);
      expect(h.location.reads, 1);
      await h.advance(const Duration(seconds: 15));
      expect(h.location.reads, 1, reason: '30 s désormais');
      await h.advance(const Duration(seconds: 15));
      expect(h.location.reads, 2);
    });

    test('une réponse sans cadence (jamais saisies) arrête la mesure', () async {
      final TrackerHarness h = TrackerHarness();
      h.gateway.fallback = const BatchAccepted(carriesIntervals: true);

      await h.advance(Duration.zero);
      await h.advance(const Duration(minutes: 1));

      expect(h.location.reads, 1);
      expect(h.tracker.status, TrackingStatus.noIntervals);
    });

    test('une réponse illisible ne change pas les cadences connues', () async {
      final TrackerHarness h = TrackerHarness();
      h.gateway.fallback = const BatchAccepted();

      await h.advance(Duration.zero);
      await h.advance(const Duration(seconds: 15));

      expect(h.location.reads, 2);
    });

    test('la configuration relue à intervalle régulier s\'applique', () async {
      final TrackerHarness h = TrackerHarness();
      await h.advance(Duration.zero);
      h.gateway.config = const TrackingConfig(
        intervals: ReportingIntervals(idle: Duration(seconds: 60), onRide: Duration(seconds: 20)),
        maxBatchSize: 50,
      );

      await h.advance(TrackerHarness.refresh);

      expect(h.tracker.config?.intervals?.idle, const Duration(seconds: 60));
      expect(h.tracker.config?.maxBatchSize, 50);
    });

    test('lecture de la configuration impossible : cadences connues gardées, nouvel essai plus tard', () async {
      final TrackerHarness h = TrackerHarness();
      await h.advance(Duration.zero);
      h.gateway.configError = const NetworkUnavailable(NetworkFailure.unreachable);

      await h.advance(TrackerHarness.refresh);
      expect(h.gateway.configReads, 2);
      expect(h.tracker.config?.intervals, testIntervals);

      await h.advance(const Duration(seconds: 5));
      expect(h.gateway.configReads, 2);
      await h.advance(const Duration(seconds: 5));
      expect(h.gateway.configReads, 3);
    });
  });

  group('position indisponible', () {
    test('autorisation refusée : une seule demande au système, rien n\'est mesuré', () async {
      final TrackerHarness h = TrackerHarness();
      h.location
        ..access = LocationAccess.notGranted
        ..afterRequest = LocationAccess.notGranted;

      await h.advance(Duration.zero);
      await h.advance(const Duration(seconds: 15));
      await h.advance(const Duration(seconds: 15));

      expect(h.location.requests, 1);
      expect(h.location.reads, 0);
      expect(h.memory.rows, isEmpty);
      expect(h.tracker.status, TrackingStatus.locationDenied);
    });

    test('GPS gardé actif seulement pendant un service ouvert avec cadence', () async {
      final TrackerHarness h = TrackerHarness(input: closedShift);
      await h.advance(Duration.zero);
      expect(h.location.updating, isFalse, reason: 'aucun service ouvert');

      h.input = const TrackingInputs(userId: demoUser, shiftId: demoShiftId);
      await h.advance(const Duration(seconds: 1));
      expect(h.location.updating, isTrue);
      await h.advance(const Duration(seconds: 1));
      expect(h.location.updating, isTrue, reason: 'actif entre deux mesures');

      h.input = closedShift;
      await h.advance(const Duration(seconds: 1));
      expect(h.location.updating, isFalse, reason: 'service fermé');
    });

    test('GPS arrêté : session finie, téléphone révoqué, cadence effacée, autorisation retirée', () async {
      Future<TrackerHarness> started() async {
        final TrackerHarness h = TrackerHarness();
        await h.advance(Duration.zero);
        expect(h.location.updating, isTrue);
        return h;
      }

      final TrackerHarness signedOut = await started();
      signedOut.input = const TrackingInputs();
      await signedOut.advance(const Duration(seconds: 1));
      expect(signedOut.location.updating, isFalse);

      final TrackerHarness revoked = await started();
      revoked.gateway.fallback = const BatchRevoked();
      await revoked.advance(const Duration(seconds: 15));
      await revoked.advance(const Duration(seconds: 1));
      expect(revoked.location.updating, isFalse);

      final TrackerHarness cleared = await started();
      cleared.gateway.config = const TrackingConfig(maxBatchSize: 100);
      await cleared.advance(TrackerHarness.refresh);
      await cleared.advance(const Duration(seconds: 1));
      expect(cleared.location.updating, isFalse);

      final TrackerHarness denied = await started();
      denied.location.access = LocationAccess.deniedForever;
      await denied.advance(const Duration(seconds: 15));
      expect(denied.location.updating, isFalse);
    });

    test('service fermé pendant une lecture : GPS arrêté sans attendre, aucun point, aucun problème affiché', () async {
      final TrackerHarness h = TrackerHarness();
      h.location.readGate = Completer<void>();
      final Future<void> reading = h.advance(Duration.zero);
      await pumpEventQueue();
      expect(h.location.updating, isTrue);

      h.input = closedShift;
      await h.advance(const Duration(seconds: 1));
      expect(h.location.updating, isFalse);

      h.location.readError = const LocationReadException(LocationFailure.unknown);
      h.location.readGate!.complete();
      await reading;
      expect(h.memory.rows, isEmpty);
      expect(h.tracker.status, isNot(TrackingStatus.locationUnavailable));
    });

    test('révocation ou cadence effacée pendant une lecture : aucun point gardé, aucun problème affiché', () async {
      final Map<String, PositionBatchOutcome> answers = <String, PositionBatchOutcome>{
        'révocation': const BatchRevoked(),
        'cadence effacée': const BatchAccepted(carriesIntervals: true),
      };
      for (final MapEntry<String, PositionBatchOutcome> answer in answers.entries) {
        final TrackerHarness h = TrackerHarness();
        // Premier envoi lent : sa réponse arrive pendant la lecture suivante.
        h.gateway
          ..submitGate = Completer<void>()
          ..fallback = answer.value;
        final Future<void> sending = h.advance(Duration.zero);
        await pumpEventQueue();
        final int stored = h.memory.rows.length;

        h.location.readGate = Completer<void>();
        final Future<void> reading = h.advance(const Duration(seconds: 15));
        await pumpEventQueue();
        expect(h.location.reads, 2, reason: answer.key);
        h.gateway.submitGate!.complete();
        await sending;

        await h.advance(const Duration(seconds: 1));
        expect(h.location.updating, isFalse, reason: answer.key);

        h.location.readGate!.complete();
        await reading;
        expect(h.memory.rows.length, lessThanOrEqualTo(stored), reason: answer.key);
        expect(
          h.memory.rows.where((StoredPosition row) => row.recordedAt.isAfter(DateTime.utc(2026, 12, 6, 8, 0, 10))),
          isEmpty,
          reason: answer.key,
        );
        expect(h.tracker.status, isNot(TrackingStatus.locationUnavailable), reason: answer.key);
      }
    });

    test('arrière-plan : GPS arrêté tout de suite, aucune mesure, les envois continuent ; reprise au retour', () async {
      final TrackerHarness h = TrackerHarness();
      h.gateway.fallback = const BatchRetry();
      await h.advance(Duration.zero);
      expect(h.memory.rows, hasLength(1));

      h.tracker.onBackground();
      expect(h.location.updating, isFalse);
      h.gateway.fallback = const BatchAccepted();
      await h.advance(const Duration(seconds: 30));
      expect(h.location.reads, 1);
      expect(h.location.updating, isFalse);
      expect(h.memory.rows, isEmpty, reason: 'le point en attente est parti');

      h.tracker.onForeground();
      await h.advance(const Duration(seconds: 1));
      expect(h.location.reads, 2);
      expect(h.location.updating, isTrue);
    });

    test('fin du suivi : GPS arrêté', () async {
      final TrackerHarness h = TrackerHarness();
      await h.advance(Duration.zero);

      await h.tracker.dispose();

      expect(h.location.updating, isFalse);
    });

    test('refus définitif : aucune demande, rien n\'est mesuré', () async {
      final TrackerHarness h = TrackerHarness();
      h.location.access = LocationAccess.deniedForever;

      await h.advance(Duration.zero);

      expect(h.location.requests, 0);
      expect(h.location.reads, 0);
      expect(h.tracker.status, TrackingStatus.locationDenied);
    });

    test('autorisation accordée à la demande : la mesure démarre', () async {
      final TrackerHarness h = TrackerHarness();
      h.location.access = LocationAccess.notGranted;

      await h.advance(Duration.zero);

      expect(h.location.requests, 1);
      expect(h.location.reads, 1);
      expect(h.tracker.status, TrackingStatus.measuring);
    });

    test('localisation coupée ou délai dépassé : aucun point, la mesure reprend au retour du signal', () async {
      final TrackerHarness h = TrackerHarness();
      h.gateway.fallback = const BatchRetry();
      h.location.readError = const LocationReadException(LocationFailure.serviceDisabled);

      await h.advance(Duration.zero);
      expect(h.memory.rows, isEmpty);
      expect(h.tracker.status, TrackingStatus.locationServiceDisabled);

      h.location.readError = const LocationReadException(LocationFailure.timeout);
      await h.advance(const Duration(seconds: 15));
      expect(h.memory.rows, isEmpty);
      expect(h.tracker.status, TrackingStatus.locationUnavailable);

      h.location.readError = null;
      await h.advance(const Duration(seconds: 15));
      expect(h.memory.rows, hasLength(1));
      expect(h.tracker.status, TrackingStatus.measuring);
    });

    test('les trois causes sont distinguées : refus, localisation coupée, position introuvable', () async {
      final Map<LocationFailure, TrackingStatus> expected = <LocationFailure, TrackingStatus>{
        LocationFailure.denied: TrackingStatus.locationDenied,
        LocationFailure.serviceDisabled: TrackingStatus.locationServiceDisabled,
        LocationFailure.timeout: TrackingStatus.locationUnavailable,
        LocationFailure.unknown: TrackingStatus.locationUnavailable,
      };
      for (final MapEntry<LocationFailure, TrackingStatus> entry in expected.entries) {
        final TrackerHarness h = TrackerHarness();
        h.location.readError = LocationReadException(entry.key);

        await h.advance(Duration.zero);

        expect(h.tracker.status, entry.value, reason: entry.key.name);
        expect(h.memory.rows, isEmpty, reason: entry.key.name);
      }
    });

    test('autorisation refusée avant la lecture : état « refusée », distinct des deux autres', () async {
      final TrackerHarness h = TrackerHarness();
      h.location.access = LocationAccess.deniedForever;

      await h.advance(Duration.zero);

      expect(h.tracker.status, TrackingStatus.locationDenied);
    });

    test('les changements d\'état sont diffusés une seule fois chacun', () async {
      final TrackerHarness h = TrackerHarness();
      final List<TrackingStatus> seen = <TrackingStatus>[];
      final StreamSubscription<TrackingStatus> watch = h.tracker.statusChanges.listen(seen.add);
      addTearDown(watch.cancel);
      h.location.readError = const LocationReadException(LocationFailure.timeout);

      await h.advance(Duration.zero);
      await h.advance(const Duration(seconds: 15));
      h.location.readError = null;
      await h.advance(const Duration(seconds: 15));
      await Future<void>.delayed(Duration.zero);

      expect(seen, <TrackingStatus>[
        TrackingStatus.measuring,
        TrackingStatus.locationUnavailable,
        TrackingStatus.measuring,
      ]);
    });

    test('« réessayer » lit tout de suite, sans attendre la cadence, et revient à « mesure »', () async {
      final TrackerHarness h = TrackerHarness();
      // Le faux cœur ne répond pas : les points restent en file et peuvent être comptés.
      h.gateway.fallback = const BatchRetry();
      h.location.readError = const LocationReadException(LocationFailure.timeout);
      await h.advance(Duration.zero);
      expect(h.tracker.status, TrackingStatus.locationUnavailable);
      expect(h.location.reads, 1);

      // Trois secondes plus tard, bien avant la cadence de 15 s : un pas ordinaire ne lirait pas.
      await h.advance(const Duration(seconds: 3));
      expect(h.location.reads, 1);

      h.location.readError = null;
      await h.tracker.retryPosition();

      expect(h.location.reads, 2);
      expect(h.memory.rows, hasLength(1));
      expect(h.tracker.status, TrackingStatus.measuring);
    });

    test('« réessayer » qui échoue encore garde l\'état et ne garde aucun point', () async {
      final TrackerHarness h = TrackerHarness();
      h.gateway.fallback = const BatchRetry();
      h.location.readError = const LocationReadException(LocationFailure.serviceDisabled);
      await h.advance(Duration.zero);

      await h.tracker.retryPosition();

      expect(h.location.reads, 2);
      expect(h.memory.rows, isEmpty);
      expect(h.tracker.status, TrackingStatus.locationServiceDisabled);
    });

    test('« réessayer » sur un téléphone révoqué ne lit rien', () async {
      final TrackerHarness h = TrackerHarness(config: const TrackingConfig());
      h.gateway.fallback = const BatchRetry();
      h.gateway.configError = const ApiProblem(status: 403, code: 'TABLET_REVOKED');
      await h.advance(Duration.zero);
      expect(h.tracker.status, TrackingStatus.tabletRevoked);

      await h.tracker.retryPosition();

      expect(h.location.reads, 0);
      expect(h.tracker.status, TrackingStatus.tabletRevoked);
    });

    test('« réessayer » sans cadence reçue (noIntervals) ne lit rien', () async {
      final TrackerHarness h = TrackerHarness(config: const TrackingConfig());
      h.gateway.fallback = const BatchRetry();
      await h.advance(Duration.zero);
      expect(h.tracker.status, TrackingStatus.noIntervals);

      await h.tracker.retryPosition();

      expect(h.location.reads, 0);
      expect(h.tracker.status, TrackingStatus.noIntervals);
    });

    test('« réessayer » en autorisation refusée : au plus une demande au système en tout', () async {
      final TrackerHarness h = TrackerHarness();
      h.gateway.fallback = const BatchRetry();
      h.location
        ..access = LocationAccess.notGranted
        ..afterRequest = LocationAccess.notGranted;
      await h.advance(Duration.zero);
      expect(h.location.requests, 1);

      await h.tracker.retryPosition();
      await h.tracker.retryPosition();

      expect(h.location.requests, 1);
      expect(h.location.reads, 0);
      expect(h.tracker.status, TrackingStatus.locationDenied);
    });

    test('« réessayer » sans service ouvert ne lit rien', () async {
      final TrackerHarness h = TrackerHarness(input: closedShift);

      await h.tracker.retryPosition();

      expect(h.location.reads, 0);
      expect(h.tracker.status, TrackingStatus.noShift);
    });
  });

  group('service revérifié après les attentes', () {
    test('service fermé pendant la lecture de la configuration : aucune lecture GPS', () async {
      final TrackerHarness h = TrackerHarness(config: const TrackingConfig());
      h.gateway.config = const TrackingConfig(intervals: testIntervals, maxBatchSize: 100);
      h.gateway.configGate = Completer<void>();

      final Future<void> step = h.tracker.tick();
      await pumpEventQueue();
      expect(h.gateway.configReads, 1);

      // Le cœur accepte la fermeture pendant l'attente.
      h.input = closedShift;
      h.gateway.configGate!.complete();
      await step;

      expect(h.location.reads, 0);
      expect(h.location.requests, 0);
      expect(h.memory.rows, isEmpty);
    });

    test('service fermé pendant la lecture GPS : aucun point conservé', () async {
      final TrackerHarness h = TrackerHarness();
      h.location.readGate = Completer<void>();

      final Future<void> step = h.tracker.tick();
      await pumpEventQueue();
      expect(h.location.reads, 1);

      h.input = closedShift;
      h.location.readGate!.complete();
      await step;

      expect(h.memory.rows, isEmpty);
      expect(h.gateway.submitted, isEmpty);
    });

    test('déconnexion ou changement de compte pendant la lecture GPS : aucun point conservé', () async {
      for (final TrackingInputs after in <TrackingInputs>[
        const TrackingInputs(),
        const TrackingInputs(userId: 'chauffeur-2', shiftId: demoShiftId),
        const TrackingInputs(userId: demoUser, shiftId: '99999999-2222-4333-8444-555555555555'),
      ]) {
        final TrackerHarness h = TrackerHarness();
        h.location.readGate = Completer<void>();

        final Future<void> step = h.tracker.tick();
        await pumpEventQueue();
        expect(h.location.reads, 1);

        h.input = after;
        h.location.readGate!.complete();
        await step;

        expect(h.memory.rows, isEmpty, reason: 'entrées après : ${after.userId} / ${after.shiftId}');
      }
    });
  });

  group('mesures et réseau indépendants', () {
    test('un envoi bloqué n\'empêche pas les mesures à la cadence en course, sans envoi concurrent', () async {
      final TrackerHarness h = TrackerHarness();
      h.input = const TrackingInputs(userId: demoUser, shiftId: demoShiftId, onRide: true);
      h.gateway.submitGate = Completer<void>();

      final Future<void> first = h.tracker.tick();
      await pumpEventQueue();
      expect(h.location.reads, 1);
      expect(h.gateway.submitted, hasLength(1));

      for (int i = 0; i < 3; i++) {
        h.now = h.now.add(const Duration(seconds: 5));
        await h.tracker.tick();
      }

      expect(h.location.reads, 4, reason: 'une mesure toutes les 5 s malgré l\'envoi en cours');
      expect(h.memory.rows, hasLength(4));
      expect(h.gateway.submitted, hasLength(1), reason: 'pas de second envoi pendant le premier');

      h.gateway.submitGate!.complete();
      await first;

      // Le même envoi reprend ensuite ce qui s'est accumulé pendant l'attente.
      expect(h.gateway.submitted.map((Submitted s) => s.size), <int>[1, 3]);
      expect(h.memory.rows, isEmpty);
    });

    test('une lecture de configuration lente ne retarde pas la mesure quand la cadence est connue', () async {
      final TrackerHarness h = TrackerHarness();
      await h.advance(Duration.zero);
      expect(h.location.reads, 1);
      h.gateway.configGate = Completer<void>();

      h.now = h.now.add(TrackerHarness.refresh);
      final Future<void> slow = h.tracker.tick();
      await pumpEventQueue();
      expect(h.location.reads, 2);

      h.now = h.now.add(const Duration(seconds: 15));
      await h.tracker.tick();
      expect(h.location.reads, 3);
      expect(h.gateway.configReads, 2, reason: 'une seule lecture de configuration à la fois');

      h.gateway.configGate!.complete();
      await slow;
    });
  });
}
