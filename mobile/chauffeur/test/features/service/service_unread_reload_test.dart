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

  group('retour du réseau pendant une lecture', () {
    test('la lecture échoue faute de réseau : une relecture, une seule, sans boucle', () async {
      final FakeShiftGateway gateway = FakeShiftGateway()..loadError = offline;
      final ProviderContainer c = await started(gateway);

      // « Actualiser » : lecture en cours, qui échouera encore faute de réseau.
      final Completer<void> release = Completer<void>();
      gateway.loadGate = release;
      unawaited(controllerOf(c).reload());
      await pumpEventQueue();
      expect(gateway.loadCount, 2);

      network.changes.add(true);
      await pumpEventQueue();
      expect(gateway.loadCount, 2, reason: 'pas de second chargement en même temps');

      release.complete();
      await pumpEventQueue();
      expect(gateway.loadCount, 3, reason: 'le retour du réseau reçu pendant la lecture n\'est pas perdu');
      expect(stateOf(c).phase, ServicePhase.offDuty);
      expect(stateOf(c).contextUnavailable, isTrue);

      // Le signal est consommé : la relecture, qui échoue aussi, n'en provoque pas une autre.
      await pumpEventQueue();
      expect(gateway.loadCount, 3);

      // Un nouveau retour du réseau relit de nouveau, une seule fois.
      gateway.loadError = null;
      await networkBack();
      expect(gateway.loadCount, 4);
      expect(stateOf(c).contextUnavailable, isFalse);
    });

    test('la lecture réussit : le signal gardé ne relit rien', () async {
      final FakeShiftGateway gateway = FakeShiftGateway()..loadError = offline;
      final ProviderContainer c = await started(gateway);

      final Completer<void> release = Completer<void>();
      gateway
        ..loadError = null
        ..loadGate = release;
      unawaited(controllerOf(c).reload());
      await pumpEventQueue();
      network.changes.add(true);
      await pumpEventQueue();

      release.complete();
      await pumpEventQueue();
      expect(gateway.loadCount, 2);
      expect(stateOf(c).contextUnavailable, isFalse);
    });

    test('la session finit pendant la lecture : aucune relecture pour le suivant', () async {
      final FakeShiftGateway gateway = FakeShiftGateway()..loadError = offline;
      final ProviderContainer c = await started(gateway);

      final Completer<void> release = Completer<void>();
      gateway.onLoad = (int call) async {
        if (call == 2) await release.future;
      };
      unawaited(controllerOf(c).reload());
      await pumpEventQueue();
      network.changes.add(true);
      await pumpEventQueue();

      // Le chauffeur suivant relit au démarrage et lit son service.
      gateway.loadError = null;
      await c.read(listenerProvider).onSessionExpired();
      c.read(serviceControllerProvider);
      await pumpEventQueue();
      expect(gateway.loadCount, 3);
      expect(stateOf(c).contextUnavailable, isFalse);

      // La lecture d'avant, qui échoue faute de réseau, ne relance rien.
      gateway.loadError = offline;
      release.complete();
      await pumpEventQueue();
      expect(gateway.loadCount, 3);
      expect(stateOf(c).contextUnavailable, isFalse);
    });
  });

  group('réponse tardive', () {
    test('relecture lancée par le retour du réseau, session changée avant la réponse : rien n\'est appliqué au suivant', () async {
      final FakeShiftGateway gateway = FakeShiftGateway()..loadError = offline;
      final ProviderContainer c = await started(gateway);

      // La relecture du chauffeur précédent rendra un service ouvert, mais tardivement.
      final Completer<void> release = Completer<void>();
      gateway
        ..loadError = null
        ..context = ServiceContext(openShift: demoShift())
        ..onLoad = (int call) async {
          if (call == 2) await release.future;
        };
      await networkBack();
      expect(gateway.loadCount, 2);

      // La session change : le chauffeur suivant lit son propre service, sans service ouvert.
      gateway.context = const ServiceContext(
        tablet: TabletInfo(vehicle: demoVehicle, lastOdometerKm: demoLastKm),
      );
      await c.read(listenerProvider).onSessionExpired();
      c.read(serviceControllerProvider);
      await pumpEventQueue();
      expect(gateway.loadCount, 3);
      expect(stateOf(c).phase, ServicePhase.offDuty);

      release.complete();
      await pumpEventQueue();

      expect(stateOf(c).phase, ServicePhase.offDuty);
      expect(stateOf(c).shift, isNull);
      expect(stateOf(c).contextUnavailable, isFalse);
      expect(gateway.loadCount, 3);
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
      // Le signal reste suivi (sans rien relire) : un refus au renvoi relira au « Retour ».
      expect(network.changes.hasListener, isTrue);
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

  group('retour du réseau pendant l\'ouverture du service (contrôle du véhicule)', () {
    /// Touche chaque point du contrôle.
    void touchAll(ServiceController controller) {
      for (final ChecklistPoint point in ChecklistPoint.values) {
        controller.togglePoint(point);
      }
    }

    test('le contrôle n\'est pas remplacé ; au retour à l\'accueil, le service est relu, une seule fois', () async {
      final FakeShiftGateway gateway = FakeShiftGateway()..loadError = offline;
      final ProviderContainer c = await started(gateway);
      controllerOf(c).startOpening();
      controllerOf(c).togglePoint(ChecklistPoint.tiresAndBrakes);

      gateway.loadError = null;
      await networkBack();
      await networkBack();

      expect(gateway.loadCount, 1, reason: 'rien n\'est relu pendant le contrôle');
      expect(stateOf(c).phase, ServicePhase.checklist);
      expect(stateOf(c).checked, <ChecklistPoint>{ChecklistPoint.tiresAndBrakes}, reason: 'ce qui est touché reste');

      controllerOf(c).cancelOpening();
      await pumpEventQueue();

      expect(gateway.loadCount, 2, reason: 'un seul retour du réseau utile, une seule relecture');
      expect(stateOf(c).phase, ServicePhase.offDuty);
      expect(stateOf(c).contextUnavailable, isFalse);
      expect(stateOf(c).context.tablet.vehicle, demoVehicle);
      expect(network.changes.hasListener, isFalse);
    });

    test('service ouvert entre-temps : « Disponible » au retour à l\'accueil', () async {
      final FakeShiftGateway gateway = FakeShiftGateway()..loadError = offline;
      final ProviderContainer c = await started(gateway);
      controllerOf(c).startOpening();

      gateway
        ..loadError = null
        ..context = ServiceContext(openShift: demoShift());
      await networkBack();
      controllerOf(c).cancelOpening();
      await pumpEventQueue();

      expect(gateway.loadCount, 2);
      expect(stateOf(c).phase, ServicePhase.available);
      expect(stateOf(c).shift?.startOdometerKm, 12486);
    });

    test('retour du réseau pendant la saisie du kilométrage : relu au retour à l\'accueil', () async {
      final FakeShiftGateway gateway = FakeShiftGateway()..loadError = offline;
      final ProviderContainer c = await started(gateway);
      controllerOf(c).startOpening();
      touchAll(controllerOf(c));
      // La lecture du dernier relevé, à l'entrée de la saisie, échoue encore faute de réseau.
      controllerOf(c).confirmChecklist();
      await pumpEventQueue();
      expect(stateOf(c).phase, ServicePhase.odometer);
      expect(gateway.loadCount, 2);

      gateway.loadError = null;
      await networkBack();
      controllerOf(c).typeDigit('1');
      expect(gateway.loadCount, 2, reason: 'la saisie n\'est pas interrompue');
      expect(stateOf(c).odometerDigits, '1');

      controllerOf(c).cancelOpening();
      await pumpEventQueue();

      expect(gateway.loadCount, 3);
      expect(stateOf(c).contextUnavailable, isFalse);
      expect(stateOf(c).phase, ServicePhase.offDuty);
    });

    test('le réseau est revenu AVANT l\'entrée du kilométrage : la lecture de l\'entrée suffit, pas de seconde', () async {
      final FakeShiftGateway gateway = FakeShiftGateway()..loadError = offline;
      final ProviderContainer c = await started(gateway);
      controllerOf(c).startOpening();
      touchAll(controllerOf(c));

      gateway.loadError = null;
      await networkBack();
      controllerOf(c).confirmChecklist();
      await pumpEventQueue();
      expect(gateway.loadCount, 2, reason: 'lecture du dernier relevé à l\'entrée de la saisie');
      expect(stateOf(c).contextUnavailable, isFalse);

      controllerOf(c).cancelOpening();
      await pumpEventQueue();

      expect(gateway.loadCount, 2, reason: 'pas de double lecture : le service vient d\'être lu');
      expect(stateOf(c).phase, ServicePhase.offDuty);
      expect(stateOf(c).contextUnavailable, isFalse);
    });

    test('le réseau n\'est pas revenu : le retour à l\'accueil ne relit rien', () async {
      final FakeShiftGateway gateway = FakeShiftGateway()..loadError = offline;
      final ProviderContainer c = await started(gateway);
      controllerOf(c).startOpening();

      network.changes.add(false);
      await pumpEventQueue();
      controllerOf(c).cancelOpening();
      await pumpEventQueue();

      expect(gateway.loadCount, 1);
      expect(stateOf(c).contextUnavailable, isTrue);
    });

    test('un signal déjà servi n\'est pas rejoué à l\'ouverture suivante', () async {
      final FakeShiftGateway gateway = FakeShiftGateway()..loadError = offline;
      final ProviderContainer c = await started(gateway);
      controllerOf(c).startOpening();
      await networkBack();
      // La relecture au retour à l\'accueil échoue encore faute de réseau.
      controllerOf(c).cancelOpening();
      await pumpEventQueue();
      expect(gateway.loadCount, 2);
      expect(stateOf(c).contextUnavailable, isTrue);

      controllerOf(c).startOpening();
      controllerOf(c).cancelOpening();
      await pumpEventQueue();

      expect(gateway.loadCount, 2, reason: 'aucun nouveau retour du réseau, aucune relecture');
    });

    test('ouverture en file, réseau revenu, refus du cœur, « Retour » : le service est relu', () async {
      final FakeShiftGateway gateway = FakeShiftGateway()
        ..loadError = offline
        ..pendingKey = 'cle-ouverture';
      final ProviderContainer c = await started(gateway);
      expect(stateOf(c).phase, ServicePhase.queued);
      expect(stateOf(c).contextUnavailable, isTrue);

      gateway.loadError = null;
      await networkBack();
      expect(gateway.loadCount, 1, reason: 'l\'attente de l\'ouverture n\'est pas remplacée');

      // Comme la vraie file : l'action refusée en est retirée avant que le résultat ne soit émis.
      gateway.pendingKey = null;
      gateway.emit('cle-ouverture', const ShiftRefused(ServiceFailure.vehicleInShift));
      await pumpEventQueue();
      expect(stateOf(c).phase, ServicePhase.refused);

      controllerOf(c).cancelOpening();
      await pumpEventQueue();

      expect(gateway.loadCount, 2);
      expect(stateOf(c).phase, ServicePhase.offDuty);
      expect(stateOf(c).contextUnavailable, isFalse, reason: 'plus de « Impossible de lire l\'état du service »');
    });

    test('ouverture en file, réseau non revenu, refus : « Retour » ne relit rien', () async {
      final FakeShiftGateway gateway = FakeShiftGateway()
        ..loadError = offline
        ..pendingKey = 'cle-ouverture';
      final ProviderContainer c = await started(gateway);

      gateway.emit('cle-ouverture', const ShiftRefused(ServiceFailure.vehicleInShift));
      await pumpEventQueue();
      controllerOf(c).cancelOpening();
      await pumpEventQueue();

      expect(gateway.loadCount, 1);
      expect(stateOf(c).contextUnavailable, isTrue);
    });

    test('la session finit pendant le contrôle : aucune relecture pour le suivant', () async {
      final FakeShiftGateway gateway = FakeShiftGateway()..loadError = offline;
      final ProviderContainer c = await started(gateway);
      controllerOf(c).startOpening();
      await networkBack();

      await c.read(listenerProvider).onSessionExpired();
      await pumpEventQueue();
      expect(gateway.loadCount, 1, reason: 'personne n\'a relu le contrôleur');

      c.read(serviceControllerProvider);
      await pumpEventQueue();
      expect(gateway.loadCount, 2, reason: 'lecture du démarrage du chauffeur suivant, une seule');
      expect(stateOf(c).phase, ServicePhase.offDuty);

      controllerOf(c).startOpening();
      controllerOf(c).cancelOpening();
      await pumpEventQueue();
      expect(gateway.loadCount, 2, reason: 'le signal du chauffeur précédent n\'est pas rejoué');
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
