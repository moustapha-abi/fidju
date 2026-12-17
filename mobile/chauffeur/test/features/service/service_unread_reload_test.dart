import 'dart:async';

import 'package:chauffeur/features/service/service_controller.dart';
import 'package:chauffeur/features/service/service_scope_listener.dart';
import 'package:chauffeur/features/service/service_state.dart';
import 'package:chauffeur/features/service/shift_gateway.dart';
import 'package:chauffeur/features/service/shift_models.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';

import '../payment/cash_fakes.dart' show FakeNetworkStatus;
import 'service_fakes.dart';

/// Relecture du service au retour du réseau quand l'accueil n'a pas de service lu
/// (L1-MOB-00f, issue #699) : une seule relecture par retour du réseau, seulement
/// depuis l'accueil sans service lu.
void main() {
  setUpAll(DakarTime.ensureInitialized);

  const NetworkUnavailable offline = NetworkUnavailable(NetworkFailure.unreachable);

  final Provider<ServiceScopeListener> listenerProvider = Provider<ServiceScopeListener>(
    (Ref ref) => ServiceScopeListener(ref),
  );

  late FakeNetworkStatus network;

  setUp(() => network = FakeNetworkStatus());

  /// Conteneur dont le chargement du démarrage est terminé.
  Future<ProviderContainer> started(FakeShiftGateway gateway) async {
    final ProviderContainer container = serviceContainer(gateway, network: network);
    container.read(serviceControllerProvider);
    await pumpEventQueue();
    return container;
  }

  ServiceController controllerOf(ProviderContainer c) => c.read(serviceControllerProvider.notifier);
  ServiceState stateOf(ProviderContainer c) => c.read(serviceControllerProvider);

  /// Un retour du réseau, puis le temps de laisser la relecture finir.
  Future<void> networkBack() async {
    network.changes.add(true);
    await pumpEventQueue();
  }

  group('retour du réseau, service non lu', () {
    test('le service est relu une fois : l\'accueil complet revient, avec son véhicule', () async {
      final FakeShiftGateway gateway = FakeShiftGateway()..loadError = offline;
      final ProviderContainer c = await started(gateway);
      expect(stateOf(c).phase, ServicePhase.offDuty);
      expect(stateOf(c).contextUnavailable, isTrue);
      expect(gateway.loadCount, 1);

      gateway.loadError = null;
      await networkBack();

      expect(gateway.loadCount, 2);
      expect(stateOf(c).phase, ServicePhase.offDuty);
      expect(stateOf(c).contextUnavailable, isFalse);
      expect(stateOf(c).context.tablet.vehicle, demoVehicle);
    });

    test('une seule fois : un second retour du réseau ne relit plus rien une fois le service lu', () async {
      final FakeShiftGateway gateway = FakeShiftGateway()..loadError = offline;
      final ProviderContainer c = await started(gateway);

      gateway.loadError = null;
      await networkBack();
      await networkBack();
      await networkBack();

      expect(gateway.loadCount, 2);
      expect(stateOf(c).contextUnavailable, isFalse);
      expect(network.changes.hasListener, isFalse, reason: 'le suivi du réseau s\'éteint une fois le service lu');
    });

    test('le service était ouvert : « Disponible » au retour du réseau', () async {
      final FakeShiftGateway gateway = FakeShiftGateway()..loadError = offline;
      final ProviderContainer c = await started(gateway);

      gateway
        ..loadError = null
        ..context = ServiceContext(openShift: demoShift());
      await networkBack();

      expect(stateOf(c).phase, ServicePhase.available);
      expect(stateOf(c).shift?.startOdometerKm, 12486);
      expect(network.changes.hasListener, isFalse);
    });

    test('une relecture qui échoue encore faute de réseau : accueil sans service lu, pas de boucle', () async {
      final FakeShiftGateway gateway = FakeShiftGateway()..loadError = offline;
      final ProviderContainer c = await started(gateway);

      await networkBack();

      expect(gateway.loadCount, 2);
      expect(stateOf(c).phase, ServicePhase.offDuty);
      expect(stateOf(c).contextUnavailable, isTrue);
      // Aucune période inventée : sans nouveau retour du réseau, rien ne repart.
      await pumpEventQueue();
      expect(gateway.loadCount, 2);

      // Un nouveau retour du réseau relit de nouveau, une seule fois.
      gateway.loadError = null;
      await networkBack();
      expect(gateway.loadCount, 3);
      expect(stateOf(c).contextUnavailable, isFalse);
    });

    test('la perte du réseau ne relit rien', () async {
      final FakeShiftGateway gateway = FakeShiftGateway()..loadError = offline;
      final ProviderContainer c = await started(gateway);

      network.changes.add(false);
      await pumpEventQueue();

      expect(gateway.loadCount, 1);
      expect(stateOf(c).contextUnavailable, isTrue);
    });

    test('« Actualiser » touché en même temps : le retour du réseau ne lance pas un second chargement', () async {
      final FakeShiftGateway gateway = FakeShiftGateway()..loadError = offline;
      final ProviderContainer c = await started(gateway);

      final Completer<void> release = Completer<void>();
      gateway
        ..loadError = null
        ..loadGate = release;
      unawaited(controllerOf(c).reload());
      await pumpEventQueue();
      expect(stateOf(c).phase, ServicePhase.loading);
      expect(gateway.loadCount, 2);

      network.changes.add(true);
      await pumpEventQueue();
      expect(gateway.loadCount, 2, reason: 'la lecture en cours suffit');

      release.complete();
      await pumpEventQueue();
      expect(gateway.loadCount, 2);
      expect(stateOf(c).contextUnavailable, isFalse);
    });
  });

  group('retour du réseau, hors de l\'accueil sans service lu', () {
    test('service lu : aucun suivi du réseau, aucune relecture', () async {
      final FakeShiftGateway gateway = FakeShiftGateway();
      final ProviderContainer c = await started(gateway);

      await networkBack();

      expect(gateway.loadCount, 1);
      expect(stateOf(c).phase, ServicePhase.offDuty);
      expect(network.changes.hasListener, isFalse);
    });

    test('contrôle avant service ouvert : pas de relecture, le contrôle n\'est pas remplacé', () async {
      final FakeShiftGateway gateway = FakeShiftGateway()..loadError = offline;
      final ProviderContainer c = await started(gateway);
      controllerOf(c).startOpening();
      expect(stateOf(c).phase, ServicePhase.checklist);

      gateway.loadError = null;
      await networkBack();

      expect(gateway.loadCount, 1);
      expect(stateOf(c).phase, ServicePhase.checklist);
      expect(stateOf(c).contextUnavailable, isTrue);
    });

    test('ouverture en attente dans la file : pas de relecture automatique', () async {
      final FakeShiftGateway gateway = FakeShiftGateway()
        ..loadError = offline
        ..pendingKey = 'cle-ouverture';
      final ProviderContainer c = await started(gateway);
      expect(stateOf(c).phase, ServicePhase.queued);

      gateway.loadError = null;
      await networkBack();

      expect(gateway.loadCount, 1);
      expect(stateOf(c).phase, ServicePhase.queued);
      expect(network.changes.hasListener, isFalse);
    });

    test('lecture impossible (échec autre que le réseau) : pas de relecture automatique', () async {
      final FakeShiftGateway gateway = FakeShiftGateway()..loadError = StateError('illisible');
      final ProviderContainer c = await started(gateway);
      expect(stateOf(c).phase, ServicePhase.loadFailed);

      gateway.loadError = null;
      await networkBack();

      expect(gateway.loadCount, 1);
      expect(stateOf(c).phase, ServicePhase.loadFailed);
    });

    test('service ouvert lu : aucune relecture', () async {
      final FakeShiftGateway gateway = FakeShiftGateway(context: ServiceContext(openShift: demoShift()));
      final ProviderContainer c = await started(gateway);

      await networkBack();

      expect(gateway.loadCount, 1);
      expect(stateOf(c).phase, ServicePhase.available);
    });
  });

  group('fin de session', () {
    test('le suivi du réseau est annulé avec le contrôleur : aucune relecture après la fin de session', () async {
      final FakeShiftGateway gateway = FakeShiftGateway()..loadError = offline;
      final ProviderContainer c = await started(gateway);
      expect(network.changes.hasListener, isTrue);

      await c.read(listenerProvider).onSessionExpired();
      await pumpEventQueue();

      expect(network.changes.hasListener, isFalse);
      await networkBack();
      expect(gateway.loadCount, 1, reason: 'personne n\'a relu le contrôleur : rien ne se charge pour le suivant');
    });

    test('le chauffeur suivant : un retour du réseau relit une fois, pas une fois par ancien contrôleur', () async {
      final FakeShiftGateway gateway = FakeShiftGateway()..loadError = offline;
      final ProviderContainer c = await started(gateway);

      await c.read(listenerProvider).onSessionExpired();
      c.read(serviceControllerProvider);
      await pumpEventQueue();
      expect(gateway.loadCount, 2, reason: 'lecture du démarrage du chauffeur suivant');

      await networkBack();

      expect(gateway.loadCount, 3);
    });
  });

  group('chargement dépassé', () {
    test('le chargement d\'avant la fin de session ne coupe pas le suivi du chargement en cours', () async {
      final Completer<void> first = Completer<void>();
      final Completer<void> second = Completer<void>();
      final FakeShiftGateway gateway = FakeShiftGateway()..pendingKey = 'cle-ouverture';
      gateway.onLoad = (int call) async {
        if (call == 1) await first.future;
        if (call == 2) await second.future;
      };
      final ProviderContainer c = serviceContainer(gateway, network: network);
      // Premier chargement (chauffeur précédent) : bloqué sur la lecture du cœur.
      c.read(serviceControllerProvider);
      await pumpEventQueue();
      expect(gateway.loadCount, 1);

      // La session finit, le chauffeur suivant relit : second chargement, bloqué lui aussi,
      // qui suit déjà l'ouverture en file.
      await c.read(listenerProvider).onSessionExpired();
      c.read(serviceControllerProvider);
      await pumpEventQueue();
      expect(gateway.loadCount, 2);

      // Le premier chargement se termine, dépassé : il ne doit pas couper le suivi du second.
      first.complete();
      await pumpEventQueue();

      // L'ouverture est acceptée pendant la lecture du second chargement : la clé a quitté la file.
      gateway.pendingKey = null;
      gateway.emit('cle-ouverture', ShiftOpened(demoShift()));
      await pumpEventQueue();

      second.complete();
      await pumpEventQueue();

      expect(stateOf(c).phase, ServicePhase.available);
      expect(stateOf(c).shift?.startOdometerKm, 12486);
    });
  });
}
