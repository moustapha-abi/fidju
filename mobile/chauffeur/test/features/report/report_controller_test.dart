import 'dart:async';
import 'dart:io';

import 'package:chauffeur/features/report/report_controller.dart';
import 'package:chauffeur/features/report/report_gateway.dart';
import 'package:chauffeur/features/report/report_state.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/foundation.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';

import 'report_fakes.dart';

void main() {
  late FakeReportGateway gateway;
  late FakeNetworkStatus network;
  late ProviderContainer container;

  ReportController controller() => container.read(reportControllerProvider.notifier);
  ReportState state() => container.read(reportControllerProvider);

  /// Laisse les lectures asynchrones (état du réseau) se terminer.
  Future<void> settle() => Future<void>.delayed(Duration.zero);

  Future<void> openReport({
    ReportOrigin origin = ReportOrigin.paid,
    String rideId = demoRideId,
  }) async {
    controller().open(rideId: rideId, origin: origin, pickupLabel: demoPickup);
    await settle();
  }

  setUp(() {
    gateway = FakeReportGateway();
    network = FakeNetworkStatus();
    container = reportContainer(gateway, network: network);
    // Le provider est gardé en vie pendant le test.
    container.listen(reportControllerProvider, (ReportState? _, ReportState _) {});
  });

  group('ouverture', () {
    test('rappelle l\'origine et le repère ; texte vide, rien n\'est envoyé', () async {
      await openReport(origin: ReportOrigin.cancelled);

      expect(state().phase, ReportPhase.editing);
      expect(state().rideId, demoRideId);
      expect(state().origin, ReportOrigin.cancelled);
      expect(state().pickupLabel, demoPickup);
      expect(state().text, '');
      expect(state().online, isTrue);
      expect(state().canSend, isFalse);
      expect(gateway.calls, isEmpty);
    });
  });

  group('texte obligatoire, de 1 à 2 000 caractères', () {
    test('vide : « Envoyer » ne part pas', () async {
      await openReport();

      await controller().send();

      expect(gateway.calls, isEmpty);
      expect(state().phase, ReportPhase.editing);
    });

    test('fait seulement d\'espaces (y compris insécables) : vide, rien ne part', () async {
      await openReport();

      for (final String blank in <String>[' ', '     ', '\n \t', '  ', '   ']) {
        controller().setText(blank);
        expect(state().textEmpty, isTrue, reason: 'texte ${blank.codeUnits}');
        expect(state().canSend, isFalse);
        await controller().send();
      }

      expect(gateway.calls, isEmpty);
    });

    test('un caractère suffit ; le texte envoyé est le texte sans les espaces de bord', () async {
      await openReport();

      controller().setText('  x  ');
      expect(state().canSend, isTrue);
      await controller().send();

      expect(gateway.calls.single.description, 'x');
    });

    test('2 000 caractères passent, un de plus est coupé par la saisie', () async {
      await openReport();
      final String max = 'a' * reportTextMaxLength;

      controller().setText(max);
      expect(state().length, 2000);
      controller().setText('${max}b');
      expect(state().length, 2000, reason: 'la saisie est plafonnée à 2 000');

      await controller().send();
      expect(gateway.calls.single.description, max);
    });

    test('le compte est en points de code, comme le cœur : 2 000 émojis passent', () async {
      await openReport();
      final String emojis = '😀' * 2000;

      controller().setText(emojis);

      expect(state().length, 2000);
      expect(state().text.length, 4000, reason: 'unités UTF-16');
      controller().setText('${emojis}😀');
      expect(state().length, 2000);
      await controller().send();
      expect(gateway.calls.single.description, emojis);
    });

    test('le caractère nul, refusé par le cœur, n\'est jamais envoyé', () async {
      await openReport();

      controller().setText('a\u0000b');
      await controller().send();

      expect(gateway.calls.single.description, 'ab');
    });

    test('texte modifié après un échec : l\'état efface l\'ancien échec', () async {
      await openReport();
      gateway.results.add(const ReportRefused(ReportFailure.refused));
      controller().setText('premier');
      await controller().send();
      expect(state().failure, ReportFailure.refused);

      controller().setText('second');

      expect(state().failure, isNull);
    });
  });

  group('envoi', () {
    test('succès : enregistré seulement sur la réponse du cœur, texte vidé, course notée', () async {
      await openReport();
      controller().setText(demoReportText);

      await controller().send();

      expect(gateway.calls, hasLength(1));
      expect(gateway.calls.single.rideId, demoRideId);
      expect(gateway.calls.single.description, demoReportText);
      expect(IdempotencyKey.isValid(gateway.calls.single.key), isTrue);
      expect(state().phase, ReportPhase.done);
      expect(state().text, '');
      expect(container.read(reportedRidesProvider), <String>{demoRideId});
    });

    test('un double toucher n\'envoie qu\'une demande', () async {
      gateway.gate = Completer<void>();
      await openReport();
      controller().setText(demoReportText);

      final Future<void> first = controller().send();
      expect(state().phase, ReportPhase.sending);
      await controller().send();
      gateway.gate!.complete();
      await first;

      expect(gateway.calls, hasLength(1));
    });

    test('pendant l\'envoi, le texte ne change plus', () async {
      gateway.gate = Completer<void>();
      await openReport();
      controller().setText(demoReportText);

      final Future<void> sending = controller().send();
      controller().setText('autre');
      gateway.gate!.complete();
      await sending;

      expect(gateway.calls.single.description, demoReportText);
    });

    test('409, 403, 404 : gabarit « formulaire », rien enregistré, texte vidé', () async {
      for (final ReportDecline decline in ReportDecline.values) {
        gateway.results.add(ReportDeclined(decline, traceId: 'T-${decline.name}'));
        await openReport();
        controller().setText(demoReportText);

        await controller().send();

        expect(state().phase, ReportPhase.declined, reason: decline.name);
        expect(state().decline, decline);
        expect(state().traceId, 'T-${decline.name}');
        expect(state().text, '');
        expect(container.read(reportedRidesProvider), isEmpty, reason: 'rien n\'est enregistré');
      }
    });

    test('un refus du cœur est définitif : l\'essai suivant a une nouvelle clé', () async {
      gateway.results.add(const ReportDeclined(ReportDecline.notReportable));
      await openReport();
      controller().setText(demoReportText);
      await controller().send();

      await openReport();
      controller().setText(demoReportText);
      await controller().send();

      expect(gateway.calls, hasLength(2));
      expect(gateway.calls[1].key, isNot(gateway.calls[0].key));
    });

    test('refus définitif en ligne : la saisie reste, un nouvel essai a une nouvelle clé', () async {
      await openReport();
      gateway.results.add(const ReportRefused(ReportFailure.sessionRequired, traceId: 'T-1'));
      controller().setText(demoReportText);

      await controller().send();

      expect(state().phase, ReportPhase.editing);
      expect(state().failure, ReportFailure.sessionRequired);
      expect(state().traceId, 'T-1');
      expect(state().text, demoReportText);
      expect(state().textLocked, isFalse);

      await controller().send();
      expect(gateway.calls, hasLength(2));
      expect(gateway.calls[1].key, isNot(gateway.calls[0].key));
    });

    test('erreur interne : rien n\'est affirmé, la clé est gardée', () async {
      await openReport();
      gateway.error = StateError('panne');
      controller().setText(demoReportText);

      await controller().send();

      expect(state().phase, ReportPhase.editing);
      expect(state().failure, ReportFailure.unexpected);
      expect(state().textLocked, isTrue);
      gateway.error = null;
      await controller().send();
      expect(gateway.calls, hasLength(2));
      expect(gateway.calls[1].key, gateway.calls[0].key);
      expect(gateway.calls[1].description, gateway.calls[0].description);
      expect(state().phase, ReportPhase.done);
    });

    test('réponse non reçue (5xx, délai) : même texte et même clé au renvoi', () async {
      await openReport();
      gateway.results.add(const ReportRetry(offline: false, failure: ReportFailure.serverBusy));
      controller().setText(demoReportText);

      await controller().send();
      expect(state().phase, ReportPhase.editing);
      expect(state().failure, ReportFailure.serverBusy);
      expect(state().online, isTrue);
      expect(state().textLocked, isTrue);

      await controller().send();

      expect(gateway.calls, hasLength(2));
      expect(gateway.calls[1].key, gateway.calls[0].key);
      expect(gateway.calls[1].description, gateway.calls[0].description);
      expect(state().phase, ReportPhase.done);
      expect(container.read(reportedRidesProvider), contains(demoRideId));
    });

    test('issue incertaine : le texte est verrouillé, le renvoi repart avec le même texte', () async {
      await openReport();
      gateway.results.add(const ReportRetry(offline: false, failure: ReportFailure.serverBusy));
      controller().setText('premier texte');
      await controller().send();
      expect(state().textLocked, isTrue);

      controller().setText('second texte');
      expect(state().text, 'premier texte');
      await controller().send();

      expect(gateway.calls[1].description, 'premier texte');
      expect(gateway.calls[1].key, gateway.calls[0].key);
    });

    test('demande de même clé en cours : même clé au renvoi', () async {
      await openReport();
      gateway.results.add(const ReportRetry(offline: false, failure: ReportFailure.inProgress));
      controller().setText(demoReportText);

      await controller().send();
      expect(state().failure, ReportFailure.inProgress);
      await controller().send();

      expect(gateway.calls[1].key, gateway.calls[0].key);
    });

    test('refus définitif : le texte se débloque ; texte changé, nouvelle clé', () async {
      await openReport();
      gateway.results.add(const ReportRefused(ReportFailure.refused));
      controller().setText('premier');
      await controller().send();
      expect(state().textLocked, isFalse);

      controller().setText('second');
      expect(state().text, 'second');
      await controller().send();

      expect(gateway.calls[1].description, 'second');
      expect(gateway.calls[1].key, isNot(gateway.calls[0].key));
    });
  });

  group('refus au renvoi d\'un envoi non confirmé', () {
    Future<void> unconfirmedFirstSend() async {
      await openReport();
      gateway.results.add(const ReportRetry(offline: false, failure: ReportFailure.serverBusy));
      controller().setText(demoReportText);
      await controller().send();
      expect(state().textLocked, isTrue);
    }

    test('délai dépassé, puis 401 : clé, texte et verrou gardés ; le renvoi repart sous la même clé', () async {
      await unconfirmedFirstSend();
      gateway.results.add(const ReportRefused(ReportFailure.sessionRequired));

      await controller().send();

      expect(state().phase, ReportPhase.editing);
      expect(state().failure, ReportFailure.sessionRequired);
      expect(state().textLocked, isTrue);
      expect(state().text, demoReportText);

      await controller().send();

      expect(gateway.calls, hasLength(3));
      expect(gateway.calls[2].key, gateway.calls[0].key);
      expect(gateway.calls[2].description, gateway.calls[0].description);
      expect(state().phase, ReportPhase.done);
    });

    test('délai dépassé, puis 403 : refus sans « Rien n\'a été envoyé. »', () async {
      await unconfirmedFirstSend();
      gateway.results.add(const ReportDeclined(ReportDecline.forbidden));

      await controller().send();

      expect(state().phase, ReportPhase.declined);
      expect(state().decline, ReportDecline.forbidden);
      expect(state().declineUnconfirmed, isTrue);
      expect(state().text, '');
    });

    test('délai dépassé, puis refus sans code connu : clé, texte et verrou gardés, dit « non confirmé »', () async {
      await unconfirmedFirstSend();
      gateway.results.add(const ReportRefused(ReportFailure.refused));

      await controller().send();

      expect(state().phase, ReportPhase.editing);
      expect(state().failure, ReportFailure.refusedUnconfirmed);
      expect(state().textLocked, isTrue);
      expect(state().text, demoReportText);

      await controller().send();
      expect(gateway.calls[2].key, gateway.calls[0].key);
    });

    test('délai dépassé, puis 409 et 404 : refus inchangés (le cœur a rejoué le 201 d\'abord)', () async {
      for (final ReportDecline decline in <ReportDecline>[
        ReportDecline.notReportable,
        ReportDecline.notFound,
      ]) {
        gateway = FakeReportGateway();
        container = reportContainer(gateway, network: network);
        container.listen(reportControllerProvider, (ReportState? _, ReportState _) {});
        await unconfirmedFirstSend();
        gateway.results.add(ReportDeclined(decline));

        await controller().send();

        expect(state().phase, ReportPhase.declined);
        expect(state().declineUnconfirmed, isFalse);
      }
    });

    test('premier envoi refusé en 403 : « Rien n\'a été envoyé. » reste vrai', () async {
      await openReport();
      gateway.results.add(const ReportDeclined(ReportDecline.forbidden));
      controller().setText(demoReportText);

      await controller().send();

      expect(state().declineUnconfirmed, isFalse);
    });

    test('premier envoi refusé sans code connu : clé épuisée, texte libéré (inchangé)', () async {
      await openReport();
      gateway.results.add(const ReportRefused(ReportFailure.refused));
      controller().setText(demoReportText);

      await controller().send();

      expect(state().failure, ReportFailure.refused);
      expect(state().textLocked, isFalse);
    });
  });

  group('sans réseau : aucun envoi, rien en file', () {
    test('l\'envoi est inactif, « Envoyer » ne part pas et rien n\'est gardé', () async {
      network.online = false;
      await openReport();
      controller().setText(demoReportText);

      expect(state().online, isFalse);
      expect(state().blockedByNetwork, isTrue);
      expect(state().canSend, isFalse);
      await controller().send();

      expect(gateway.calls, isEmpty);
      expect(state().phase, ReportPhase.editing, reason: 'jamais « enregistré »');
      expect(container.read(reportedRidesProvider), isEmpty);
    });

    test('état du réseau illisible : le chauffeur n\'est pas bloqué', () async {
      network.error = StateError('illisible');

      await openReport();

      expect(state().online, isTrue);
    });

    test('perte puis retour du réseau pendant la saisie', () async {
      await openReport();
      controller().setText(demoReportText);
      expect(state().canSend, isTrue);

      network.changes.add(false);
      await settle();
      expect(state().canSend, isFalse);
      expect(state().text, demoReportText, reason: 'la saisie est gardée en mémoire');

      network.changes.add(true);
      await settle();
      expect(state().canSend, isTrue);
    });

    test('coupure pendant l\'envoi : rien n\'est gardé, la même clé repart au retour', () async {
      await openReport();
      gateway.results.add(const ReportRetry(offline: true));
      controller().setText(demoReportText);

      await controller().send();

      expect(state().phase, ReportPhase.editing);
      expect(state().online, isFalse);
      expect(state().failure, isNull, reason: 'le texte « pas de réseau » suffit');
      expect(state().textLocked, isTrue, reason: 'issue incertaine : le cœur a pu recevoir');
      expect(state().canSend, isFalse);

      network.changes.add(true);
      await settle();
      await controller().send();

      expect(gateway.calls, hasLength(2));
      expect(gateway.calls[1].key, gateway.calls[0].key);
      expect(gateway.calls[1].description, gateway.calls[0].description);
      expect(state().phase, ReportPhase.done);
    });
  });

  group('vidage du texte', () {
    test('« Revenir à la course » : texte, clé et course sont vidés', () async {
      await openReport();
      controller().setText(demoReportText);

      controller().close();

      expect(state().rideId, isNull);
      expect(state().text, '');
      expect(state().canSend, isFalse);
    });

    test('un autre parcours ouvert depuis n\'est pas vidé par la fermeture du premier', () async {
      await openReport();
      final int first = controller().session;
      await openReport();
      controller().setText('second');

      controller().close(session: first);

      expect(state().text, 'second');
    });

    test('rouvrir ne remontre jamais le texte ni la clé du parcours précédent', () async {
      await openReport();
      gateway.results.add(const ReportRetry(offline: false, failure: ReportFailure.serverBusy));
      controller().setText(demoReportText);
      await controller().send();

      await openReport();
      expect(state().text, '');
      expect(state().textLocked, isFalse);
      controller().setText(demoReportText);
      await controller().send();

      expect(gateway.calls[1].key, isNot(gateway.calls[0].key));
    });

    test('fin de session : texte, clé et courses signalées sont vidés', () async {
      await openReport();
      gateway.results.add(const ReportRetry(offline: false, failure: ReportFailure.serverBusy));
      controller().setText(demoReportText);
      await controller().send();
      final String firstKey = gateway.calls.single.key;

      container
        ..invalidate(reportControllerProvider)
        ..invalidate(reportedRidesProvider);
      expect(state().rideId, isNull);
      expect(state().text, '');
      expect(container.read(reportedRidesProvider), isEmpty);

      // Le chauffeur suivant, même course et même texte : jamais la clé du précédent.
      await openReport();
      controller().setText(demoReportText);
      await controller().send();
      expect(gateway.calls[1].key, isNot(firstKey));
    });

    test('une réponse arrivée après la fin de session est ignorée', () async {
      gateway.gate = Completer<void>();
      await openReport();
      controller().setText(demoReportText);
      final Future<void> sending = controller().send();

      container
        ..invalidate(reportControllerProvider)
        ..invalidate(reportedRidesProvider);
      // Relu tout de suite, comme `ServiceScopeListener` : le contrôleur est reconstruit.
      expect(state().rideId, isNull);
      gateway.gate!.complete();
      await sending;

      expect(state().rideId, isNull);
      expect(state().phase, ReportPhase.editing);
      expect(state().text, '');
      expect(container.read(reportedRidesProvider), isEmpty, reason: 'rien n\'est noté');
    });

    test('une réponse arrivée après la fermeture de l\'écran est ignorée', () async {
      gateway.gate = Completer<void>();
      await openReport();
      controller().setText(demoReportText);
      final Future<void> sending = controller().send();

      controller().close();
      gateway.gate!.complete();
      await sending;

      expect(state().rideId, isNull);
      expect(state().phase, ReportPhase.editing);
    });
  });

  group('journaux et stockage', () {
    test('le texte n\'apparaît dans aucun journal, aucune exception, aucun texte d\'état', () async {
      const String secret = 'TEXTE-SECRET-Awa-0777000000';
      final List<String> logs = <String>[];
      final DebugPrintCallback previousDebugPrint = debugPrint;
      final FlutterExceptionHandler? previousOnError = FlutterError.onError;
      debugPrint = (String? message, {int? wrapWidth}) => logs.add(message ?? '');
      FlutterError.onError = (FlutterErrorDetails details) => logs.add(details.toString());
      addTearDown(() {
        debugPrint = previousDebugPrint;
        FlutterError.onError = previousOnError;
      });

      await runZoned(
        () async {
          // Succès.
          await openReport();
          controller().setText(secret);
          logs.add(state().toString());
          await controller().send();
          logs.add(state().toString());

          // Refus, panne passagère, coupure, erreur interne, refus en gabarit « formulaire ».
          for (final Object outcome in <Object>[
            const ReportRefused(ReportFailure.refused, traceId: 'T-1'),
            const ReportRetry(offline: false, failure: ReportFailure.serverBusy),
            const ReportRetry(offline: true),
            StateError('panne'),
            const ReportDeclined(ReportDecline.notReportable, traceId: 'T-2'),
          ]) {
            await openReport();
            network.changes.add(true);
            await settle();
            controller().setText(secret);
            if (outcome is ReportResult) {
              gateway.results.add(outcome);
            } else {
              gateway.error = outcome;
            }
            await controller().send();
            gateway.error = null;
            logs
              ..add(state().toString())
              ..add(outcome.toString());
          }
          container.invalidate(reportControllerProvider);
        },
        zoneSpecification: ZoneSpecification(
          print: (Zone self, ZoneDelegate parent, Zone zone, String line) => logs.add(line),
        ),
      );

      expect(logs.where((String line) => line.contains(secret)), isEmpty);
      // Le test a bien parcouru les issues : une demande est partie pour chacune.
      expect(gateway.calls, hasLength(6));
    });

    test('le dossier du signalement n\'écrit rien : ni journal, ni base, ni préférences, ni file', () {
      final List<String> files = Directory('lib/features/report')
          .listSync(recursive: true)
          .whereType<File>()
          .map((File f) => f.path)
          .toList();
      expect(files, isNotEmpty);
      for (final String path in files) {
        final String source = File(path).readAsStringSync();
        for (final String forbidden in <String>[
          'print(',
          'debugPrint',
          'developer.log',
          'shared_preferences',
          'SharedPreferences',
          'drift',
          'OutboxRepository',
          'outboxRepositoryProvider',
          'enqueue',
          'Analytics',
          'File(',
          'writeAsString',
        ]) {
          expect(source.contains(forbidden), isFalse, reason: '$path : $forbidden');
        }
      }
    });
  });
}
