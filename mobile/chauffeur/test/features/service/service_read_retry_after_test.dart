import 'package:chauffeur/features/service/service_controller.dart';
import 'package:chauffeur/features/service/service_scope_listener.dart';
import 'package:chauffeur/features/service/service_state.dart';
import 'package:chauffeur/features/service/shift_models.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';

import '../payment/cash_fakes.dart' show FakeNetworkStatus;
import 'service_fakes.dart';

/// Relecture du service après un `Retry-After` du cœur (issue #770) : aucune lecture du
/// service ne part avant le terme, l'écran garde l'état connu.
void main() {
  setUpAll(DakarTime.ensureInitialized);

  const NetworkUnavailable offline = NetworkUnavailable(NetworkFailure.unreachable);
  const Duration wait = Duration(seconds: 60);
  const ApiProblem tooMany = ApiProblem(status: 429, retryAfter: wait);

  final Provider<ServiceScopeListener> listenerProvider = Provider<ServiceScopeListener>(
    (Ref ref) => ServiceScopeListener(ref),
  );

  late FakeNetworkStatus network;
  late DateTime now;

  setUp(() {
    network = FakeNetworkStatus();
    now = demoNow;
  });

  /// Conteneur dont le chargement du démarrage est terminé.
  Future<ProviderContainer> started(FakeShiftGateway gateway) async {
    final ProviderContainer container = serviceContainer(gateway, network: network, clock: () => now);
    container.read(serviceControllerProvider);
    await pumpEventQueue();
    return container;
  }

  ServiceController controllerOf(ProviderContainer c) => c.read(serviceControllerProvider.notifier);
  ServiceState stateOf(ProviderContainer c) => c.read(serviceControllerProvider);

  Future<void> networkBack() async {
    network.changes.add(true);
    await pumpEventQueue();
  }

  Future<void> reload(ProviderContainer c) async {
    await controllerOf(c).reload();
    await pumpEventQueue();
  }

  /// Passe le contrôle : la lecture du dernier relevé part à l'entrée de la saisie.
  Future<void> reachOdometer(ProviderContainer c) async {
    controllerOf(c).startOpening();
    for (final ChecklistPoint point in ChecklistPoint.values) {
      controllerOf(c).togglePoint(point);
    }
    controllerOf(c).confirmChecklist();
    await pumpEventQueue();
    expect(stateOf(c).phase, ServicePhase.odometer);
  }

  group('relevé relu à l\'entrée de la saisie, refusé avec un délai', () {
    test('« Retour » avant le terme ne lit rien ; après le terme, le retour du réseau relit', () async {
      final FakeShiftGateway gateway = FakeShiftGateway()..loadError = offline;
      final ProviderContainer c = await started(gateway);
      gateway.loadError = tooMany;
      await reachOdometer(c);
      expect(gateway.loadCount, 2);
      await networkBack();

      now = demoNow.add(const Duration(seconds: 59));
      controllerOf(c).cancelOpening();
      await pumpEventQueue();

      expect(gateway.loadCount, 2);
      expect(stateOf(c).phase, ServicePhase.offDuty);
      expect(stateOf(c).contextUnavailable, isTrue);

      // Un retour du réseau et « Actualiser » avant le terme ne lisent rien non plus.
      await networkBack();
      await reload(c);
      expect(gateway.loadCount, 2);
      expect(stateOf(c).phase, ServicePhase.offDuty);

      now = demoNow.add(wait);
      gateway.loadError = null;
      await networkBack();

      expect(gateway.loadCount, 3);
      expect(stateOf(c).contextUnavailable, isFalse);
    });

    test('nouvelle saisie avant le terme : pas de lecture, le relevé est envoyé', () async {
      final FakeShiftGateway gateway = FakeShiftGateway();
      final ProviderContainer c = await started(gateway);
      gateway.loadError = tooMany;
      await reachOdometer(c);
      controllerOf(c).cancelOpening();
      await reachOdometer(c);
      expect(gateway.loadCount, 2);

      for (final String d in '12500'.split('')) {
        controllerOf(c).typeDigit(d);
      }
      await controllerOf(c).validateOdometer();

      expect(gateway.openedWith, <int>[12500]);
      expect(stateOf(c).phase, ServicePhase.available);
    });
  });

  group('lecture refusée avec un délai', () {
    test('démarrage : « Actualiser » avant le terme garde l\'échec ; au terme, il relit', () async {
      final FakeShiftGateway gateway = FakeShiftGateway()..loadError = tooMany;
      final ProviderContainer c = await started(gateway);
      expect(stateOf(c).phase, ServicePhase.loadFailed);

      gateway.loadError = null;
      await reload(c);
      expect(gateway.loadCount, 1);
      expect(stateOf(c).phase, ServicePhase.loadFailed);
      expect(stateOf(c).failure, ServiceFailure.refused);

      now = demoNow.add(wait);
      await reload(c);
      expect(gateway.loadCount, 2);
      expect(stateOf(c).phase, ServicePhase.offDuty);
    });

    test('ouverture en attente : « Actualiser » avant le terme ne lit rien', () async {
      final FakeShiftGateway gateway = FakeShiftGateway()
        ..loadError = offline
        ..pendingKey = 'cle-ouverture';
      final ProviderContainer c = await started(gateway);
      gateway.loadError = tooMany;
      await reload(c);
      expect(gateway.loadCount, 2);

      gateway
        ..loadError = null
        ..context = ServiceContext(openShift: demoShift());
      await reload(c);
      expect(gateway.loadCount, 2);
      expect(stateOf(c).phase, ServicePhase.queued);

      now = demoNow.add(wait);
      await reload(c);
      expect(gateway.loadCount, 3);
      expect(stateOf(c).phase, ServicePhase.available);
    });

    test('seconde lecture d\'une ouverture sortie de la file : le délai est suivi', () async {
      final FakeShiftGateway gateway = FakeShiftGateway()..pendingKey = 'cle-ouverture';
      gateway.onLoad = (int call) async {
        gateway.pendingKey = null;
        if (call == 2) gateway.loadError = tooMany;
      };
      final ProviderContainer c = await started(gateway);
      expect(gateway.loadCount, 2);
      expect(stateOf(c).phase, ServicePhase.queued);

      await reload(c);

      expect(gateway.loadCount, 2);
      expect(stateOf(c).phase, ServicePhase.queued);
    });

    test('« Disponible » : une relecture refusée n\'est pas suivie d\'une autre avant le terme', () async {
      final FakeShiftGateway gateway = FakeShiftGateway(context: ServiceContext(openShift: demoShift()));
      final ProviderContainer c = await started(gateway);
      gateway.loadError = tooMany;
      await controllerOf(c).recheckOpenShift();
      expect(gateway.loadCount, 2);

      gateway
        ..loadError = null
        ..context = const ServiceContext(tablet: TabletInfo(vehicle: demoVehicle));
      await controllerOf(c).recheckOpenShift();
      expect(gateway.loadCount, 2);
      expect(stateOf(c).phase, ServicePhase.available);
      expect(stateOf(c).shiftClosed, isFalse);

      now = demoNow.add(wait);
      await controllerOf(c).recheckOpenShift();
      await pumpEventQueue();
      expect(gateway.loadCount, 3);
    });

    test('horloge reculée : l\'attente ne dépasse jamais le délai demandé', () async {
      final FakeShiftGateway gateway = FakeShiftGateway()..loadError = tooMany;
      final ProviderContainer c = await started(gateway);

      now = demoNow.subtract(const Duration(hours: 1));
      gateway.loadError = null;
      await reload(c);

      expect(gateway.loadCount, 2);
      expect(stateOf(c).phase, ServicePhase.offDuty);
    });

    test('la session finit pendant l\'attente : le chauffeur suivant n\'en hérite pas', () async {
      final FakeShiftGateway gateway = FakeShiftGateway()..loadError = tooMany;
      final ProviderContainer c = await started(gateway);

      gateway.loadError = null;
      await c.read(listenerProvider).onSessionExpired();
      c.read(serviceControllerProvider);
      await pumpEventQueue();
      expect(gateway.loadCount, 2);

      await reload(c);
      expect(gateway.loadCount, 3);
    });
  });

  group('service fermé ailleurs à solder, récapitulatif illisible, puis délai', () {
    const ServiceContext closed = ServiceContext(
      tablet: TabletInfo(vehicle: demoVehicle, lastOdometerKm: demoLastKm),
    );

    late FakeShiftGateway gateway;
    late FakeCloseGateway close;
    late FakeSignOut signOut;

    setUp(() {
      gateway = FakeShiftGateway(context: ServiceContext(openShift: demoShift()));
      close = FakeCloseGateway()..summaryError = offline;
      signOut = FakeSignOut();
    });

    Future<ProviderContainer> available() async {
      final ProviderContainer c = serviceContainer(
        gateway,
        close: close,
        signOut: signOut,
        network: network,
        clock: () => now,
      );
      c.read(serviceControllerProvider);
      await pumpEventQueue();
      expect(stateOf(c).phase, ServicePhase.available);
      gateway.context = closed;
      return c;
    }

    void expectUnreadHome(ProviderContainer c) {
      expect(stateOf(c).phase, ServicePhase.offDuty);
      expect(stateOf(c).contextUnavailable, isTrue);
      expect(controllerOf(c).shiftToSettleId, demoShiftId);
    }

    /// Le récapitulatif redevient lisible : un solde lancé avant le terme mettrait fin à la session.
    void summaryReadable() {
      close
        ..summaryError = null
        ..summary = demoSummary();
    }

    /// « Prendre mon service » et « Actualiser » avant le terme : ni lecture, ni contrôle avant
    /// service, ni solde.
    Future<void> expectNothingBeforeTerm(ProviderContainer c) async {
      final ServiceState known = stateOf(c);
      final int loads = gateway.loadCount;
      final int summaries = close.summaryReads;
      now = demoNow.add(const Duration(seconds: 59));

      expect(await controllerOf(c).requestStart(), StartOutcome.handled);
      await reload(c);

      expect(gateway.loadCount, loads);
      expect(close.summaryReads, summaries);
      expect(stateOf(c).phase, known.phase);
      expect(stateOf(c).contextUnavailable, known.contextUnavailable);
      expect(controllerOf(c).shiftToSettleId, demoShiftId);
      expect(signOut.calls, 0);
    }

    Future<void> expectSettledAfterTerm(ProviderContainer c) async {
      final int loads = gateway.loadCount;
      final int summaries = close.summaryReads;
      now = demoNow.add(wait);
      gateway.loadError = null;

      await reload(c);

      expect(gateway.loadCount, loads + 1);
      expect(close.summaryReads, summaries + 1);
      expect(signOut.calls, 1);
    }

    test('« Actualiser » refusé avec un délai : rien avant le terme, puis le solde reprend', () async {
      final ProviderContainer c = await available();
      await controllerOf(c).recheckOpenShift();
      await pumpEventQueue();
      expectUnreadHome(c);

      gateway.loadError = tooMany;
      await reload(c);
      expect(stateOf(c).phase, ServicePhase.loadFailed);
      summaryReadable();

      await expectNothingBeforeTerm(c);
      await expectSettledAfterTerm(c);
    });

    test('délai reçu juste avant, accueil « Votre service » : rien avant le terme, puis le solde reprend', () async {
      final ProviderContainer c = await available();
      gateway.loadError = tooMany;
      await controllerOf(c).recheckOpenShift();
      // La fermeture est apprise par la relecture de la course en cours.
      controllerOf(c).applyShiftRead(closed, shiftIdAtStart: demoShiftId);
      await pumpEventQueue();
      expectUnreadHome(c);
      summaryReadable();

      await expectNothingBeforeTerm(c);
      await expectSettledAfterTerm(c);
    });
  });

  group('délai nul, négatif ou absent : rien ne change', () {
    for (final Duration? delay in <Duration?>[null, Duration.zero, const Duration(seconds: -5)]) {
      test('délai $delay : « Actualiser » relit tout de suite', () async {
        final FakeShiftGateway gateway = FakeShiftGateway()..loadError = ApiProblem(status: 429, retryAfter: delay);
        final ProviderContainer c = await started(gateway);
        expect(stateOf(c).phase, ServicePhase.loadFailed);

        gateway.loadError = null;
        await reload(c);

        expect(gateway.loadCount, 2);
        expect(stateOf(c).phase, ServicePhase.offDuty);
      });
    }
  });
}
