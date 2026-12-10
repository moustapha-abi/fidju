import 'dart:async';
import 'dart:io';

import 'package:chauffeur/features/cancel/cancel_controller.dart';
import 'package:chauffeur/features/cancel/cancel_gateway.dart';
import 'package:chauffeur/features/cancel/cancel_state.dart';
import 'package:chauffeur/features/ride/ride_controller.dart';
import 'package:chauffeur/features/ride/ride_models.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/foundation.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';

import 'cancel_fakes.dart';

void main() {
  late FakeCancelGateway gateway;
  late FakeNetworkStatus network;
  late FakeRideGateway rides;
  late ProviderContainer container;

  CancelController controller() => container.read(cancelControllerProvider.notifier);
  CancelState state() => container.read(cancelControllerProvider);

  /// Laisse les lectures asynchrones (état du réseau) se terminer.
  Future<void> settle() => Future<void>.delayed(Duration.zero);

  Future<void> openRide({DriverRide? ride}) async {
    controller().open(ride ?? demoRide());
    await settle();
  }

  setUp(() {
    gateway = FakeCancelGateway();
    network = FakeNetworkStatus();
    rides = FakeRideGateway();
    container = cancelContainer(gateway, network: network, rides: rides);
    // Le provider est gardé en vie pendant le test.
    container.listen(cancelControllerProvider, (CancelState? _, CancelState _) {});
  });

  group('ouverture', () {
    test('rappelle le statut et le lieu ; motif vide, rien n\'est envoyé', () async {
      await openRide();

      expect(state().phase, CancelPhase.editing);
      expect(state().rideId, demoRideId);
      expect(state().rideStatus, RideStatus.accepted);
      expect(state().pickupLabel, 'Boucotte, près de la pharmacie');
      expect(state().passengerName, 'Awa');
      expect(state().reason, '');
      expect(state().online, isTrue);
      expect(state().canConfirm, isFalse);
      expect(gateway.calls, isEmpty);
    });

    test('course sur place : le statut est repris', () async {
      await openRide(ride: demoRide(status: RideStatus.onSite));

      expect(state().rideStatus, RideStatus.onSite);
      expect(state().onSite, isTrue);
    });
  });

  group('motif obligatoire, de 1 à 500 caractères', () {
    test('vide : « Confirmer » ne part pas', () async {
      await openRide();

      await controller().confirm();

      expect(gateway.calls, isEmpty);
      expect(state().phase, CancelPhase.editing);
    });

    test('fait seulement d\'espaces (y compris insécables) : vide, rien ne part', () async {
      await openRide();

      for (final String blank in <String>[' ', '     ', '\n \t', '  ']) {
        controller().setReason(blank);
        expect(state().reasonEmpty, isTrue, reason: 'motif « ${blank.codeUnits} »');
        expect(state().canConfirm, isFalse);
        await controller().confirm();
      }

      expect(gateway.calls, isEmpty);
    });

    test('un caractère suffit ; le texte envoyé est le motif sans les espaces de bord', () async {
      await openRide();

      controller().setReason('  x  ');
      expect(state().canConfirm, isTrue);
      await controller().confirm();

      expect(gateway.calls.single.reason, 'x');
    });

    test('500 caractères passent, un de plus est refusé par la saisie', () async {
      await openRide();
      final String max = 'a' * cancelReasonMaxLength;

      controller().setReason(max);
      expect(state().reason.length, 500);
      controller().setReason('${max}b');
      expect(state().reason.length, 500, reason: 'la saisie est plafonnée à 500');

      await controller().confirm();
      expect(gateway.calls.single.reason, max);
    });

    test('motif modifié après un échec : l\'état efface l\'ancien échec', () async {
      await openRide();
      gateway.results.add(const CancelRefused(CancelFailure.refused));
      controller().setReason('premier');
      await controller().confirm();
      expect(state().failure, CancelFailure.refused);

      controller().setReason('second');

      expect(state().failure, isNull);
    });
  });

  group('envoi', () {
    test('succès : annulée seulement sur la réponse du cœur, motif vidé', () async {
      await openRide();
      controller().setReason(demoReason);

      await controller().confirm();

      expect(gateway.calls, hasLength(1));
      expect(gateway.calls.single.rideId, demoRideId);
      expect(gateway.calls.single.reason, demoReason);
      expect(IdempotencyKey.isValid(gateway.calls.single.key), isTrue);
      expect(state().phase, CancelPhase.done);
      expect(state().reason, '');
    });

    test('un double toucher n\'envoie qu\'une demande', () async {
      gateway.gate = Completer<void>();
      await openRide();
      controller().setReason(demoReason);

      final Future<void> first = controller().confirm();
      expect(state().phase, CancelPhase.sending);
      await controller().confirm();
      gateway.gate!.complete();
      await first;

      expect(gateway.calls, hasLength(1));
    });

    test('pendant l\'envoi, le motif ne change plus', () async {
      gateway.gate = Completer<void>();
      await openRide();
      controller().setReason(demoReason);

      final Future<void> sending = controller().confirm();
      controller().setReason('autre');
      gateway.gate!.complete();
      await sending;

      expect(gateway.calls.single.reason, demoReason);
    });

    test('409 RIDE_NOT_CANCELLABLE : « Annulation impossible », la course est relue', () async {
      await container.read(rideControllerProvider.notifier).open(demoRideId);
      expect(rides.loaded, hasLength(1));
      await openRide();
      gateway.results.add(const CancelNotCancellable(traceId: 'DEMO-TRACE-0042'));
      controller().setReason(demoReason);

      await controller().confirm();
      await settle();

      expect(state().phase, CancelPhase.notCancellable);
      expect(state().traceId, 'DEMO-TRACE-0042');
      expect(state().reason, '');
      expect(rides.loaded, hasLength(2), reason: 'l\'app relit la course');
    });

    test('refus définitif : la saisie reste, un nouvel essai a une nouvelle clé', () async {
      await openRide();
      gateway.results.add(const CancelRefused(CancelFailure.notFound, traceId: 'T-1'));
      controller().setReason(demoReason);

      await controller().confirm();

      expect(state().phase, CancelPhase.editing);
      expect(state().failure, CancelFailure.notFound);
      expect(state().traceId, 'T-1');
      expect(state().reason, demoReason);

      await controller().confirm();
      expect(gateway.calls, hasLength(2));
      expect(gateway.calls[1].key, isNot(gateway.calls[0].key));
    });

    test('erreur interne : rien n\'est affirmé, la clé est gardée', () async {
      await openRide();
      gateway.error = StateError('panne');
      controller().setReason(demoReason);

      await controller().confirm();

      expect(state().phase, CancelPhase.editing);
      expect(state().failure, CancelFailure.unexpected);
      expect(state().reasonLocked, isTrue);
      gateway.error = null;
      await controller().confirm();
      expect(gateway.calls, hasLength(2));
      expect(gateway.calls[1].key, gateway.calls[0].key);
      expect(state().phase, CancelPhase.done);
    });

    test('panne passagère du cœur : même clé au renvoi', () async {
      await openRide();
      gateway.results.add(const CancelRetry(offline: false, failure: CancelFailure.serverBusy));
      controller().setReason(demoReason);

      await controller().confirm();
      expect(state().phase, CancelPhase.editing);
      expect(state().failure, CancelFailure.serverBusy);
      expect(state().online, isTrue);

      await controller().confirm();

      expect(gateway.calls, hasLength(2));
      expect(gateway.calls[1].key, gateway.calls[0].key);
      expect(gateway.calls[1].reason, gateway.calls[0].reason);
      expect(state().phase, CancelPhase.done);
    });

    test('issue incertaine : le motif est verrouillé, le renvoi repart avec le même motif et la même clé', () async {
      await openRide();
      gateway.results.add(const CancelRetry(offline: false, failure: CancelFailure.serverBusy));
      controller().setReason('premier motif');
      await controller().confirm();
      expect(state().reasonLocked, isTrue);

      controller().setReason('second motif');
      expect(state().reason, 'premier motif');
      await controller().confirm();

      expect(gateway.calls[1].reason, 'premier motif');
      expect(gateway.calls[1].key, gateway.calls[0].key);
    });

    test('refus définitif : le motif se débloque', () async {
      await openRide();
      gateway.results.add(const CancelRefused(CancelFailure.refused));
      controller().setReason('premier');
      await controller().confirm();
      expect(state().reasonLocked, isFalse);

      controller().setReason('second');
      expect(state().reason, 'second');
    });
  });

  group('sans réseau : aucun envoi, rien en file', () {
    test('le bouton est inactif, « Confirmer » ne part pas et rien n\'est mis en file', () async {
      network.online = false;
      await openRide();
      controller().setReason(demoReason);

      expect(state().online, isFalse);
      expect(state().blockedByNetwork, isTrue);
      expect(state().canConfirm, isFalse);
      await controller().confirm();

      expect(gateway.calls, isEmpty);
      expect(state().phase, CancelPhase.editing, reason: 'jamais « envoyée »');
      // La course n'a reçu aucune action : l'annulation n'a pas de file locale.
      expect(rides.performed, isEmpty);
      expect(rides.pending, isNull);
    });

    test('état du réseau illisible : le chauffeur n\'est pas bloqué', () async {
      network.error = StateError('illisible');

      await openRide();

      expect(state().online, isTrue);
    });

    test('perte puis retour du réseau pendant la saisie', () async {
      await openRide();
      controller().setReason(demoReason);
      expect(state().canConfirm, isTrue);

      network.changes.add(false);
      await settle();
      expect(state().canConfirm, isFalse);
      expect(state().reason, demoReason, reason: 'la saisie est gardée en mémoire');

      network.changes.add(true);
      await settle();
      expect(state().canConfirm, isTrue);
    });

    test('coupure pendant l\'envoi : la demande n\'est pas gardée, la même clé repart au retour', () async {
      await openRide();
      gateway.results.add(const CancelRetry(offline: true));
      controller().setReason(demoReason);

      await controller().confirm();

      expect(state().phase, CancelPhase.editing);
      expect(state().online, isFalse);
      expect(state().failure, isNull, reason: 'le texte « pas de réseau » suffit');
      expect(state().reasonLocked, isTrue, reason: 'issue incertaine : le cœur a pu recevoir');
      expect(state().canConfirm, isFalse);

      network.changes.add(true);
      await settle();
      await controller().confirm();

      expect(gateway.calls, hasLength(2));
      expect(gateway.calls[1].key, gateway.calls[0].key);
      expect(state().phase, CancelPhase.done);
    });
  });

  group('vidage du motif', () {
    test('« Revenir à la course » : motif, clé et course sont vidés', () async {
      await openRide();
      controller().setReason(demoReason);

      controller().close();

      expect(state().rideId, isNull);
      expect(state().reason, '');
      expect(state().canConfirm, isFalse);
    });

    test('un autre parcours ouvert depuis n\'est pas vidé par la fermeture du premier', () async {
      await openRide();
      final int first = controller().session;
      await openRide();
      controller().setReason('second');

      controller().close(session: first);

      expect(state().reason, 'second');
    });

    test('fin de session : le motif et la clé sont vidés', () async {
      await openRide();
      gateway.results.add(const CancelRetry(offline: false, failure: CancelFailure.serverBusy));
      controller().setReason(demoReason);
      await controller().confirm();
      final String firstKey = gateway.calls.single.key;

      container.invalidate(cancelControllerProvider);
      expect(state().rideId, isNull);
      expect(state().reason, '');

      // Le chauffeur suivant, même course et même motif : jamais la clé du précédent.
      await openRide();
      controller().setReason(demoReason);
      await controller().confirm();
      expect(gateway.calls[1].key, isNot(firstKey));
    });

    test('une réponse arrivée après la fin de session est ignorée', () async {
      gateway.gate = Completer<void>();
      await openRide();
      controller().setReason(demoReason);
      final Future<void> sending = controller().confirm();

      container.invalidate(cancelControllerProvider);
      // Relu tout de suite, comme `ServiceScopeListener` : le contrôleur est reconstruit.
      expect(state().rideId, isNull);
      gateway.gate!.complete();
      await sending;

      expect(state().rideId, isNull);
      expect(state().phase, CancelPhase.editing);
      expect(state().reason, '');
    });
  });

  group('journaux', () {
    test('le motif n\'apparaît dans aucun journal, aucune exception, aucun texte d\'état', () async {
      const String secret = 'MOTIF-SECRET-Awa-0777000000';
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
          await openRide();
          controller().setReason(secret);
          await controller().confirm();
          logs.add(state().toString());

          // Refus définitif, panne passagère, coupure, erreur interne, course non annulable.
          for (final Object outcome in <Object>[
            const CancelRefused(CancelFailure.refused, traceId: 'T-1'),
            const CancelRetry(offline: false, failure: CancelFailure.serverBusy),
            const CancelRetry(offline: true),
            StateError('panne'),
            const CancelNotCancellable(traceId: 'T-2'),
          ]) {
            await openRide();
            network.changes.add(true);
            await settle();
            controller().setReason(secret);
            if (outcome is CancelResult) {
              gateway.results.add(outcome);
            } else {
              gateway.error = outcome;
            }
            await controller().confirm();
            gateway.error = null;
            logs
              ..add(state().toString())
              ..add(outcome.toString());
          }
          container.invalidate(cancelControllerProvider);
        },
        zoneSpecification: ZoneSpecification(
          print: (Zone self, ZoneDelegate parent, Zone zone, String line) => logs.add(line),
        ),
      );

      expect(logs.where((String line) => line.contains(secret)), isEmpty);
      // Le test a bien parcouru les issues : une demande est partie pour chacune.
      expect(gateway.calls, hasLength(6));
    });

    test('le dossier de l\'annulation n\'écrit rien : ni journal, ni base, ni préférences, ni file', () {
      final List<String> files = Directory('lib/features/cancel')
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
        ]) {
          expect(source.contains(forbidden), isFalse, reason: '$path : $forbidden');
        }
      }
    });
  });
}
