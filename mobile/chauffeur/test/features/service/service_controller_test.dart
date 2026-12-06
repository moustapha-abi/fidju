import 'dart:async';

import 'package:chauffeur/features/service/close_controller.dart';
import 'package:chauffeur/features/service/close_state.dart';
import 'package:chauffeur/features/service/service_controller.dart';
import 'package:chauffeur/features/service/service_state.dart';
import 'package:chauffeur/features/service/shift_gateway.dart';
import 'package:chauffeur/features/service/shift_models.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';

import 'service_fakes.dart';

void main() {
  setUpAll(DakarTime.ensureInitialized);

  /// Conteneur dont le chargement du démarrage est terminé.
  Future<ProviderContainer> started(FakeShiftGateway gateway) async {
    final ProviderContainer container = serviceContainer(gateway);
    container.read(serviceControllerProvider);
    await pumpEventQueue();
    return container;
  }

  ServiceController controllerOf(ProviderContainer c) => c.read(serviceControllerProvider.notifier);
  ServiceState stateOf(ProviderContainer c) => c.read(serviceControllerProvider);

  /// Passe le contrôle et arrive à la saisie du kilométrage.
  void reachOdometer(ProviderContainer c) {
    final ServiceController controller = controllerOf(c);
    controller.startOpening();
    for (final ChecklistPoint point in ChecklistPoint.values) {
      controller.togglePoint(point);
    }
    controller.confirmChecklist();
    expect(stateOf(c).phase, ServicePhase.odometer);
  }

  Future<void> enter(ProviderContainer c, String digits) async {
    for (final String d in digits.split('')) {
      controllerOf(c).typeDigit(d);
    }
  }

  group('démarrage', () {
    test('sans service ouvert : accueil « Hors service » avec véhicule et dernier relevé', () async {
      final ProviderContainer c = await started(FakeShiftGateway());

      expect(stateOf(c).phase, ServicePhase.offDuty);
      expect(stateOf(c).context.tablet.vehicle?.plateNumber, 'DEMO-ZG-02');
      expect(stateOf(c).context.tablet.lastOdometerKm, demoLastKm);
      expect(stateOf(c).contextUnavailable, isFalse);
    });

    test('service déjà ouvert (retrouvé après un redémarrage) : « Disponible »', () async {
      final ProviderContainer c = await started(
        FakeShiftGateway(context: ServiceContext(openShift: demoShift())),
      );

      expect(stateOf(c).phase, ServicePhase.available);
      expect(stateOf(c).shift?.startOdometerKm, 12486);
    });

    test('sans réseau : accueil préparé, véhicule et dernier relevé inconnus', () async {
      final ProviderContainer c = await started(
        FakeShiftGateway()..loadError = const NetworkUnavailable(NetworkFailure.unreachable),
      );

      expect(stateOf(c).phase, ServicePhase.offDuty);
      expect(stateOf(c).contextUnavailable, isTrue);
      expect(stateOf(c).context.tablet.lastOdometerKm, isNull);
    });

    test('lecture refusée par le cœur : écran d\'échec, rien d\'affirmé, puis réessai', () async {
      final FakeShiftGateway gateway = FakeShiftGateway()
        ..loadError = const ApiProblem(status: 403, code: 'TABLET_REVOKED', traceId: 'trace-1');
      final ProviderContainer c = await started(gateway);

      expect(stateOf(c).phase, ServicePhase.loadFailed);
      expect(stateOf(c).failure, ServiceFailure.tabletRefused);
      expect(stateOf(c).traceId, 'trace-1');

      gateway.loadError = null;
      await controllerOf(c).reload();
      expect(stateOf(c).phase, ServicePhase.offDuty);
      expect(gateway.loadCount, 2);
    });

    test('réponse illisible : écran d\'échec, rien d\'affirmé', () async {
      final ProviderContainer c = await started(
        FakeShiftGateway()..loadError = const UnexpectedShiftResponse(),
      );

      expect(stateOf(c).phase, ServicePhase.loadFailed);
      expect(stateOf(c).failure, ServiceFailure.unexpected);
    });
  });

  group('contrôle avant service (ADR 0060, point 1)', () {
    test('aucun point n\'est coché d\'office et « Tout est en ordre » est sans effet', () async {
      final ProviderContainer c = await started(FakeShiftGateway());
      controllerOf(c).startOpening();

      expect(stateOf(c).phase, ServicePhase.checklist);
      expect(stateOf(c).checked, isEmpty);
      expect(stateOf(c).allChecked, isFalse);

      controllerOf(c).confirmChecklist();
      expect(stateOf(c).phase, ServicePhase.checklist);
    });

    test('trois points sur quatre ne suffisent pas ; le quatrième ouvre le kilométrage', () async {
      final ProviderContainer c = await started(FakeShiftGateway());
      controllerOf(c).startOpening();
      controllerOf(c).togglePoint(ChecklistPoint.tiresAndBrakes);
      controllerOf(c).togglePoint(ChecklistPoint.lightsAndHorn);
      controllerOf(c).togglePoint(ChecklistPoint.cleanCabin);

      controllerOf(c).confirmChecklist();
      expect(stateOf(c).phase, ServicePhase.checklist);
      expect(stateOf(c).checked, hasLength(3));

      controllerOf(c).togglePoint(ChecklistPoint.phoneMountedAndPowered);
      expect(stateOf(c).allChecked, isTrue);
      controllerOf(c).confirmChecklist();
      expect(stateOf(c).phase, ServicePhase.odometer);
    });

    test('toucher un point deux fois retire sa marque', () async {
      final ProviderContainer c = await started(FakeShiftGateway());
      controllerOf(c).startOpening();
      controllerOf(c).togglePoint(ChecklistPoint.cleanCabin);
      controllerOf(c).togglePoint(ChecklistPoint.cleanCabin);

      expect(stateOf(c).checked, isEmpty);
    });

    test('un nouveau contrôle repart de zéro après un abandon', () async {
      final ProviderContainer c = await started(FakeShiftGateway());
      controllerOf(c).startOpening();
      controllerOf(c).togglePoint(ChecklistPoint.cleanCabin);
      controllerOf(c).cancelOpening();
      expect(stateOf(c).phase, ServicePhase.offDuty);

      controllerOf(c).startOpening();
      expect(stateOf(c).checked, isEmpty);
    });

    test('les quatre points sont ceux de la maquette et du backlog', () {
      expect(ChecklistPoint.values, hasLength(4));
    });
  });

  group('kilométrage', () {
    test('les chiffres s\'ajoutent, s\'effacent, sans zéro de tête ni plus de 7 chiffres', () async {
      final ProviderContainer c = await started(FakeShiftGateway());
      reachOdometer(c);

      await enter(c, '0');
      await enter(c, '7');
      expect(stateOf(c).odometerDigits, '7');
      await enter(c, '12345678');
      expect(stateOf(c).odometerDigits, hasLength(odometerMaxDigits));
      controllerOf(c).eraseDigit();
      expect(stateOf(c).odometerDigits, hasLength(odometerMaxDigits - 1));
      controllerOf(c).typeDigit('a');
      controllerOf(c).typeDigit('12');
      expect(stateOf(c).odometerDigits, hasLength(odometerMaxDigits - 1));
    });

    test('validation sans chiffre : erreur locale, rien n\'est envoyé', () async {
      final FakeShiftGateway gateway = FakeShiftGateway();
      final ProviderContainer c = await started(gateway);
      reachOdometer(c);

      await controllerOf(c).validateOdometer();

      expect(stateOf(c).phase, ServicePhase.odometer);
      expect(stateOf(c).failure, ServiceFailure.odometerMissing);
      expect(gateway.openedWith, isEmpty);
    });
  });

  group('avertissement de relevé élevé (ADR 0060, point 2)', () {
    test('écart de 300 km exactement : aucun avertissement, ouverture envoyée', () async {
      final FakeShiftGateway gateway = FakeShiftGateway();
      final ProviderContainer c = await started(gateway);
      reachOdometer(c);
      await enter(c, '${demoLastKm + 300}');

      await controllerOf(c).validateOdometer();

      expect(stateOf(c).phase, ServicePhase.available);
      expect(gateway.openedWith, <int>[demoLastKm + 300]);
    });

    test('écart de 301 km : avertissement avec dernier relevé, relevé saisi et écart, rien d\'envoyé', () async {
      final FakeShiftGateway gateway = FakeShiftGateway();
      final ProviderContainer c = await started(gateway);
      reachOdometer(c);
      await enter(c, '${demoLastKm + 301}');

      await controllerOf(c).validateOdometer();

      expect(stateOf(c).phase, ServicePhase.odometerWarning);
      expect(stateOf(c).context.tablet.lastOdometerKm, demoLastKm);
      expect(stateOf(c).odometerKm, demoLastKm + 301);
      expect(stateOf(c).odometerGapKm, 301);
      expect(gateway.openedWith, isEmpty);
    });

    test('« Corriger » revient à la saisie, relevé conservé, rien d\'envoyé', () async {
      final FakeShiftGateway gateway = FakeShiftGateway();
      final ProviderContainer c = await started(gateway);
      reachOdometer(c);
      await enter(c, '92480');
      await controllerOf(c).validateOdometer();

      controllerOf(c).correctOdometer();

      expect(stateOf(c).phase, ServicePhase.odometer);
      expect(stateOf(c).odometerDigits, '92480');
      expect(gateway.openedWith, isEmpty);
    });

    test('« C\'est bien ça » envoie le relevé tel quel : il n\'est pas refusé', () async {
      final FakeShiftGateway gateway = FakeShiftGateway();
      final ProviderContainer c = await started(gateway);
      reachOdometer(c);
      await enter(c, '92480');
      await controllerOf(c).validateOdometer();

      await controllerOf(c).confirmHighOdometer();

      expect(gateway.openedWith, <int>[92480]);
      expect(stateOf(c).phase, ServicePhase.available);
    });

    test('après « Corriger » et une nouvelle saisie élevée, l\'avertissement revient', () async {
      final FakeShiftGateway gateway = FakeShiftGateway();
      final ProviderContainer c = await started(gateway);
      reachOdometer(c);
      await enter(c, '92480');
      await controllerOf(c).validateOdometer();
      controllerOf(c).correctOdometer();
      controllerOf(c).eraseDigit();
      await enter(c, '9');

      await controllerOf(c).validateOdometer();

      expect(stateOf(c).phase, ServicePhase.odometerWarning);
      expect(gateway.openedWith, isEmpty);
    });

    test('relevé inférieur au dernier : pas d\'avertissement, la décision revient au cœur', () async {
      final FakeShiftGateway gateway = FakeShiftGateway()
        ..answer = ((int km) => const ShiftRefused(ServiceFailure.odometerInvalid));
      final ProviderContainer c = await started(gateway);
      reachOdometer(c);
      await enter(c, '12400');

      await controllerOf(c).validateOdometer();

      expect(gateway.openedWith, <int>[12400]);
      expect(stateOf(c).phase, ServicePhase.odometer);
      expect(stateOf(c).failure, ServiceFailure.odometerInvalid);
      expect(stateOf(c).odometerDigits, '12400');
    });

    test('dernier relevé inconnu : aucun avertissement possible, l\'ouverture est envoyée', () async {
      final FakeShiftGateway gateway = FakeShiftGateway(
        context: const ServiceContext(tablet: TabletInfo(vehicle: demoVehicle)),
      );
      final ProviderContainer c = await started(gateway);
      reachOdometer(c);
      await enter(c, '999999');

      await controllerOf(c).validateOdometer();

      expect(gateway.openedWith, <int>[999999]);
      expect(stateOf(c).phase, ServicePhase.available);
    });
  });

  group('ouverture du service', () {
    test('succès : l\'heure de l\'action et le relevé partent, puis « Disponible »', () async {
      final FakeShiftGateway gateway = FakeShiftGateway();
      final ProviderContainer c = await started(gateway);
      reachOdometer(c);
      await enter(c, '12486');

      await controllerOf(c).validateOdometer();

      expect(stateOf(c).phase, ServicePhase.available);
      expect(stateOf(c).shift?.id, demoShift().id);
      expect(gateway.openedWith, <int>[12486]);
      expect(gateway.openedAt, <DateTime>[demoNow]);
    });

    test('envoi en cours : l\'état le dit, un second appui n\'envoie rien de plus', () async {
      final FakeShiftGateway gateway = FakeShiftGateway()..gate = Completer<void>();
      final ProviderContainer c = await started(gateway);
      reachOdometer(c);
      await enter(c, '12486');

      final Future<void> first = controllerOf(c).validateOdometer();
      await pumpEventQueue();
      expect(stateOf(c).phase, ServicePhase.sending);
      await controllerOf(c).validateOdometer();
      expect(gateway.openedWith, hasLength(1));

      gateway.gate!.complete();
      await first;
      expect(stateOf(c).phase, ServicePhase.available);
    });

    test('échec réseau : ouverture seulement enregistrée, jamais « Disponible »', () async {
      final FakeShiftGateway gateway = FakeShiftGateway()..answer = ((int km) => const ShiftQueued('k1'));
      final ProviderContainer c = await started(gateway);
      reachOdometer(c);
      await enter(c, '12486');

      await controllerOf(c).validateOdometer();

      expect(stateOf(c).phase, ServicePhase.queued);
      expect(stateOf(c).shift, isNull);
    });

    test('ouverture en file puis acceptée au retour du réseau : « Disponible »', () async {
      final FakeShiftGateway gateway = FakeShiftGateway()..answer = ((int km) => const ShiftQueued('k1'));
      final ProviderContainer c = await started(gateway);
      reachOdometer(c);
      await enter(c, '12486');
      await controllerOf(c).validateOdometer();

      gateway.emit('k1', ShiftOpened(demoShift()));
      await pumpEventQueue();

      expect(stateOf(c).phase, ServicePhase.available);
    });

    test('ouverture en file puis refusée : le refus est affiché, pas « Disponible »', () async {
      final FakeShiftGateway gateway = FakeShiftGateway()..answer = ((int km) => const ShiftQueued('k1'));
      final ProviderContainer c = await started(gateway);
      reachOdometer(c);
      await enter(c, '12486');
      await controllerOf(c).validateOdometer();

      gateway.emit('k1', const ShiftRefused(ServiceFailure.vehicleInShift, traceId: 't-9'));
      await pumpEventQueue();

      expect(stateOf(c).phase, ServicePhase.refused);
      expect(stateOf(c).failure, ServiceFailure.vehicleInShift);
      expect(stateOf(c).traceId, 't-9');
    });

    test('un résultat tardif sans ouverture en file est ignoré', () async {
      final FakeShiftGateway gateway = FakeShiftGateway();
      final ProviderContainer c = await started(gateway);

      gateway.emit('k1', ShiftOpened(demoShift()));
      await pumpEventQueue();

      expect(stateOf(c).phase, ServicePhase.offDuty);
    });

    test('en attente, « Actualiser » retrouve le service si le cœur l\'a ouvert', () async {
      final FakeShiftGateway gateway = FakeShiftGateway()..answer = ((int km) => const ShiftQueued('k1'));
      final ProviderContainer c = await started(gateway);
      reachOdometer(c);
      await enter(c, '12486');
      await controllerOf(c).validateOdometer();

      await controllerOf(c).reload();
      expect(stateOf(c).phase, ServicePhase.queued);

      gateway.context = ServiceContext(openShift: demoShift());
      await controllerOf(c).reload();
      expect(stateOf(c).phase, ServicePhase.available);
    });

    test('en attente, une lecture impossible laisse l\'ouverture en attente', () async {
      final FakeShiftGateway gateway = FakeShiftGateway()..answer = ((int km) => const ShiftQueued('k1'));
      final ProviderContainer c = await started(gateway);
      reachOdometer(c);
      await enter(c, '12486');
      await controllerOf(c).validateOdometer();

      gateway.loadError = const NetworkUnavailable(NetworkFailure.timeout);
      await controllerOf(c).reload();

      expect(stateOf(c).phase, ServicePhase.queued);
    });

    test('erreur du cœur autre que le relevé : écran de refus, puis retour à la saisie', () async {
      final FakeShiftGateway gateway = FakeShiftGateway()
        ..answer = ((int km) => const ShiftRefused(ServiceFailure.vehicleNotAvailable, traceId: 't-1'));
      final ProviderContainer c = await started(gateway);
      reachOdometer(c);
      await enter(c, '12486');

      await controllerOf(c).validateOdometer();

      expect(stateOf(c).phase, ServicePhase.refused);
      expect(stateOf(c).failure, ServiceFailure.vehicleNotAvailable);
      expect(stateOf(c).traceId, 't-1');
      expect(stateOf(c).shift, isNull);

      controllerOf(c).retryAfterRefusal();
      expect(stateOf(c).phase, ServicePhase.odometer);
      expect(stateOf(c).odometerDigits, '12486');
      expect(stateOf(c).failure, isNull);
    });

    test('erreur interne de l\'accès au cœur : état incertain, ni ouvert ni refusé', () async {
      final FakeShiftGateway gateway = FakeShiftGateway()..openError = StateError('panne');
      final ProviderContainer c = await started(gateway);
      reachOdometer(c);
      await enter(c, '12486');

      await controllerOf(c).validateOdometer();

      expect(stateOf(c).phase, ServicePhase.uncertain);
      expect(stateOf(c).failure, isNull);
      expect(stateOf(c).shift, isNull);
    });

    test('« Annuler » après un refus revient à l\'accueil, rien n\'est conservé', () async {
      final FakeShiftGateway gateway = FakeShiftGateway()
        ..answer = ((int km) => const ShiftRefused(ServiceFailure.refused));
      final ProviderContainer c = await started(gateway);
      reachOdometer(c);
      await enter(c, '12486');
      await controllerOf(c).validateOdometer();

      controllerOf(c).cancelOpening();

      expect(stateOf(c).phase, ServicePhase.offDuty);
      expect(stateOf(c).odometerDigits, isEmpty);
      expect(stateOf(c).failure, isNull);
    });
  });

  group('ouverture restée en file avant un redémarrage', () {
    test('service non ouvert et ouverture en file : « enregistrée sur le téléphone », suivi rétabli', () async {
      final FakeShiftGateway gateway = FakeShiftGateway()..pendingKey = 'cle-ouverture';
      final ProviderContainer c = await started(gateway);

      expect(stateOf(c).phase, ServicePhase.queued);
      expect(stateOf(c).shift, isNull);
      expect(gateway.openedWith, isEmpty, reason: 'aucune seconde ouverture envoyée');
      // Aucune nouvelle demande n'est proposée tant que celle-ci attend.
      controllerOf(c).startOpening();
      expect(stateOf(c).phase, ServicePhase.queued);
    });

    test('sans réseau au démarrage : ouverture en file retrouvée aussi', () async {
      final FakeShiftGateway gateway = FakeShiftGateway()
        ..loadError = const NetworkUnavailable(NetworkFailure.unreachable)
        ..pendingKey = 'cle-ouverture';
      final ProviderContainer c = await started(gateway);

      expect(stateOf(c).phase, ServicePhase.queued);
      expect(stateOf(c).contextUnavailable, isTrue);
      controllerOf(c).startOpening();
      expect(stateOf(c).phase, ServicePhase.queued);
    });

    test('l\'acceptation tardive de l\'ouverture retrouvée : « Disponible »', () async {
      final FakeShiftGateway gateway = FakeShiftGateway()..pendingKey = 'cle-ouverture';
      final ProviderContainer c = await started(gateway);

      gateway.emit('cle-ouverture', ShiftOpened(demoShift()));
      await pumpEventQueue();

      expect(stateOf(c).phase, ServicePhase.available);
      expect(stateOf(c).shift?.startOdometerKm, 12486);
    });

    test('le refus tardif de l\'ouverture retrouvée : refus affiché', () async {
      final FakeShiftGateway gateway = FakeShiftGateway()..pendingKey = 'cle-ouverture';
      final ProviderContainer c = await started(gateway);

      gateway.emit('cle-ouverture', const ShiftRefused(ServiceFailure.vehicleInShift, traceId: 't-1'));
      await pumpEventQueue();

      expect(stateOf(c).phase, ServicePhase.refused);
      expect(stateOf(c).failure, ServiceFailure.vehicleInShift);
      expect(stateOf(c).traceId, 't-1');
    });

    test('le résultat d\'une autre action est ignoré', () async {
      final FakeShiftGateway gateway = FakeShiftGateway()..pendingKey = 'cle-ouverture';
      final ProviderContainer c = await started(gateway);

      gateway.emit('cle-autre-action', ShiftOpened(demoShift()));
      await pumpEventQueue();

      expect(stateOf(c).phase, ServicePhase.queued);
    });

    test('aucune ouverture en file : « Hors service »', () async {
      final ProviderContainer c = await started(FakeShiftGateway());

      expect(stateOf(c).phase, ServicePhase.offDuty);
    });

    test('service déjà ouvert : « Disponible », même avec une clé restée en file', () async {
      final ProviderContainer c = await started(
        FakeShiftGateway(context: ServiceContext(openShift: demoShift()))..pendingKey = 'cle-ouverture',
      );

      expect(stateOf(c).phase, ServicePhase.available);
    });

    test('acceptée pendant la lecture du cœur (204 puis ouverture, clé partie de la file) : « Disponible »', () async {
      final FakeShiftGateway gateway = FakeShiftGateway()..pendingKey = 'cle-ouverture';
      gateway.onLoad = (int call) async {
        // Le cœur a répondu « pas de service », puis l'ouverture est acceptée.
        gateway.pendingKey = null;
        gateway.emit('cle-ouverture', ShiftOpened(demoShift()));
        await Future<void>.delayed(Duration.zero);
      };
      final ProviderContainer c = await started(gateway);

      expect(stateOf(c).phase, ServicePhase.available);
      expect(stateOf(c).shift?.startOdometerKm, 12486);
      expect(stateOf(c).context.tablet.vehicle?.plateNumber, 'DEMO-ZG-02');
      expect(gateway.openedWith, isEmpty);
    });

    test('refusée pendant la lecture du cœur : refus affiché, pas « Hors service »', () async {
      final FakeShiftGateway gateway = FakeShiftGateway()..pendingKey = 'cle-ouverture';
      gateway.onLoad = (int call) async {
        gateway.pendingKey = null;
        gateway.emit('cle-ouverture', const ShiftRefused(ServiceFailure.vehicleInShift, traceId: 't-2'));
        await Future<void>.delayed(Duration.zero);
      };
      final ProviderContainer c = await started(gateway);

      expect(stateOf(c).phase, ServicePhase.refused);
      expect(stateOf(c).failure, ServiceFailure.vehicleInShift);
    });

    test('clé partie de la file sans résultat vu, service ouvert à la relecture : « Disponible »', () async {
      final FakeShiftGateway gateway = FakeShiftGateway()..pendingKey = 'cle-ouverture';
      gateway.onLoad = (int call) async {
        if (call != 1) return;
        gateway.pendingKey = null;
        gateway.context = ServiceContext(openShift: demoShift());
      };
      final ProviderContainer c = await started(gateway);

      expect(stateOf(c).phase, ServicePhase.available);
      expect(gateway.loadCount, 2, reason: 'une seule relecture du service');
    });

    test('clé partie de la file sans résultat ni service ouvert : état « non envoyée », pas « Hors service »', () async {
      final FakeShiftGateway gateway = FakeShiftGateway()..pendingKey = 'cle-ouverture';
      gateway.onLoad = (int call) async {
        if (call == 1) gateway.pendingKey = null;
      };
      final ProviderContainer c = await started(gateway);

      expect(stateOf(c).phase, ServicePhase.expired);
      expect(gateway.loadCount, 2);
      expect(gateway.openedWith, isEmpty);
    });

    test('clé partie de la file et relecture impossible : l\'attente reste affichée', () async {
      final FakeShiftGateway gateway = FakeShiftGateway()..pendingKey = 'cle-ouverture';
      gateway.onLoad = (int call) async {
        if (call == 1) {
          gateway.pendingKey = null;
        } else {
          throw StateError('lecture impossible');
        }
      };
      final ProviderContainer c = await started(gateway);

      expect(stateOf(c).phase, ServicePhase.queued);
    });

    test('sans clé au départ : une seule lecture, « Hors service » (inchangé)', () async {
      final FakeShiftGateway gateway = FakeShiftGateway();
      final ProviderContainer c = await started(gateway);

      expect(stateOf(c).phase, ServicePhase.offDuty);
      expect(gateway.loadCount, 1);
    });

    test('file locale illisible : accueil « Hors service », sans échec', () async {
      final ProviderContainer c = await started(FakeShiftGateway()..pendingError = StateError('base illisible'));

      expect(stateOf(c).phase, ServicePhase.offDuty);
    });
  });

  group('résultats tardifs et état incertain', () {
    Future<(FakeShiftGateway, ProviderContainer)> queuedOpening() async {
      final FakeShiftGateway gateway = FakeShiftGateway()..answer = ((int km) => const ShiftQueued('cle-ouverture'));
      final ProviderContainer c = await started(gateway);
      reachOdometer(c);
      await enter(c, '12486');
      await controllerOf(c).validateOdometer();
      expect(stateOf(c).phase, ServicePhase.queued);
      return (gateway, c);
    }

    test('le refus d\'une autre action est ignoré : l\'ouverture reste en attente', () async {
      final (FakeShiftGateway gateway, ProviderContainer c) = await queuedOpening();

      gateway.emit('cle-autre-action', const ShiftRefused(ServiceFailure.refused));
      gateway.emit('cle-autre-action', ShiftOpened(demoShift()));
      await pumpEventQueue();

      expect(stateOf(c).phase, ServicePhase.queued);
    });

    test('le refus de l\'ouverture elle-même est retenu', () async {
      final (FakeShiftGateway gateway, ProviderContainer c) = await queuedOpening();

      gateway.emit('cle-ouverture', const ShiftRefused(ServiceFailure.vehicleInShift));
      await pumpEventQueue();

      expect(stateOf(c).phase, ServicePhase.refused);
    });

    test('réponse illisible : état incertain, « Actualiser » relit le service', () async {
      final FakeShiftGateway gateway = FakeShiftGateway()..answer = ((int km) => const ShiftUnknown());
      final ProviderContainer c = await started(gateway);
      reachOdometer(c);
      await enter(c, '12486');

      await controllerOf(c).validateOdometer();
      expect(stateOf(c).phase, ServicePhase.uncertain);
      expect(stateOf(c).shift, isNull);

      gateway.context = ServiceContext(openShift: demoShift());
      await controllerOf(c).reload();
      expect(stateOf(c).phase, ServicePhase.available);
    });

    test('échec de lecture au démarrage : ni refus ni nouvelle ouverture, relecture seulement', () async {
      final FakeShiftGateway gateway = FakeShiftGateway()..loadError = StateError('illisible');
      final ProviderContainer c = await started(gateway);

      expect(stateOf(c).phase, ServicePhase.loadFailed);
      expect(gateway.openedWith, isEmpty);
    });

    test('à l\'entrée de la saisie, le dernier relevé est relu', () async {
      final FakeShiftGateway gateway = FakeShiftGateway();
      final ProviderContainer c = await started(gateway);
      gateway.context = const ServiceContext(
        tablet: TabletInfo(vehicle: demoVehicle, lastOdometerKm: 20000),
      );

      reachOdometer(c);
      await pumpEventQueue();

      expect(stateOf(c).context.tablet.lastOdometerKm, 20000);
      expect(gateway.loadCount, 2);
    });

    test('relecture impossible à l\'entrée de la saisie : le relevé connu est gardé', () async {
      final FakeShiftGateway gateway = FakeShiftGateway();
      final ProviderContainer c = await started(gateway);
      gateway.loadError = const NetworkUnavailable(NetworkFailure.unreachable);

      reachOdometer(c);
      await pumpEventQueue();

      expect(stateOf(c).phase, ServicePhase.odometer);
      expect(stateOf(c).context.tablet.lastOdometerKm, demoLastKm);
    });

    test('relevé corrigé pendant la relecture : la validation attend, l\'avertissement suit la nouvelle valeur', () async {
      final FakeShiftGateway gateway = FakeShiftGateway();
      final ProviderContainer c = await started(gateway);
      // Le dernier relevé a été corrigé de 12 480 à 10 000 km au back-office.
      gateway
        ..loadGate = Completer<void>()
        ..context = const ServiceContext(tablet: TabletInfo(vehicle: demoVehicle, lastOdometerKm: 10000));
      reachOdometer(c);
      await enter(c, '10100');

      final Future<void> validation = controllerOf(c).validateOdometer();
      await pumpEventQueue();
      // Relecture en cours : rien n'est décidé, rien n'est envoyé.
      expect(stateOf(c).phase, ServicePhase.odometer);
      expect(gateway.openedWith, isEmpty);

      gateway.loadGate!.complete();
      await validation;

      expect(stateOf(c).context.tablet.lastOdometerKm, 10000);
      expect(stateOf(c).phase, ServicePhase.available, reason: '10 100 km : 100 km d\'écart, pas d\'avertissement');
      expect(gateway.openedWith, <int>[10100]);
    });

    test('relevé abaissé pendant la relecture : un écart devenu élevé avertit avant tout envoi', () async {
      final FakeShiftGateway gateway = FakeShiftGateway();
      final ProviderContainer c = await started(gateway);
      gateway
        ..loadGate = Completer<void>()
        ..context = const ServiceContext(tablet: TabletInfo(vehicle: demoVehicle, lastOdometerKm: 10000));
      reachOdometer(c);
      await enter(c, '12500');

      final Future<void> validation = controllerOf(c).validateOdometer();
      await pumpEventQueue();
      gateway.loadGate!.complete();
      await validation;

      expect(stateOf(c).phase, ServicePhase.odometerWarning);
      expect(stateOf(c).odometerGapKm, 2500);
      expect(gateway.openedWith, isEmpty);
    });

    test('relevé remonté pendant la relecture : l\'avertissement de l\'ancienne valeur disparaît', () async {
      final FakeShiftGateway gateway = FakeShiftGateway();
      final ProviderContainer c = await started(gateway);
      gateway
        ..loadGate = Completer<void>()
        ..context = const ServiceContext(tablet: TabletInfo(vehicle: demoVehicle, lastOdometerKm: 20000));
      reachOdometer(c);
      await enter(c, '20100');

      final Future<void> validation = controllerOf(c).validateOdometer();
      await pumpEventQueue();
      gateway.loadGate!.complete();
      await validation;

      expect(stateOf(c).odometerGapKm, 100);
      expect(stateOf(c).phase, ServicePhase.available);
    });

    test('relecture en échec : la valeur connue sert à décider, l\'avertissement reste possible', () async {
      final FakeShiftGateway gateway = FakeShiftGateway();
      final ProviderContainer c = await started(gateway);
      gateway.loadGate = Completer<void>();
      reachOdometer(c);
      await enter(c, '${demoLastKm + 500}');

      final Future<void> validation = controllerOf(c).validateOdometer();
      await pumpEventQueue();
      gateway.loadError = const NetworkUnavailable(NetworkFailure.timeout);
      gateway.loadGate!.complete();
      await validation;

      expect(stateOf(c).phase, ServicePhase.odometerWarning);
      expect(stateOf(c).context.tablet.lastOdometerKm, demoLastKm);
      expect(gateway.openedWith, isEmpty);
    });

    test('service ouvert découvert pendant la relecture : « Disponible », aucune ouverture envoyée', () async {
      final FakeShiftGateway gateway = FakeShiftGateway();
      final ProviderContainer c = await started(gateway);
      gateway
        ..loadGate = Completer<void>()
        ..context = ServiceContext(openShift: demoShift());
      reachOdometer(c);
      await enter(c, '12486');

      final Future<void> validation = controllerOf(c).validateOdometer();
      await pumpEventQueue();
      gateway.loadGate!.complete();
      await validation;

      expect(stateOf(c).phase, ServicePhase.available);
      expect(gateway.openedWith, isEmpty);
    });

    test('retour à l\'accueil pendant la relecture : la validation en attente ne fait rien', () async {
      final FakeShiftGateway gateway = FakeShiftGateway();
      final ProviderContainer c = await started(gateway);
      gateway.loadGate = Completer<void>();
      reachOdometer(c);
      await enter(c, '12486');

      final Future<void> validation = controllerOf(c).validateOdometer();
      await pumpEventQueue();
      controllerOf(c).cancelOpening();
      gateway.loadGate!.complete();
      await validation;

      expect(stateOf(c).phase, ServicePhase.offDuty);
      expect(gateway.openedWith, isEmpty);
    });
  });

  group('ouverture disparue de la file (purge après 72 h)', () {
    Future<(FakeShiftGateway, ProviderContainer)> queuedOpening() async {
      final FakeShiftGateway gateway = FakeShiftGateway()..answer = ((int km) => const ShiftQueued('cle-ouverture'));
      final ProviderContainer c = await started(gateway);
      reachOdometer(c);
      await enter(c, '12486');
      await controllerOf(c).validateOdometer();
      expect(stateOf(c).phase, ServicePhase.queued);
      return (gateway, c);
    }

    test('« Actualiser » : action encore en file et pas de service ouvert, l\'attente continue', () async {
      final (_, ProviderContainer c) = await queuedOpening();

      await controllerOf(c).reload();

      expect(stateOf(c).phase, ServicePhase.queued);
    });

    test('« Actualiser » : action purgée et pas de service ouvert, état explicite sans renvoi annoncé', () async {
      final (FakeShiftGateway gateway, ProviderContainer c) = await queuedOpening();
      gateway.pendingKey = null;

      await controllerOf(c).reload();

      expect(stateOf(c).phase, ServicePhase.expired);
      expect(stateOf(c).shift, isNull);
      expect(gateway.openedWith, hasLength(1), reason: 'aucune ouverture renvoyée');
    });

    test('« Actualiser » : action partie de la file et service ouvert, « Disponible »', () async {
      final (FakeShiftGateway gateway, ProviderContainer c) = await queuedOpening();
      gateway.pendingKey = null;
      gateway.context = ServiceContext(openShift: demoShift());

      await controllerOf(c).reload();

      expect(stateOf(c).phase, ServicePhase.available);
    });

    test('« Actualiser » sans réseau : même sans clé en file, l\'attente reste (rien n\'est tranché)', () async {
      final (FakeShiftGateway gateway, ProviderContainer c) = await queuedOpening();
      gateway.pendingKey = null;
      gateway.loadError = const NetworkUnavailable(NetworkFailure.unreachable);

      await controllerOf(c).reload();

      expect(stateOf(c).phase, ServicePhase.queued);
    });

    test('« Actualiser » avec une file illisible : l\'attente reste', () async {
      final (FakeShiftGateway gateway, ProviderContainer c) = await queuedOpening();
      gateway.pendingError = StateError('base illisible');

      await controllerOf(c).reload();

      expect(stateOf(c).phase, ServicePhase.queued);
    });

    test('après l\'état « non envoyée », un résultat tardif est ignoré et on peut recommencer', () async {
      final (FakeShiftGateway gateway, ProviderContainer c) = await queuedOpening();
      gateway.pendingKey = null;
      await controllerOf(c).reload();
      expect(stateOf(c).phase, ServicePhase.expired);

      gateway.emit('cle-ouverture', ShiftOpened(demoShift()));
      await pumpEventQueue();
      expect(stateOf(c).phase, ServicePhase.expired);

      controllerOf(c).startOpening();
      expect(stateOf(c).phase, ServicePhase.checklist);
      expect(stateOf(c).checked, isEmpty);
    });
  });
  group('fermeture en file', () {
    test('startOpening ne met rien en file tant qu’une fermeture attend (hors réseau)', () async {
      final FakeCloseGateway close = FakeCloseGateway()
        ..pendingShiftId = demoShift().id
        ..pendingKey = 'k-avant';
      final FakeShiftGateway gateway = FakeShiftGateway()
        ..loadError = const NetworkUnavailable(NetworkFailure.unreachable);
      final ProviderContainer c = serviceContainer(gateway, close: close);
      c.read(serviceControllerProvider);
      await pumpEventQueue();

      expect(c.read(closeControllerProvider).phase, ClosePhase.queued);
      controllerOf(c).startOpening();

      expect(stateOf(c).phase, isNot(ServicePhase.checklist));
      expect(stateOf(c).checked, isEmpty);
      expect(gateway.openedWith, isEmpty);
    });

    test('« Revenir au service » est refusé sans service lu', () async {
      final FakeCloseGateway close = FakeCloseGateway()
        ..pendingShiftId = demoShift().id
        ..pendingKey = 'k-avant';
      final FakeShiftGateway gateway = FakeShiftGateway()
        ..loadError = const NetworkUnavailable(NetworkFailure.unreachable);
      final ProviderContainer c = serviceContainer(gateway, close: close);
      c.read(serviceControllerProvider);
      await pumpEventQueue();

      c.read(closeControllerProvider.notifier).backToService();

      expect(c.read(closeControllerProvider).phase, ClosePhase.queued);
      expect(c.read(closeControllerProvider).queuedAside, isFalse);
    });
  });
}
