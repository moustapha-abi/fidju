import 'dart:async';

import 'package:chauffeur/features/service/close_controller.dart';
import 'package:chauffeur/features/service/close_gateway.dart';
import 'package:chauffeur/features/service/close_state.dart';
import 'package:chauffeur/features/service/closed_recap.dart';
import 'package:chauffeur/features/service/service_controller.dart';
import 'package:chauffeur/features/service/service_scope_listener.dart';
import 'package:chauffeur/features/service/service_state.dart';
import 'package:chauffeur/features/service/shift_gateway.dart' show ShiftRefused;
import 'package:chauffeur/features/service/service_to_settle_store.dart';
import 'package:chauffeur/features/service/shift_models.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';

import '../queue/queue_fakes.dart' show FakeQueueGateway, cashAction;
import 'service_fakes.dart';

// Service fermé ailleurs dont la fin de session reste à faire, gardé sur le téléphone (issue #699) : une
// app tuée puis relancée reprend le solde (récapitulatif puis fin de session) au lieu de laisser la
// session ouverte, et n'ouvre aucun service sous le compte du chauffeur parti. Un redémarrage est
// simulé par un nouveau conteneur qui garde la même trace ([SettleTrace]).
void main() {
  setUpAll(DakarTime.ensureInitialized);

  const NetworkUnavailable offline = NetworkUnavailable(NetworkFailure.unreachable);
  const ServiceContext closedContext = ServiceContext(
    tablet: TabletInfo(vehicle: demoVehicle, lastOdometerKm: demoLastKm),
  );
  final String shiftId = demoShift().id;
  final Provider<ServiceScopeListener> listenerProvider = Provider<ServiceScopeListener>(ServiceScopeListener.new);

  ServiceController controllerOf(ProviderContainer c) => c.read(serviceControllerProvider.notifier);
  ServiceState stateOf(ProviderContainer c) => c.read(serviceControllerProvider);
  CloseState closeOf(ProviderContainer c) => c.read(closeControllerProvider);

  /// Une « vie » de l'app : conteneur neuf sur la trace donnée, service lu par [gateway].
  Future<ProviderContainer> launch(
    SettleTrace trace,
    FakeShiftGateway gateway, {
    FakeCloseGateway? close,
    FakeSignOut? signOut,
    FakeQueueGateway? queue,
  }) async {
    final ProviderContainer c = serviceContainer(
      gateway,
      close: close,
      signOut: signOut,
      queue: queue,
      trace: trace,
    );
    c.read(serviceControllerProvider);
    await pumpEventQueue();
    return c;
  }

  /// Première vie : service ouvert, puis appris fermé ailleurs avec une action gardée dans la file.
  Future<void> learnClosedWithQueuedCash(SettleTrace trace) async {
    final FakeShiftGateway gateway = FakeShiftGateway(context: ServiceContext(openShift: demoShift()));
    final ProviderContainer c = await launch(
      trace,
      gateway,
      close: FakeCloseGateway()..summary = demoSummary(),
      queue: FakeQueueGateway(<OutboxPendingAction>[cashAction()]),
    );
    expect(stateOf(c).phase, ServicePhase.available);
    gateway.context = closedContext;
    await controllerOf(c).recheckOpenShift();
    await pumpEventQueue();
    expect(controllerOf(c).shiftToSettleId, shiftId);
  }

  group('trace du service à solder gardée sur le téléphone', () {
    test('un service appris fermé ailleurs est gardé pour le compte connecté, rien d\'autre', () async {
      final SettleTrace trace = SettleTrace();

      await learnClosedWithQueuedCash(trace);

      expect(trace.raw, isNotNull);
      expect(trace.raw, contains('chauffeur-1'));
      expect(trace.raw, contains(shiftId));
      expect(trace.secure.values.length, 1, reason: 'une seule entrée');
      expect(trace.raw!.length, lessThan(120), reason: 'un compte et un service, pas plus');
    });

    test('app relancée avec un encaissement en file : le solde reprend, aucun service ouvert, rien perdu', () async {
      final SettleTrace trace = SettleTrace();
      await learnClosedWithQueuedCash(trace);

      // L'app est tuée puis relancée : le cœur ne rend plus de service ouvert, l'encaissement attend encore.
      final FakeQueueGateway queue = FakeQueueGateway(<OutboxPendingAction>[cashAction()]);
      final FakeSignOut signOut = FakeSignOut();
      final ProviderContainer c = await launch(
        trace,
        FakeShiftGateway(context: closedContext),
        close: FakeCloseGateway()..summary = demoSummary(),
        signOut: signOut,
        queue: queue,
      );

      expect(stateOf(c).phase, ServicePhase.offDuty);
      expect(controllerOf(c).shiftToSettleId, shiftId, reason: 'service à solder repris');
      expect(signOut.calls, 0, reason: 'la fin de session supprimerait l\'encaissement');
      expect(c.read(closedRecapProvider), isNull);

      // « Prendre mon service » n'ouvre rien : l'écran « En attente d'envoi » s'ouvre.
      expect(await controllerOf(c).requestStart(), StartOutcome.showQueue);
      expect(stateOf(c).phase, ServicePhase.offDuty);

      // L'encaissement part : récapitulatif puis fin de session, sans autre geste.
      queue.items.clear();
      queue.publish();
      await pumpEventQueue();

      expect(closeOf(c).phase, ClosePhase.closed);
      expect(c.read(closedRecapProvider)?.summary.shiftId, shiftId);
      expect(signOut.calls, 1);
    });

    test('app relancée, file vide : récapitulatif puis fin de session sans geste', () async {
      final SettleTrace trace = SettleTrace();
      await learnClosedWithQueuedCash(trace);

      final FakeSignOut signOut = FakeSignOut();
      final ProviderContainer c = await launch(
        trace,
        FakeShiftGateway(context: closedContext),
        close: FakeCloseGateway()..summary = demoSummary(),
        signOut: signOut,
      );

      expect(closeOf(c).phase, ClosePhase.closed);
      expect(c.read(closedRecapProvider)?.summary.shiftId, shiftId);
      expect(signOut.calls, 1);
      expect(stateOf(c).phase, ServicePhase.offDuty);
    });

    test('app relancée hors réseau : « Votre service », aucun service ouvert, le retour du réseau solde', () async {
      final SettleTrace trace = SettleTrace();
      await learnClosedWithQueuedCash(trace);

      final FakeShiftGateway gateway = FakeShiftGateway()..loadError = offline;
      final FakeCloseGateway close = FakeCloseGateway()..summaryError = offline;
      final FakeSignOut signOut = FakeSignOut();
      final ProviderContainer c = await launch(trace, gateway, close: close, signOut: signOut);

      expect(stateOf(c).phase, ServicePhase.offDuty);
      expect(stateOf(c).contextUnavailable, isTrue);
      expect(controllerOf(c).shiftToSettleId, shiftId);
      await controllerOf(c).requestStart();
      await pumpEventQueue();
      expect(stateOf(c).phase, ServicePhase.offDuty, reason: 'aucune ouverture sous le compte du chauffeur parti');
      expect(signOut.calls, 0);

      // Le réseau revient : « Actualiser » relit, puis solde.
      gateway
        ..loadError = null
        ..context = closedContext;
      close
        ..summaryError = null
        ..summary = demoSummary();
      await controllerOf(c).reload();
      await pumpEventQueue();

      expect(closeOf(c).phase, ClosePhase.closed);
      expect(signOut.calls, 1);
    });

    test('un autre chauffeur connecté après le redémarrage : la trace n\'est jamais appliquée, et effacée', () async {
      final SettleTrace trace = SettleTrace();
      await learnClosedWithQueuedCash(trace);
      trace.userId = 'chauffeur-2';

      final FakeCloseGateway close = FakeCloseGateway()..summary = demoSummary();
      final FakeSignOut signOut = FakeSignOut();
      final ProviderContainer c = await launch(trace, FakeShiftGateway(context: closedContext), close: close, signOut: signOut);

      expect(stateOf(c).phase, ServicePhase.offDuty);
      expect(controllerOf(c).shiftToSettleId, isNull);
      expect(close.summaryReads, 0, reason: 'le service d\'un autre chauffeur n\'est pas lu');
      expect(signOut.calls, 0);
      expect(trace.raw, isNull, reason: 'effacée');
      // Son accueil est normal : il peut prendre son service.
      expect(await controllerOf(c).requestStart(), StartOutcome.handled);
      expect(stateOf(c).phase, ServicePhase.checklist);
    });

    test('stockage illisible : l\'accueil n\'est pas bloqué et aucun service n\'est soldé à tort', () async {
      final SettleTrace trace = SettleTrace();
      await learnClosedWithQueuedCash(trace);
      trace.secure.failReads = true;

      final FakeCloseGateway close = FakeCloseGateway()..summary = demoSummary();
      final FakeSignOut signOut = FakeSignOut();
      final ProviderContainer c = await launch(trace, FakeShiftGateway(context: closedContext), close: close, signOut: signOut);

      expect(stateOf(c).phase, ServicePhase.offDuty);
      expect(controllerOf(c).shiftToSettleId, isNull);
      expect(signOut.calls, 0);
      expect(close.summaryReads, 0);
      expect(await controllerOf(c).requestStart(), StartOutcome.handled);
      expect(stateOf(c).phase, ServicePhase.checklist);
    });

    test('contenu mal formé : ignoré et effacé, accueil normal', () async {
      final SettleTrace trace = SettleTrace();
      trace.secure.values[SecureServiceToSettleStore.key] = '{pas du json';

      final FakeSignOut signOut = FakeSignOut();
      final ProviderContainer c = await launch(
        trace,
        FakeShiftGateway(context: closedContext),
        close: FakeCloseGateway()..summary = demoSummary(),
        signOut: signOut,
      );

      expect(stateOf(c).phase, ServicePhase.offDuty);
      expect(controllerOf(c).shiftToSettleId, isNull);
      expect(signOut.calls, 0);
      expect(trace.raw, isNull);
    });

    test('écriture impossible : le solde de cette vie se fait quand même', () async {
      final SettleTrace trace = SettleTrace();
      trace.secure.failWrites = true;
      final FakeShiftGateway gateway = FakeShiftGateway(context: ServiceContext(openShift: demoShift()));
      final FakeSignOut signOut = FakeSignOut();
      final ProviderContainer c = await launch(
        trace,
        gateway,
        close: FakeCloseGateway()..summary = demoSummary(),
        signOut: signOut,
      );
      gateway.context = closedContext;

      await controllerOf(c).recheckOpenShift();
      await pumpEventQueue();

      expect(closeOf(c).phase, ClosePhase.closed);
      expect(signOut.calls, 1);
    });

    test('le cœur rend un service ouvert au redémarrage : la trace est abandonnée, rien n\'est soldé', () async {
      final SettleTrace trace = SettleTrace();
      await learnClosedWithQueuedCash(trace);

      final FakeSignOut signOut = FakeSignOut();
      final ProviderContainer c = await launch(
        trace,
        FakeShiftGateway(context: ServiceContext(openShift: demoShift())),
        close: FakeCloseGateway()..summary = demoSummary(),
        signOut: signOut,
      );

      expect(stateOf(c).phase, ServicePhase.available);
      expect(controllerOf(c).shiftToSettleId, isNull);
      expect(signOut.calls, 0);
      expect(trace.raw, isNull);
    });

    test('le récapitulatif dit le service pas fermé : la trace est effacée tout de suite', () async {
      final SettleTrace trace = SettleTrace();
      final FakeShiftGateway gateway = FakeShiftGateway(context: ServiceContext(openShift: demoShift()));
      final FakeSignOut signOut = FakeSignOut();
      final ProviderContainer c = await launch(
        trace,
        gateway,
        close: FakeCloseGateway()..summary = demoOpenSummary(),
        signOut: signOut,
      );
      gateway.context = closedContext;

      await controllerOf(c).recheckOpenShift();
      await pumpEventQueue();

      expect(signOut.calls, 0);
      expect(controllerOf(c).shiftToSettleId, isNull);
      expect(trace.raw, isNull);
    });

    test('service soldé normalement : la fin de session n\'en laisse rien, et le chauffeur suivant ne la voit pas', () async {
      final SettleTrace trace = SettleTrace();
      final FakeShiftGateway gateway = FakeShiftGateway(context: ServiceContext(openShift: demoShift()));
      final FakeSignOut signOut = FakeSignOut();
      final ProviderContainer c = await launch(
        trace,
        gateway,
        close: FakeCloseGateway()..summary = demoSummary(),
        signOut: signOut,
      );
      gateway.context = closedContext;
      await controllerOf(c).recheckOpenShift();
      await pumpEventQueue();
      expect(signOut.calls, 1);
      expect(trace.raw, isNotNull, reason: 'gardée tant que la fin de session n\'a pas abouti');

      // La session prend fin pour de bon : le socle prévient les écouteurs.
      await c.read(listenerProvider).onUserChanged();

      expect(trace.raw, isNull);
      expect(await trace.store.read(), isNull);
    });

    test('déconnexion ou autre compte : la trace est effacée avant la reconstruction de l\'accueil', () async {
      final SettleTrace trace = SettleTrace();
      await learnClosedWithQueuedCash(trace);
      final ProviderContainer c = await launch(trace, FakeShiftGateway(context: closedContext));
      expect(trace.raw, isNotNull);

      await c.read(listenerProvider).onUserChanged();

      expect(trace.raw, isNull);
    });

    test('session expirée : la trace est effacée aussi', () async {
      final SettleTrace trace = SettleTrace();
      await learnClosedWithQueuedCash(trace);
      final ProviderContainer c = await launch(trace, FakeShiftGateway(context: closedContext));

      await c.read(listenerProvider).onSessionExpired();
      await pumpEventQueue();

      expect(trace.raw, isNull);
    });
  });

  group('trace lue plus lentement que le service : le chauffeur est déjà dans l\'ouverture', () {
    /// Trace gardée, lue seulement quand [gate] est libéré ; le service est lu tout de suite (fermé).
    Future<({ProviderContainer c, FakeShiftGateway gateway, FakeSignOut signOut, SettleTrace trace, Completer<void> gate})>
    slowTrace() async {
      final SettleTrace trace = SettleTrace();
      trace.secure.values[SecureServiceToSettleStore.key] = '{"user":"chauffeur-1","shift":"$shiftId"}';
      final Completer<void> gate = Completer<void>();
      final FakeShiftGateway gateway = FakeShiftGateway(context: closedContext);
      final FakeSignOut signOut = FakeSignOut();
      final ProviderContainer c = serviceContainer(
        gateway,
        close: FakeCloseGateway()..summary = demoSummary(),
        signOut: signOut,
        trace: trace,
        settleStore: _SlowRead(trace.store, gate.future),
      );
      c.read(serviceControllerProvider);
      await pumpEventQueue();
      expect(stateOf(c).phase, ServicePhase.offDuty);
      expect(controllerOf(c).shiftToSettleId, isNull, reason: 'la trace n\'est pas encore arrivée');
      return (c: c, gateway: gateway, signOut: signOut, trace: trace, gate: gate);
    }

    void tickAll(ProviderContainer c) {
      for (final ChecklistPoint point in ChecklistPoint.values) {
        controllerOf(c).togglePoint(point);
      }
    }

    void expectSettled(({ProviderContainer c, FakeShiftGateway gateway, FakeSignOut signOut, SettleTrace trace, Completer<void> gate}) r) {
      expect(closeOf(r.c).phase, ClosePhase.closed);
      expect(r.signOut.calls, 1);
      expect(r.trace.raw, isNotNull, reason: 'gardée jusqu\'à la fin de session');
    }

    test('en contrôle avant service : le parcours est abandonné, la trace gardée, le solde reprend', () async {
      final r = await slowTrace();
      controllerOf(r.c).startOpening();
      expect(stateOf(r.c).phase, ServicePhase.checklist);

      r.gate.complete();
      await pumpEventQueue();

      expect(stateOf(r.c).phase, ServicePhase.offDuty);
      expectSettled(r);
    });

    test('en saisie du kilométrage : le parcours est abandonné, la trace gardée, le solde reprend', () async {
      final r = await slowTrace();
      controllerOf(r.c).startOpening();
      tickAll(r.c);
      controllerOf(r.c).confirmChecklist();
      expect(stateOf(r.c).phase, ServicePhase.odometer);

      r.gate.complete();
      await pumpEventQueue();

      expect(stateOf(r.c).phase, ServicePhase.offDuty);
      expect(stateOf(r.c).odometerDigits, isEmpty);
      expectSettled(r);
    });

    Future<void> toSending(({ProviderContainer c, FakeShiftGateway gateway, FakeSignOut signOut, SettleTrace trace, Completer<void> gate}) r) async {
      r.gateway.gate = Completer<void>();
      controllerOf(r.c).startOpening();
      tickAll(r.c);
      controllerOf(r.c).confirmChecklist();
      for (final String d in '12500'.split('')) {
        controllerOf(r.c).typeDigit(d);
      }
      unawaited(controllerOf(r.c).validateOdometer());
      await pumpEventQueue();
      expect(stateOf(r.c).phase, ServicePhase.sending);
    }

    test('pendant l\'envoi, puis ouverture acceptée : le service ouvert l\'emporte, trace effacée, rien soldé', () async {
      final r = await slowTrace();
      await toSending(r);

      r.gate.complete();
      await pumpEventQueue();
      expect(stateOf(r.c).phase, ServicePhase.sending, reason: 'l\'envoi n\'est pas interrompu');
      expect(controllerOf(r.c).shiftToSettleId, shiftId);
      expect(r.trace.raw, contains(shiftId), reason: 'tant que le cœur n\'a pas répondu');
      expect(r.signOut.calls, 0);

      r.gateway.gate!.complete();
      await pumpEventQueue();

      expect(stateOf(r.c).phase, ServicePhase.available);
      expect(controllerOf(r.c).shiftToSettleId, isNull);
      expect(r.trace.raw, isNull);
      expect(r.signOut.calls, 0);
      expect(closeOf(r.c).phase, ClosePhase.idle);
    });

    test('pendant l\'envoi, puis ouverture refusée : retour à l\'accueil et solde, trace gardée jusqu\'à la fin', () async {
      final r = await slowTrace();
      r.gateway.answer = (int km) => const ShiftRefused(ServiceFailure.vehicleInShift);
      await toSending(r);

      r.gate.complete();
      await pumpEventQueue();
      expect(r.trace.raw, contains(shiftId));
      expect(r.signOut.calls, 0);

      r.gateway.gate!.complete();
      await pumpEventQueue();

      expect(stateOf(r.c).phase, ServicePhase.offDuty);
      expectSettled(r);
    });
  });

  group('ouverture en file et service à solder (« Actualiser », refus)', () {
    /// Redémarrage avec une ouverture restée en file (clé `k1`) et la trace du service fermé.
    Future<({ProviderContainer c, FakeShiftGateway gateway, FakeSignOut signOut, SettleTrace trace})> queuedWithTrace() async {
      final SettleTrace trace = SettleTrace();
      trace.secure.values[SecureServiceToSettleStore.key] = '{"user":"chauffeur-1","shift":"$shiftId"}';
      final FakeShiftGateway gateway = FakeShiftGateway(context: closedContext)..pendingKey = 'k1';
      final FakeSignOut signOut = FakeSignOut();
      final ProviderContainer c = await launch(
        trace,
        gateway,
        close: FakeCloseGateway()..summary = demoSummary(),
        signOut: signOut,
      );
      expect(stateOf(c).phase, ServicePhase.queued);
      expect(controllerOf(c).shiftToSettleId, shiftId);
      expect(signOut.calls, 0);
      return (c: c, gateway: gateway, signOut: signOut, trace: trace);
    }

    test('ouverture purgée de la file : « Actualiser » ne laisse pas « expirée », le solde reprend', () async {
      final r = await queuedWithTrace();
      r.gateway.pendingKey = null;

      await controllerOf(r.c).reload();
      await pumpEventQueue();

      expect(closeOf(r.c).phase, ClosePhase.closed);
      expect(r.signOut.calls, 1);
      expect(stateOf(r.c).phase, ServicePhase.offDuty);
    });

    test('service neuf rendu : l\'ancien n\'est plus à solder, une fermeture du neuf est prise en compte', () async {
      final r = await queuedWithTrace();
      final Shift other = Shift(
        id: '99999999-2222-4333-8444-555555555555',
        startedAt: demoNow,
        vehicle: demoVehicle,
        startOdometerKm: 12486,
      );
      r.gateway.context = ServiceContext(openShift: other, tablet: closedContext.tablet);

      await controllerOf(r.c).reload();
      await pumpEventQueue();

      expect(stateOf(r.c).phase, ServicePhase.available);
      expect(controllerOf(r.c).shiftToSettleId, isNull);
      expect(r.trace.raw, isNull);
      expect(r.signOut.calls, 0);

      r.gateway.context = closedContext;
      await controllerOf(r.c).recheckOpenShift();
      await pumpEventQueue();

      expect(controllerOf(r.c).shiftToSettleId, other.id, reason: 'la fermeture du service neuf n\'est plus ignorée');
    });

    test('trace arrivée en phase « en file », puis ouverture refusée : retour à l\'accueil et solde', () async {
      final SettleTrace trace = SettleTrace();
      trace.secure.values[SecureServiceToSettleStore.key] = '{"user":"chauffeur-1","shift":"$shiftId"}';
      final Completer<void> gate = Completer<void>();
      final FakeShiftGateway gateway = FakeShiftGateway(context: closedContext)..pendingKey = 'k1';
      final FakeSignOut signOut = FakeSignOut();
      final ProviderContainer c = serviceContainer(
        gateway,
        close: FakeCloseGateway()..summary = demoSummary(),
        signOut: signOut,
        trace: trace,
        settleStore: _SlowRead(trace.store, gate.future),
      );
      c.read(serviceControllerProvider);
      await pumpEventQueue();
      expect(stateOf(c).phase, ServicePhase.queued);
      expect(controllerOf(c).shiftToSettleId, isNull);

      gate.complete();
      await pumpEventQueue();
      expect(stateOf(c).phase, ServicePhase.queued, reason: 'l\'ouverture est partie : seule la réponse du cœur tranche');
      expect(controllerOf(c).shiftToSettleId, shiftId);
      expect(signOut.calls, 0);

      gateway.emit('k1', const ShiftRefused(ServiceFailure.vehicleInShift));
      await pumpEventQueue();

      expect(stateOf(c).phase, ServicePhase.offDuty);
      expect(closeOf(c).phase, ClosePhase.closed);
      expect(signOut.calls, 1);
      expect(trace.raw, isNotNull, reason: 'gardée jusqu\'à la fin de session');
    });
  });

  group('relecture du service qui croise l\'essai de solde', () {
    /// Service appris fermé, récapitulatif lent (retenu), puis « Actualiser » : la relecture est en cours.
    Future<({ProviderContainer c, FakeShiftGateway gateway, FakeCloseGateway close, FakeSignOut signOut, SettleTrace trace})>
    crossing() async {
      final SettleTrace trace = SettleTrace();
      final FakeShiftGateway gateway = FakeShiftGateway(context: ServiceContext(openShift: demoShift()));
      final FakeCloseGateway close = FakeCloseGateway()
        ..summary = demoSummary()
        ..summaryGate = Completer<void>();
      final FakeSignOut signOut = FakeSignOut();
      final ProviderContainer c = await launch(trace, gateway, close: close, signOut: signOut);
      gateway.context = closedContext;
      await controllerOf(c).recheckOpenShift();
      await pumpEventQueue();
      expect(close.summaryReads, 1);
      expect(stateOf(c).phase, ServicePhase.offDuty);
      gateway.loadGate = Completer<void>();
      unawaited(controllerOf(c).reload());
      await pumpEventQueue();
      expect(stateOf(c).phase, ServicePhase.loading);
      return (c: c, gateway: gateway, close: close, signOut: signOut, trace: trace);
    }

    test('le récapitulatif arrive pendant la relecture : le service reste à solder, la fin de la lecture solde', () async {
      final r = await crossing();

      r.close.summaryGate!.complete();
      await pumpEventQueue();

      expect(controllerOf(r.c).shiftToSettleId, shiftId, reason: 'jamais soldé pendant la relecture');
      expect(r.trace.raw, contains(shiftId));
      expect(r.signOut.calls, 0);

      r.gateway.loadGate!.complete();
      await pumpEventQueue();

      expect(closeOf(r.c).phase, ClosePhase.closed);
      expect(r.signOut.calls, 1);
    });

    test('la relecture finit avant le récapitulatif : le même essai solde', () async {
      final r = await crossing();

      r.gateway.loadGate!.complete();
      await pumpEventQueue();
      expect(r.signOut.calls, 0);
      expect(controllerOf(r.c).shiftToSettleId, shiftId);

      r.close.summaryGate!.complete();
      await pumpEventQueue();

      expect(closeOf(r.c).phase, ClosePhase.closed);
      expect(r.signOut.calls, 1);
    });
  });

  group('fermeture reprise de la file hors réseau, refusée parce que le service est déjà fermé', () {
    /// Démarrage hors réseau avec la fermeture du service en file (service pas lu).
    Future<({ProviderContainer c, FakeCloseGateway close, FakeSignOut signOut, FakeQueueGateway queue})> resumed(
      SettleTrace trace, {
      required List<OutboxPendingAction> queued,
    }) async {
      final FakeCloseGateway close = FakeCloseGateway()
        ..pendingShiftId = shiftId
        ..pendingKey = 'k-ferm'
        ..summary = demoSummary();
      final FakeSignOut signOut = FakeSignOut();
      final FakeQueueGateway queue = FakeQueueGateway(queued);
      final ProviderContainer c = await launch(
        trace,
        FakeShiftGateway()..loadError = offline,
        close: close,
        signOut: signOut,
        queue: queue,
      );
      expect(closeOf(c).phase, ClosePhase.queued, reason: 'attente de la fermeture enregistrée');
      return (c: c, close: close, signOut: signOut, queue: queue);
    }

    test('un encaissement attend : le service est à solder et gardé, la session se termine après l\'envoi', () async {
      final SettleTrace trace = SettleTrace();
      final r = await resumed(trace, queued: <OutboxPendingAction>[cashAction()]);

      r.close.emit('k-ferm', const CloseRefused(CloseFailure.shiftAlreadyClosed));
      await pumpEventQueue();

      expect(controllerOf(r.c).shiftToSettleId, shiftId);
      expect(trace.raw, contains(shiftId));
      expect(r.signOut.calls, 0, reason: 'la fin de session supprimerait l\'encaissement');
      expect(closeOf(r.c).phase, ClosePhase.idle);

      r.queue.items.clear();
      r.queue.publish();
      await pumpEventQueue();

      expect(closeOf(r.c).phase, ClosePhase.closed);
      expect(r.signOut.calls, 1);
    });

    test('un encaissement attend, puis l\'app redémarre : le solde reprend', () async {
      final SettleTrace trace = SettleTrace();
      final r = await resumed(trace, queued: <OutboxPendingAction>[cashAction()]);
      r.close.emit('k-ferm', const CloseRefused(CloseFailure.shiftAlreadyClosed));
      await pumpEventQueue();

      final FakeSignOut signOut = FakeSignOut();
      final ProviderContainer c = await launch(
        trace,
        FakeShiftGateway(context: closedContext),
        close: FakeCloseGateway()..summary = demoSummary(),
        signOut: signOut,
        queue: FakeQueueGateway(<OutboxPendingAction>[cashAction()]),
      );

      expect(controllerOf(c).shiftToSettleId, shiftId);
      expect(stateOf(c).phase, ServicePhase.offDuty);
      expect(signOut.calls, 0);
    });

    test('récapitulatif illisible au refus : l\'attente reste, et un redémarrage ne laisse pas la session ouverte', () async {
      final SettleTrace trace = SettleTrace();
      final r = await resumed(trace, queued: const <OutboxPendingAction>[]);
      r.close.summaryError = offline;

      r.close.emit('k-ferm', const CloseRefused(CloseFailure.shiftAlreadyClosed));
      await pumpEventQueue();

      expect(closeOf(r.c).phase, ClosePhase.uncertain);
      expect(r.signOut.calls, 0);
      expect(trace.raw, contains(shiftId));

      // App tuée puis relancée avant la lecture : le solde reprend, aucun service n'est ouvert.
      final FakeSignOut signOut = FakeSignOut();
      final ProviderContainer c = await launch(
        trace,
        FakeShiftGateway(context: closedContext),
        close: FakeCloseGateway()..summary = demoSummary(),
        signOut: signOut,
      );

      expect(closeOf(c).phase, ClosePhase.closed);
      expect(signOut.calls, 1);
    });

    test('rien n\'attend dans la file : récapitulatif puis fin de session, comme avant', () async {
      final SettleTrace trace = SettleTrace();
      final r = await resumed(trace, queued: const <OutboxPendingAction>[]);

      r.close.emit('k-ferm', const CloseRefused(CloseFailure.shiftAlreadyClosed));
      await pumpEventQueue();

      expect(closeOf(r.c).phase, ClosePhase.closed);
      expect(r.signOut.calls, 1);
    });
  });
}

/// Trace dont la lecture n'aboutit qu'une fois [gate] terminé (stockage lent).
class _SlowRead implements ServiceToSettleStore {
  _SlowRead(this._inner, this._gate);

  final ServiceToSettleStore _inner;
  final Future<void> _gate;

  @override
  Future<String?> read() async {
    await _gate;
    return _inner.read();
  }

  @override
  Future<void> write(String shiftId) => _inner.write(shiftId);

  @override
  Future<void> clear() => _inner.clear();
}
