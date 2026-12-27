import 'dart:async';

import 'package:chauffeur/features/service/close_controller.dart';
import 'package:chauffeur/features/service/close_state.dart';
import 'package:chauffeur/features/service/service_controller.dart';
import 'package:chauffeur/features/service/service_scope_listener.dart';
import 'package:chauffeur/features/service/service_state.dart';
import 'package:chauffeur/features/service/shift_models.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';

import 'service_fakes.dart';

/// Lecture du dernier relevé du véhicule après un `Retry-After` du cœur (issue #776) : aucune
/// lecture ne part avant le terme, la saisie reste possible avec le kilométrage de début.
void main() {
  setUpAll(DakarTime.ensureInitialized);

  const Duration wait = Duration(seconds: 60);
  const ApiProblem tooMany = ApiProblem(status: 429, retryAfter: wait);
  const int readKm = 12500;

  final Provider<ServiceScopeListener> listenerProvider = Provider<ServiceScopeListener>(
    (Ref ref) => ServiceScopeListener(ref),
  );

  late DateTime now;
  late FakeCloseGateway close;

  setUp(() {
    now = demoNow;
    close = FakeCloseGateway()
      ..lastKm = readKm
      ..lastKmError = tooMany;
  });

  Future<ProviderContainer> available() async {
    final ProviderContainer c = serviceContainer(
      FakeShiftGateway(context: ServiceContext(openShift: demoShift())),
      close: close,
      signOut: FakeSignOut(),
      clock: () => now,
    );
    c.read(serviceControllerProvider);
    await pumpEventQueue();
    expect(c.read(serviceControllerProvider).phase, ServicePhase.available);
    return c;
  }

  CloseController closeOf(ProviderContainer c) => c.read(closeControllerProvider.notifier);
  CloseState closeState(ProviderContainer c) => c.read(closeControllerProvider);

  /// « Fermer mon service », lecture finie.
  Future<void> open(ProviderContainer c) async {
    closeOf(c).start(demoShift());
    await pumpEventQueue();
  }

  /// « Retour » puis « Fermer mon service ».
  Future<void> reopen(ProviderContainer c) async {
    closeOf(c).cancel();
    await open(c);
  }

  void type(ProviderContainer c, String digits) {
    for (final String d in digits.split('')) {
      closeOf(c).typeDigit(d);
    }
  }

  test('avant le terme, une réouverture ne lit rien ; au terme, elle relit', () async {
    final ProviderContainer c = await available();
    await open(c);
    expect(close.lastKmReads, 1);
    close.lastKmError = null;

    now = demoNow.add(const Duration(seconds: 59));
    await reopen(c);
    expect(close.lastKmReads, 1);
    expect(closeState(c).phase, ClosePhase.odometer);
    expect(closeState(c).lastReadingKm, isNull);

    // Le terme passé ne relance rien de lui-même.
    now = demoNow.add(wait);
    await pumpEventQueue();
    expect(close.lastKmReads, 1);

    await reopen(c);
    expect(close.lastKmReads, 2);
    expect(closeState(c).lastReadingKm, readKm);
  });

  test('pendant le délai, la validation n\'attend aucune lecture', () async {
    final ProviderContainer c = await available();
    await open(c);
    closeOf(c).cancel();
    // Une lecture qui partirait ne finirait jamais.
    close
      ..lastKmError = null
      ..lastKmGate = Completer<void>();
    closeOf(c).start(demoShift());
    type(c, '12500');
    unawaited(closeOf(c).validateOdometer());
    await pumpEventQueue();

    expect(close.closedWith, <int>[12500]);
    expect(close.lastKmReads, 1);
  });

  test('horloge reculée : l\'attente ne dépasse jamais le délai demandé', () async {
    final ProviderContainer c = await available();
    await open(c);
    close.lastKmError = null;
    now = demoNow.subtract(const Duration(hours: 1));
    await reopen(c);

    expect(close.lastKmReads, 2);
    expect(closeState(c).lastReadingKm, readKm);
  });

  test('le délai du dernier relevé ne suspend pas le récapitulatif', () async {
    final ProviderContainer c = await available();
    await open(c);
    closeOf(c).cancel();
    await closeOf(c).settleQueuedAtStart(demoShiftId);

    expect(close.summaryReads, 1);
  });

  test('la session finit pendant l\'attente : le chauffeur suivant n\'en hérite pas', () async {
    final ProviderContainer c = await available();
    await open(c);
    close.lastKmError = null;

    await c.read(listenerProvider).onSessionExpired();
    c.read(serviceControllerProvider);
    await pumpEventQueue();
    await open(c);

    expect(close.lastKmReads, 2);
    expect(closeState(c).lastReadingKm, readKm);
  });

  test('réponse d\'une session finie : aucun délai posé pour la suivante', () async {
    final ProviderContainer c = await available();
    final Completer<void> gate = Completer<void>();
    close.lastKmGate = gate;
    await open(c);

    await c.read(listenerProvider).onSessionExpired();
    c.read(serviceControllerProvider);
    await pumpEventQueue();
    c.read(closeControllerProvider);
    // Le refus de l'ancienne session arrive maintenant.
    gate.complete();
    await pumpEventQueue();

    close
      ..lastKmGate = null
      ..lastKmError = null;
    await open(c);
    expect(close.lastKmReads, 2);
    expect(closeState(c).lastReadingKm, readKm);
  });

  for (final Duration? delay in <Duration?>[null, Duration.zero, const Duration(seconds: -5)]) {
    test('délai $delay : la réouverture relit tout de suite', () async {
      close.lastKmError = ApiProblem(status: 429, retryAfter: delay);
      final ProviderContainer c = await available();
      await open(c);
      close.lastKmError = null;
      await reopen(c);

      expect(close.lastKmReads, 2);
      expect(closeState(c).lastReadingKm, readKm);
    });
  }
}
