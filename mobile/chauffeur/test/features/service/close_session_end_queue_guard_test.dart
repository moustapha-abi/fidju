import 'package:chauffeur/features/service/close_controller.dart';
import 'package:chauffeur/features/service/close_gateway.dart';
import 'package:chauffeur/features/service/close_state.dart';
import 'package:chauffeur/features/service/shift_models.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';

import '../queue/queue_fakes.dart' show FakeQueueGateway, cashAction;
import 'service_fakes.dart';

/// Fin de session après un service lu fermé par le cœur (issue #699) : la fin de session supprime la
/// file locale (`OutboxRepository.onUserChanged`). Un récapitulatif fermé qui n'est pas la réponse
/// directe de la fermeture de ce téléphone (le gestionnaire a pu fermer le service) ne termine donc la
/// session que si aucune action (encaissement en espèces…) n'attend dans la file, la fermeture du
/// service elle-même exceptée.
void main() {
  setUpAll(DakarTime.ensureInitialized);

  OutboxPendingAction ownClose() => OutboxPendingAction(
    idempotencyKey: 'k-ferm',
    method: 'POST',
    path: closeShiftPath(demoShift().id),
    createdAt: demoNow,
  );

  ({ProviderContainer c, FakeSignOut signOut, FakeCloseGateway close}) build(
    List<OutboxPendingAction> queued, {
    FakeCloseGateway? close,
  }) {
    final FakeCloseGateway gateway = close ?? (FakeCloseGateway()..summary = demoSummary());
    final FakeSignOut signOut = FakeSignOut();
    final ProviderContainer c = serviceContainer(
      FakeShiftGateway(context: ServiceContext(openShift: demoShift())),
      close: gateway,
      signOut: signOut,
      queue: FakeQueueGateway(queued),
    );
    return (c: c, signOut: signOut, close: gateway);
  }

  CloseController controllerOf(ProviderContainer c) => c.read(closeControllerProvider.notifier);
  ClosePhase phaseOf(ProviderContainer c) => c.read(closeControllerProvider).phase;

  group('« Actualiser » d\'une fermeture en attente (reload)', () {
    Future<({ProviderContainer c, FakeSignOut signOut})> atQueued(List<OutboxPendingAction> queued) async {
      final FakeCloseGateway close = FakeCloseGateway()
        ..summary = demoSummary()
        ..answer = ((int km) => const CloseQueued('k-ferm'));
      final built = build(queued, close: close);
      final CloseController ctrl = controllerOf(built.c);
      ctrl.start(demoShift());
      for (final String digit in '12538'.split('')) {
        ctrl.typeDigit(digit);
      }
      await pumpEventQueue();
      await ctrl.validateOdometer();
      await pumpEventQueue();
      expect(phaseOf(built.c), ClosePhase.queued);
      return (c: built.c, signOut: built.signOut);
    }

    test('un encaissement en espèces attend : la session n\'est pas terminée, l\'attente reste', () async {
      final r = await atQueued(<OutboxPendingAction>[cashAction(), ownClose()]);

      await controllerOf(r.c).reload();

      expect(phaseOf(r.c), ClosePhase.queued);
      expect(r.signOut.calls, 0);
    });

    test('seule la fermeture du service elle-même est en file : la fin de session a lieu', () async {
      final r = await atQueued(<OutboxPendingAction>[ownClose()]);

      await controllerOf(r.c).reload();

      expect(phaseOf(r.c), ClosePhase.closed);
      expect(r.signOut.calls, 1);
    });
  });

  group('fermeture en file retrouvée au démarrage (settleQueuedAtStart)', () {
    test('un encaissement en espèces attend : rien n\'est terminé', () async {
      final b = build(<OutboxPendingAction>[cashAction()]);

      await controllerOf(b.c).settleQueuedAtStart(demoShift().id);

      expect(phaseOf(b.c), ClosePhase.idle);
      expect(b.signOut.calls, 0);
    });

    test('file vide : récapitulatif puis fin de session', () async {
      final b = build(const <OutboxPendingAction>[]);

      await controllerOf(b.c).settleQueuedAtStart(demoShift().id);

      expect(phaseOf(b.c), ClosePhase.closed);
      expect(b.signOut.calls, 1);
    });
  });

  group('fermeture rejouée pendant le chargement (attach, _reconcileClosed)', () {
    test('un encaissement en espèces attend : « Disponible » reste, aucune fin de session', () async {
      final b = build(<OutboxPendingAction>[cashAction()]);

      await controllerOf(b.c).attach(demoShift());

      expect(phaseOf(b.c), ClosePhase.idle);
      expect(b.signOut.calls, 0);
    });

    test('file vide : récapitulatif puis fin de session', () async {
      final b = build(const <OutboxPendingAction>[]);

      await controllerOf(b.c).attach(demoShift());

      expect(phaseOf(b.c), ClosePhase.closed);
      expect(b.signOut.calls, 1);
    });
  });
}
