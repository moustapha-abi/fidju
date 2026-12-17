import 'dart:async';

import 'package:chauffeur/features/service/close_controller.dart';
import 'package:chauffeur/features/service/close_gateway.dart';
import 'package:chauffeur/features/service/close_state.dart';
import 'package:chauffeur/features/service/closed_recap.dart';
import 'package:chauffeur/features/service/service_controller.dart';
import 'package:chauffeur/features/service/service_scope_listener.dart';
import 'package:chauffeur/features/service/service_state.dart';
import 'package:chauffeur/features/service/shift_gateway.dart';
import 'package:chauffeur/features/service/shift_models.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';

import 'service_fakes.dart';

/// Envoi d'ouverture ou de fermeture en vol (L1-MOB-00f, issue #699) : la réponse d'un
/// chauffeur A, arrivée après la fin de sa session et la connexion d'un chauffeur B,
/// n'est appliquée ni à l'écran ni à l'état de B. Sans changement de session, elle
/// s'applique comme avant.
///
/// Le changement de session est celui de l'app : `ServiceScopeListener` (fin de session
/// puis changement de compte) invalide les contrôleurs, que B relit ensuite.
void main() {
  setUpAll(DakarTime.ensureInitialized);

  final Provider<ServiceScopeListener> listenerProvider = Provider<ServiceScopeListener>(
    (Ref ref) => ServiceScopeListener(ref),
  );

  /// Service du chauffeur B, distinct de celui de A (`demoShift`).
  Shift shiftOfB() => Shift(
    id: '99999999-aaaa-4bbb-8ccc-dddddddddddd',
    startedAt: demoNow,
    vehicle: demoVehicle,
    startOdometerKm: 20000,
  );

  /// La session de A prend fin, puis B se connecte : le listener de session invalide les
  /// contrôleurs, que l'écran de B relit.
  Future<void> endSessionOfA(ProviderContainer c) async {
    await c.read(listenerProvider).onSessionExpired();
    await c.read(listenerProvider).onUserChanged();
    c.read(serviceControllerProvider);
    c.read(closeControllerProvider);
    await pumpEventQueue();
  }

  /// La session de A prend fin, mais personne n'a encore relu les contrôleurs : ils sont
  /// invalidés, pas reconstruits. `ref.mounted` est encore vrai à ce moment (riverpod 3.0.3).
  Future<void> invalidateOnly(ProviderContainer c) async {
    await c.read(listenerProvider).onSessionExpired();
    await c.read(listenerProvider).onUserChanged();
  }

  group('ouverture du service', () {
    ServiceController controllerOf(ProviderContainer c) => c.read(serviceControllerProvider.notifier);
    ServiceState stateOf(ProviderContainer c) => c.read(serviceControllerProvider);

    void reachOdometer(ProviderContainer c) {
      final ServiceController controller = controllerOf(c);
      controller.startOpening();
      for (final ChecklistPoint point in ChecklistPoint.values) {
        controller.togglePoint(point);
      }
      controller.confirmChecklist();
      expect(stateOf(c).phase, ServicePhase.odometer);
    }

    void enter(ProviderContainer c, String digits) {
      for (final String d in digits.split('')) {
        controllerOf(c).typeDigit(d);
      }
    }

    Future<ProviderContainer> startedOffDuty(FakeShiftGateway gateway, FakeSignOut signOut) async {
      final ProviderContainer c = serviceContainer(gateway, signOut: signOut);
      c.read(serviceControllerProvider);
      await pumpEventQueue();
      expect(stateOf(c).phase, ServicePhase.offDuty);
      return c;
    }

    /// B est au contrôle avant service, un seul point touché.
    void expectBUntouched(ProviderContainer c, FakeSignOut signOut) {
      final ServiceState b = stateOf(c);
      expect(b.phase, ServicePhase.checklist);
      expect(b.checked, <ChecklistPoint>{ChecklistPoint.tiresAndBrakes});
      expect(b.shift, isNull);
      expect(b.failure, isNull);
      expect(b.traceId, isNull);
      expect(signOut.calls, 0);
      expect(c.read(closedRecapProvider), isNull);
    }

    final List<(String, OpenShiftResult? Function(), Object?)> lateAnswers =
        <(String, OpenShiftResult? Function(), Object?)>[
          ('ouverture acceptée', () => ShiftOpened(demoShift(km: 12500)), null),
          ('401 : session requise', () => const ShiftRefused(ServiceFailure.sessionRequired), null),
          (
            '403 TABLET_REVOKED : téléphone refusé',
            () => const ShiftRefused(ServiceFailure.tabletRefused, traceId: 'T-A'),
            null,
          ),
          (
            '409 SHIFT_ALREADY_OPEN',
            () => const ShiftRefused(ServiceFailure.shiftAlreadyOpen, traceId: 'T-A'),
            null,
          ),
          ('422 relevé invalide', () => const ShiftRefused(ServiceFailure.odometerInvalid), null),
          ('mise en file', () => const ShiftQueued('key-A'), null),
          ('état inconnu', () => const ShiftUnknown(), null),
          ('erreur interne', () => null, StateError('panne')),
        ];

    for (final (String label, OpenShiftResult? Function() answer, Object? error) in lateAnswers) {
      test('A envoie, sa session finit, B se connecte, la réponse de A arrive ($label) : B n’est pas touché', () async {
        final FakeSignOut signOut = FakeSignOut();
        final FakeShiftGateway gateway = FakeShiftGateway()
          ..gate = Completer<void>()
          ..answer = ((int km) => answer()!)
          ..openError = error;
        final ProviderContainer c = await startedOffDuty(gateway, signOut);
        reachOdometer(c);
        enter(c, '12500');

        final Future<void> sending = controllerOf(c).validateOdometer();
        await pumpEventQueue();
        expect(stateOf(c).phase, ServicePhase.sending);
        expect(gateway.openedWith, <int>[12500]);

        await endSessionOfA(c);
        expect(stateOf(c).phase, ServicePhase.offDuty);
        controllerOf(c).startOpening();
        controllerOf(c).togglePoint(ChecklistPoint.tiresAndBrakes);
        expectBUntouched(c, signOut);

        gateway.gate!.complete();
        await sending;
        await pumpEventQueue();

        expectBUntouched(c, signOut);
        // Une ouverture mise en file par A n'est pas suivie pour B.
        gateway.emit('key-A', ShiftOpened(demoShift()));
        await pumpEventQueue();
        expectBUntouched(c, signOut);
        expect(gateway.openedWith, <int>[12500]);
      });
    }

    test('la relecture du relevé de A finit après la connexion de B : la validation de A n’envoie pas le relevé de B', () async {
      final FakeSignOut signOut = FakeSignOut();
      final Completer<void> readingGate = Completer<void>();
      final FakeShiftGateway gateway = FakeShiftGateway()
        // Lecture 1 : démarrage de A ; 2 : relecture du relevé de A (retenue) ; ensuite, B.
        ..onLoad = ((int call) async {
          if (call == 2) await readingGate.future;
        });
      final ProviderContainer c = await startedOffDuty(gateway, signOut);
      reachOdometer(c);
      enter(c, '12500');
      final Future<void> validating = controllerOf(c).validateOdometer();
      await pumpEventQueue();
      expect(stateOf(c).phase, ServicePhase.odometer);

      await endSessionOfA(c);
      reachOdometer(c);
      enter(c, '12600');
      await pumpEventQueue();

      readingGate.complete();
      await validating;
      await pumpEventQueue();

      // Rien n'est envoyé : ni le relevé de A, ni celui de B que A aurait validé à sa place.
      expect(gateway.openedWith, isEmpty);
      expect(stateOf(c).phase, ServicePhase.odometer);
      expect(stateOf(c).odometerDigits, '12600');
      expect(signOut.calls, 0);
    });

    test('la réponse de A arrive après l’invalidation et avant toute relecture : rien n’est appliqué, B repart de zéro', () async {
      final FakeSignOut signOut = FakeSignOut();
      final FakeShiftGateway gateway = FakeShiftGateway()..gate = Completer<void>();
      final ProviderContainer c = await startedOffDuty(gateway, signOut);
      reachOdometer(c);
      enter(c, '12500');
      final Future<void> sending = controllerOf(c).validateOdometer();
      await pumpEventQueue();
      expect(stateOf(c).phase, ServicePhase.sending);

      await invalidateOnly(c);
      gateway.gate!.complete();
      await sending;
      await pumpEventQueue();

      // B se connecte seulement maintenant : son contrôleur est neuf, rien de A.
      expect(stateOf(c).phase, ServicePhase.loading);
      await pumpEventQueue();
      expect(stateOf(c).phase, ServicePhase.offDuty);
      expect(stateOf(c).shift, isNull);
      expect(gateway.openedWith, <int>[12500]);
      expect(signOut.calls, 0);
    });

    test('même chauffeur : la réponse tardive s’applique (service ouvert)', () async {
      final FakeSignOut signOut = FakeSignOut();
      final FakeShiftGateway gateway = FakeShiftGateway()..gate = Completer<void>();
      final ProviderContainer c = await startedOffDuty(gateway, signOut);
      reachOdometer(c);
      enter(c, '12500');

      final Future<void> sending = controllerOf(c).validateOdometer();
      await pumpEventQueue();
      expect(stateOf(c).phase, ServicePhase.sending);
      gateway.gate!.complete();
      await sending;

      expect(stateOf(c).phase, ServicePhase.available);
      expect(stateOf(c).shift?.startOdometerKm, 12500);
      expect(gateway.openedWith, <int>[12500]);
    });

    test('même chauffeur : un refus tardif s’applique, l’ouverture mise en file est suivie', () async {
      final FakeSignOut signOut = FakeSignOut();
      final FakeShiftGateway gateway = FakeShiftGateway()
        ..gate = Completer<void>()
        ..answer = ((int km) => const ShiftRefused(ServiceFailure.tabletRefused, traceId: 'T-1'));
      final ProviderContainer c = await startedOffDuty(gateway, signOut);
      reachOdometer(c);
      enter(c, '12500');
      final Future<void> refused = controllerOf(c).validateOdometer();
      await pumpEventQueue();
      gateway.gate!.complete();
      await refused;
      expect(stateOf(c).phase, ServicePhase.refused);
      expect(stateOf(c).failure, ServiceFailure.tabletRefused);
      expect(stateOf(c).traceId, 'T-1');

      final FakeShiftGateway queuedGateway = FakeShiftGateway()
        ..gate = Completer<void>()
        ..answer = ((int km) => const ShiftQueued('key-1'));
      final ProviderContainer q = await startedOffDuty(queuedGateway, signOut);
      reachOdometer(q);
      enter(q, '12500');
      final Future<void> queuing = controllerOf(q).validateOdometer();
      await pumpEventQueue();
      queuedGateway.gate!.complete();
      await queuing;
      expect(stateOf(q).phase, ServicePhase.queued);
      queuedGateway.emit('key-1', ShiftOpened(demoShift(km: 12500)));
      await pumpEventQueue();
      expect(stateOf(q).phase, ServicePhase.available);
    });

    test('même chauffeur : la relecture du relevé finie, la validation envoie', () async {
      final Completer<void> readingGate = Completer<void>();
      final FakeShiftGateway gateway = FakeShiftGateway()
        ..onLoad = ((int call) async {
          if (call == 2) await readingGate.future;
        });
      final ProviderContainer c = await startedOffDuty(gateway, FakeSignOut());
      reachOdometer(c);
      enter(c, '12500');
      final Future<void> validating = controllerOf(c).validateOdometer();
      await pumpEventQueue();
      expect(gateway.openedWith, isEmpty);

      readingGate.complete();
      await validating;

      expect(gateway.openedWith, <int>[12500]);
      expect(stateOf(c).phase, ServicePhase.available);
    });
  });

  group('fermeture du service', () {
    CloseController controllerOf(ProviderContainer c) => c.read(closeControllerProvider.notifier);
    CloseState stateOf(ProviderContainer c) => c.read(closeControllerProvider);

    void enter(ProviderContainer c, String digits) {
      for (final String d in digits.split('')) {
        controllerOf(c).typeDigit(d);
      }
    }

    ProviderContainer container(FakeCloseGateway close, FakeSignOut signOut) {
      final ProviderContainer c = serviceContainer(FakeShiftGateway(), close: close, signOut: signOut);
      c.read(closeControllerProvider);
      return c;
    }

    /// B est à la saisie du kilométrage de fin de son service.
    void expectBUntouched(ProviderContainer c, FakeSignOut signOut) {
      final CloseState b = stateOf(c);
      expect(b.phase, ClosePhase.odometer);
      expect(b.shift?.id, shiftOfB().id);
      expect(b.odometerDigits, '20100');
      expect(b.failure, isNull);
      expect(b.traceId, isNull);
      expect(b.summary, isNull);
      expect(b.queuedAside, isFalse);
      expect(signOut.calls, 0);
      expect(c.read(closedRecapProvider), isNull);
    }

    final List<(String, CloseShiftResult? Function(), Object?)> lateAnswers =
        <(String, CloseShiftResult? Function(), Object?)>[
          ('fermeture acceptée', () => ShiftClosed(demoSummary()), null),
          ('401 : session requise', () => const CloseRefused(CloseFailure.sessionRequired), null),
          (
            '403 TABLET_REVOKED : téléphone refusé',
            () => const CloseRefused(CloseFailure.tabletRefused, traceId: 'T-A'),
            null,
          ),
          ('409 RIDE_IN_PROGRESS', () => const CloseRefused(CloseFailure.rideInProgress), null),
          ('422 relevé invalide', () => const CloseRefused(CloseFailure.odometerInvalid), null),
          ('mise en file', () => const CloseQueued('key-A'), null),
          ('état inconnu', () => const CloseUnknown(), null),
          ('erreur interne', () => null, StateError('panne')),
        ];

    for (final (String label, CloseShiftResult? Function() answer, Object? error) in lateAnswers) {
      test('A ferme, sa session finit, B se connecte, la réponse de A arrive ($label) : B n’est pas touché', () async {
        final FakeSignOut signOut = FakeSignOut();
        final FakeCloseGateway close = FakeCloseGateway()
          ..gate = Completer<void>()
          ..answer = ((int km) => answer()!)
          ..closeError = error;
        final ProviderContainer c = container(close, signOut);
        controllerOf(c).start(demoShift());
        enter(c, '12538');
        final Future<void> closing = controllerOf(c).validateOdometer();
        await pumpEventQueue();
        expect(stateOf(c).phase, ClosePhase.sending);

        await endSessionOfA(c);
        expect(stateOf(c).phase, ClosePhase.idle);
        controllerOf(c).start(shiftOfB());
        enter(c, '20100');
        expectBUntouched(c, signOut);

        close.gate!.complete();
        await closing;
        await pumpEventQueue();

        expectBUntouched(c, signOut);
        // La fermeture mise en file par A n'est pas suivie pour B.
        close.emit('key-A', ShiftClosed(demoSummary()));
        await pumpEventQueue();
        expectBUntouched(c, signOut);
        expect(close.closedShiftIds, <String>[demoShift().id]);
      });
    }

    test('la relecture du relevé de A finit après la connexion de B : la validation de A ne ferme pas le service de B', () async {
      final FakeSignOut signOut = FakeSignOut();
      final FakeCloseGateway close = FakeCloseGateway()..lastKmGate = Completer<void>();
      final ProviderContainer c = container(close, signOut);
      controllerOf(c).start(demoShift());
      enter(c, '12538');
      final Future<void> validating = controllerOf(c).validateOdometer();
      await pumpEventQueue();
      expect(stateOf(c).phase, ClosePhase.odometer);

      await endSessionOfA(c);
      controllerOf(c).start(shiftOfB());
      enter(c, '20100');

      close.lastKmGate!.complete();
      await validating;
      await pumpEventQueue();

      // Rien n'est envoyé : ni le service de A, ni celui de B que A aurait fermé à sa place.
      expect(close.closedShiftIds, isEmpty);
      expectBUntouched(c, signOut);
    });

    test('la reprise d’une fermeture en file lue pour A n’est pas attribuée à B (attach)', () async {
      final FakeSignOut signOut = FakeSignOut();
      final _GatedPendingClose close = _GatedPendingClose()
        ..pendingKey = 'key-A'
        ..pendingGate = Completer<void>();
      final ProviderContainer c = container(close, signOut);
      final Future<void> attaching = controllerOf(c).attach(demoShift());
      await pumpEventQueue();

      await endSessionOfA(c);
      close.pendingGate!.complete();
      await attaching;
      await pumpEventQueue();

      expect(stateOf(c).phase, ClosePhase.idle);
      expect(stateOf(c).shift, isNull);
      expect(stateOf(c).queuedAside, isFalse);
      close.emit('key-A', ShiftClosed(demoSummary()));
      await pumpEventQueue();
      expect(stateOf(c).phase, ClosePhase.idle);
      expect(signOut.calls, 0);
      expect(c.read(closedRecapProvider), isNull);
    });

    test('la reprise hors réseau d’une fermeture de A n’est pas attribuée à B (resumeQueuedAtStart)', () async {
      final FakeSignOut signOut = FakeSignOut();
      final _GatedPendingClose close = _GatedPendingClose()
        ..pendingKey = 'key-A'
        ..pendingGate = Completer<void>();
      final ProviderContainer c = container(close, signOut);
      final Future<bool> resuming = controllerOf(c).resumeQueuedAtStart(demoShift().id);
      await pumpEventQueue();

      await endSessionOfA(c);
      close.pendingGate!.complete();
      final bool shown = await resuming;
      await pumpEventQueue();

      expect(shown, isFalse);
      expect(stateOf(c).phase, ClosePhase.idle);
      expect(stateOf(c).queuedShiftId, isNull);
      close.emit('key-A', ShiftClosed(demoSummary()));
      await pumpEventQueue();
      expect(stateOf(c).phase, ClosePhase.idle);
      expect(signOut.calls, 0);
    });

    test('la réponse de A arrive après l’invalidation et avant toute relecture : ni récapitulatif ni fin de session', () async {
      final FakeSignOut signOut = FakeSignOut();
      final FakeCloseGateway close = FakeCloseGateway()..gate = Completer<void>();
      final ProviderContainer c = container(close, signOut);
      controllerOf(c).start(demoShift());
      enter(c, '12538');
      final Future<void> closing = controllerOf(c).validateOdometer();
      await pumpEventQueue();
      expect(stateOf(c).phase, ClosePhase.sending);

      await invalidateOnly(c);
      close.gate!.complete();
      await closing;
      await pumpEventQueue();

      // Aucune fin de session n'a été lancée pour le chauffeur qui se connecte ensuite.
      expect(signOut.calls, 0);
      expect(c.read(closedRecapProvider), isNull);
      expect(stateOf(c).phase, ClosePhase.idle);
      expect(stateOf(c).shift, isNull);
      expect(close.closedShiftIds, <String>[demoShift().id]);
    });

    test('même chauffeur : la réponse tardive s’applique (récapitulatif et fin de session)', () async {
      final FakeSignOut signOut = FakeSignOut();
      final FakeCloseGateway close = FakeCloseGateway()..gate = Completer<void>();
      final ProviderContainer c = container(close, signOut);
      controllerOf(c).start(demoShift());
      enter(c, '12538');
      final Future<void> closing = controllerOf(c).validateOdometer();
      await pumpEventQueue();
      expect(stateOf(c).phase, ClosePhase.sending);

      close.gate!.complete();
      await closing;
      await pumpEventQueue();

      expect(stateOf(c).phase, ClosePhase.closed);
      expect(c.read(closedRecapProvider)?.summary.shiftId, demoShift().id);
      expect(signOut.calls, 1);
    });

    test('même chauffeur : un refus tardif s’applique, une fermeture en file est suivie', () async {
      final FakeSignOut signOut = FakeSignOut();
      final FakeCloseGateway refusing = FakeCloseGateway()
        ..gate = Completer<void>()
        ..answer = ((int km) => const CloseRefused(CloseFailure.rideInProgress, traceId: 'T-1'));
      final ProviderContainer c = container(refusing, signOut);
      controllerOf(c).start(demoShift());
      enter(c, '12538');
      final Future<void> closing = controllerOf(c).validateOdometer();
      await pumpEventQueue();
      refusing.gate!.complete();
      await closing;
      expect(stateOf(c).phase, ClosePhase.refused);
      expect(stateOf(c).failure, CloseFailure.rideInProgress);
      expect(stateOf(c).traceId, 'T-1');
      expect(signOut.calls, 0);

      final FakeCloseGateway queuing = FakeCloseGateway()
        ..gate = Completer<void>()
        ..answer = ((int km) => const CloseQueued('key-1'));
      final ProviderContainer q = container(queuing, signOut);
      controllerOf(q).start(demoShift());
      enter(q, '12538');
      final Future<void> queued = controllerOf(q).validateOdometer();
      await pumpEventQueue();
      queuing.gate!.complete();
      await queued;
      expect(stateOf(q).phase, ClosePhase.queued);
      queuing.emit('key-1', ShiftClosed(demoSummary()));
      await pumpEventQueue();
      expect(stateOf(q).phase, ClosePhase.closed);
      expect(signOut.calls, 1);
    });

    test('même chauffeur : la relecture du relevé finie, la validation envoie', () async {
      final FakeSignOut signOut = FakeSignOut();
      final FakeCloseGateway close = FakeCloseGateway()..lastKmGate = Completer<void>();
      final ProviderContainer c = container(close, signOut);
      controllerOf(c).start(demoShift());
      enter(c, '12538');
      final Future<void> validating = controllerOf(c).validateOdometer();
      await pumpEventQueue();
      expect(close.closedWith, isEmpty);

      close.lastKmGate!.complete();
      await validating;
      await pumpEventQueue();

      expect(close.closedWith, <int>[12538]);
      expect(stateOf(c).phase, ClosePhase.closed);
      expect(signOut.calls, 1);
    });
  });
}

/// Faux accès à la fermeture dont la lecture de la file attend un signal : la reprise
/// d'une fermeture en file est « en vol » pendant que la session change.
class _GatedPendingClose extends FakeCloseGateway {
  Completer<void>? pendingGate;

  @override
  Future<String?> pendingCloseKey(String shiftId) async {
    if (pendingGate != null) await pendingGate!.future;
    return super.pendingCloseKey(shiftId);
  }
}
