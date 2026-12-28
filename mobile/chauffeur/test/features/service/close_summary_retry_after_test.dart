import 'package:chauffeur/features/service/close_controller.dart';
import 'package:chauffeur/features/service/close_gateway.dart';
import 'package:chauffeur/features/service/close_state.dart';
import 'package:chauffeur/features/service/service_controller.dart';
import 'package:chauffeur/features/service/service_scope_listener.dart';
import 'package:chauffeur/features/service/service_state.dart';
import 'package:chauffeur/features/service/shift_models.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';

import '../payment/cash_fakes.dart' show FakeNetworkStatus;
import 'service_fakes.dart';

/// Lecture du récapitulatif après un `Retry-After` du cœur (issue #774) : aucune lecture du
/// récapitulatif ne part avant le terme, l'écran garde l'état connu.
void main() {
  setUpAll(DakarTime.ensureInitialized);

  const Duration wait = Duration(seconds: 60);
  const ApiProblem tooMany = ApiProblem(status: 429, retryAfter: wait);
  const ServiceContext closed = ServiceContext(
    tablet: TabletInfo(vehicle: demoVehicle, lastOdometerKm: demoLastKm),
  );

  final Provider<ServiceScopeListener> listenerProvider = Provider<ServiceScopeListener>(
    (Ref ref) => ServiceScopeListener(ref),
  );

  late FakeNetworkStatus network;
  late DateTime now;
  late FakeShiftGateway gateway;
  late FakeCloseGateway close;
  late FakeSignOut signOut;

  setUp(() {
    network = FakeNetworkStatus();
    now = demoNow;
    gateway = FakeShiftGateway(context: ServiceContext(openShift: demoShift()));
    close = FakeCloseGateway()..summaryError = tooMany;
    signOut = FakeSignOut();
  });

  /// Conteneur sur « Disponible », chargement du démarrage terminé.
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
    expect(c.read(serviceControllerProvider).phase, ServicePhase.available);
    return c;
  }

  ServiceController serviceOf(ProviderContainer c) => c.read(serviceControllerProvider.notifier);
  CloseController closeOf(ProviderContainer c) => c.read(closeControllerProvider.notifier);
  ServiceState serviceState(ProviderContainer c) => c.read(serviceControllerProvider);
  CloseState closeState(ProviderContainer c) => c.read(closeControllerProvider);

  Future<void> networkBack() async {
    network.changes.add(true);
    await pumpEventQueue();
  }

  /// Le cœur a fermé le service : la relecture l'apprend et lance le solde.
  Future<void> closedElsewhere(ProviderContainer c) async {
    gateway.context = closed;
    await serviceOf(c).recheckOpenShift();
    await pumpEventQueue();
  }

  void summaryReadable() {
    close
      ..summaryError = null
      ..summary = demoSummary();
  }

  void expectStillToSettle(ProviderContainer c) {
    expect(serviceState(c).phase, ServicePhase.offDuty);
    expect(serviceState(c).contextUnavailable, isTrue);
    expect(serviceOf(c).shiftToSettleId, demoShiftId);
    expect(signOut.calls, 0);
  }

  group('service à solder', () {
    test('avant le terme, ni geste ni événement ne lisent ; au terme, « Actualiser » solde', () async {
      final ProviderContainer c = await available();
      await closedElsewhere(c);
      expect(close.summaryReads, 1);
      expectStillToSettle(c);
      summaryReadable();

      now = demoNow.add(const Duration(seconds: 59));
      await serviceOf(c).reload();
      await pumpEventQueue();
      expectStillToSettle(c);
      await networkBack();
      expectStillToSettle(c);
      expect(await serviceOf(c).requestStart(), StartOutcome.handled);
      await pumpEventQueue();
      serviceOf(c).retrySettle();
      await pumpEventQueue();
      expect(close.summaryReads, 1);
      expectStillToSettle(c);

      // Le terme passé ne relance rien de lui-même.
      now = demoNow.add(wait);
      await pumpEventQueue();
      expect(close.summaryReads, 1);

      await serviceOf(c).reload();
      await pumpEventQueue();
      expect(close.summaryReads, 2);
      expect(signOut.calls, 1);
    });

    test('au terme, le retour du réseau relit', () async {
      final ProviderContainer c = await available();
      await closedElsewhere(c);
      summaryReadable();
      now = demoNow.add(wait);
      await networkBack();

      expect(close.summaryReads, 2);
      expect(signOut.calls, 1);
    });

    test('horloge reculée : l\'attente ne dépasse jamais le délai demandé', () async {
      final ProviderContainer c = await available();
      await closedElsewhere(c);
      summaryReadable();
      now = demoNow.subtract(const Duration(hours: 1));
      await serviceOf(c).reload();
      await pumpEventQueue();

      expect(close.summaryReads, 2);
      expect(signOut.calls, 1);
    });

    test('la session finit pendant l\'attente : le chauffeur suivant n\'en hérite pas', () async {
      final ProviderContainer c = await available();
      await closedElsewhere(c);

      // Lecture en échec sans délai après la reconnexion : aucun nouveau terme n'est posé.
      close.summaryError = const NetworkUnavailable(NetworkFailure.unreachable);
      await c.read(listenerProvider).onSessionExpired();
      c.read(serviceControllerProvider);
      await pumpEventQueue();
      final int reads = close.summaryReads;
      await closeOf(c).settleClosedElsewhere(demoShiftId);

      expect(close.summaryReads, reads + 1);
    });

    for (final Duration? delay in <Duration?>[null, Duration.zero, const Duration(seconds: -5)]) {
      test('délai $delay : « Actualiser » relit tout de suite', () async {
        close.summaryError = ApiProblem(status: 429, retryAfter: delay);
        final ProviderContainer c = await available();
        await closedElsewhere(c);
        summaryReadable();
        await serviceOf(c).reload();
        await pumpEventQueue();

        expect(close.summaryReads, 2);
        expect(signOut.calls, 1);
      });
    }
  });

  group('autres lectures du récapitulatif', () {
    Future<void> closeService(ProviderContainer c) async {
      closeOf(c).start(demoShift());
      for (final String d in '12500'.split('')) {
        closeOf(c).typeDigit(d);
      }
      await closeOf(c).validateOdometer();
      await pumpEventQueue();
    }

    test('`NO_OPEN_SHIFT` puis « Actualiser » : rien avant le terme, puis le récapitulatif', () async {
      close.answer = (int km) => const CloseRefused(CloseFailure.shiftAlreadyClosed);
      final ProviderContainer c = await available();
      await closeService(c);
      expect(close.summaryReads, 1);
      expect(closeState(c).phase, ClosePhase.uncertain);
      summaryReadable();

      now = demoNow.add(const Duration(seconds: 59));
      await closeOf(c).reload();
      await pumpEventQueue();
      expect(close.summaryReads, 1);
      expect(closeState(c).phase, ClosePhase.uncertain);
      expect(signOut.calls, 0);

      now = demoNow.add(wait);
      await closeOf(c).reload();
      await pumpEventQueue();
      expect(close.summaryReads, 2);
      expect(signOut.calls, 1);
    });

    test('attente en file : un « Actualiser » refusé avec un délai suspend le suivant', () async {
      close.answer = (int km) => const CloseQueued('cle-fermeture');
      final ProviderContainer c = await available();
      await closeService(c);
      await closeOf(c).reload();
      expect(close.summaryReads, 1);

      summaryReadable();
      await closeOf(c).reload();
      expect(close.summaryReads, 1);
      expect(closeState(c).phase, ClosePhase.queued);

      now = demoNow.add(wait);
      await closeOf(c).reload();
      await pumpEventQueue();
      expect(close.summaryReads, 2);
      expect(signOut.calls, 1);
    });

    test('`NO_OPEN_SHIFT` pendant le délai : pas de lecture, état incertain', () async {
      close.answer = (int km) => const CloseRefused(CloseFailure.shiftAlreadyClosed);
      final ProviderContainer c = await available();
      await closeOf(c).settleClosedElsewhere(demoShiftId);
      expect(close.summaryReads, 1);
      summaryReadable();

      await closeService(c);

      expect(close.summaryReads, 1);
      expect(closeState(c).phase, ClosePhase.uncertain);
      expect(signOut.calls, 0);
    });

    test('fermeture en file au démarrage : délai noté, puis respecté', () async {
      final ProviderContainer c = await available();
      await closeOf(c).settleQueuedAtStart(demoShiftId);
      await closeOf(c).settleQueuedAtStart(demoShiftId);
      expect(close.summaryReads, 1);

      now = demoNow.add(wait);
      await closeOf(c).settleQueuedAtStart(demoShiftId);
      expect(close.summaryReads, 2);
    });

    test('fermeture rejouée pendant le chargement : délai noté, puis respecté', () async {
      final ProviderContainer c = await available();
      await closeOf(c).attach(demoShift());
      await closeOf(c).attach(demoShift());
      expect(close.summaryReads, 1);
      expect(closeState(c).phase, ClosePhase.idle);

      now = demoNow.add(wait);
      await closeOf(c).attach(demoShift());
      expect(close.summaryReads, 2);
    });
  });
}
