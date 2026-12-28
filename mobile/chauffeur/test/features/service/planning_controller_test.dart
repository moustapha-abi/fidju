import 'dart:async';

import 'package:chauffeur/features/service/planning/planning_controller.dart';
import 'package:chauffeur/features/service/planning/planning_gateway.dart';
import 'package:chauffeur/features/service/planning/planning_models.dart';
import 'package:chauffeur/features/service/planning/planning_state.dart';
import 'package:chauffeur/features/service/service_scope_listener.dart';
import 'package:chauffeur/features/service/shift_gateway.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';

import 'service_fakes.dart';

/// Réseau dont le test fait varier l'état.
class _Network implements NetworkStatus {
  final StreamController<bool> changes = StreamController<bool>.broadcast();

  @override
  Future<bool> get isOnline async => true;

  @override
  Stream<bool> get onlineChanges => changes.stream;
}

/// Passerelle dont chaque lecture attend sa propre réponse.
class _ManualGateway implements PlanningGateway {
  final List<Completer<List<PlannedShift>>> calls = <Completer<List<PlannedShift>>>[];

  @override
  Future<List<PlannedShift>> load() {
    final Completer<List<PlannedShift>> call = Completer<List<PlannedShift>>();
    calls.add(call);
    return call.future;
  }
}

void main() {
  setUpAll(DakarTime.ensureInitialized);

  ProviderContainer containerFor(FakePlanningGateway planning, {DateTime Function()? clock, _Network? network}) {
    final ProviderContainer c = ProviderContainer(
      overrides: <Override>[
        planningGatewayProvider.overrideWithValue(planning),
        serviceClockProvider.overrideWithValue(clock ?? () => demoNow),
        networkStatusProvider.overrideWithValue(network ?? _Network()),
      ],
    );
    addTearDown(c.dispose);
    return c;
  }

  test('au départ une lecture est en cours, sans version', () {
    final ProviderContainer c = containerFor(FakePlanningGateway()..gate = Completer<void>());

    final PlanningState state = c.read(planningControllerProvider);

    expect(state.loading, isTrue);
    expect(state.shifts, isNull);
    expect(state.hasVersion, isFalse);
  });

  test('lecture réussie : créneaux et heure de réception gardés', () async {
    final ProviderContainer c = containerFor(FakePlanningGateway(shifts: demoPlanning()));
    c.read(planningControllerProvider);
    await pumpEventQueue();

    final PlanningState state = c.read(planningControllerProvider);
    expect(state.loading, isFalse);
    expect(state.failed, isFalse);
    expect(state.shifts, hasLength(2));
    expect(state.receivedAt, demoNow);
    expect(state.hasVersion, isTrue);
  });

  test('lecture réussie sans créneau : une version vide, pas « rien reçu »', () async {
    final ProviderContainer c = containerFor(FakePlanningGateway());
    c.read(planningControllerProvider);
    await pumpEventQueue();

    final PlanningState state = c.read(planningControllerProvider);
    expect(state.shifts, isEmpty);
    expect(state.hasVersion, isTrue);
    expect(state.failed, isFalse);
  });

  test('échec sans version : shifts reste null (jamais une liste vide), failed levé', () async {
    final ProviderContainer c = containerFor(
      FakePlanningGateway()..loadError = const NetworkUnavailable(NetworkFailure.unreachable),
    );
    c.read(planningControllerProvider);
    await pumpEventQueue();

    final PlanningState state = c.read(planningControllerProvider);
    expect(state.failed, isTrue);
    expect(state.loading, isFalse);
    expect(state.shifts, isNull);
    expect(state.receivedAt, isNull);
    expect(state.hasVersion, isFalse);
  });

  test('échec après une version reçue : la dernière version est gardée avec son heure', () async {
    DateTime now = demoNow;
    final FakePlanningGateway planning = FakePlanningGateway(shifts: demoPlanning());
    final ProviderContainer c = containerFor(planning, clock: () => now);
    c.read(planningControllerProvider);
    await pumpEventQueue();

    now = demoNow.add(const Duration(hours: 2));
    planning.loadError = const NetworkUnavailable(NetworkFailure.timeout);
    await c.read(planningControllerProvider.notifier).refresh();

    final PlanningState state = c.read(planningControllerProvider);
    expect(state.failed, isTrue);
    expect(state.shifts, hasLength(2));
    expect(state.receivedAt, demoNow, reason: 'heure de la version gardée, pas celle de l\'échec');
  });

  test('refus du cœur et réponse illisible sont des échecs, pas un planning vide', () async {
    final FakePlanningGateway planning = FakePlanningGateway()..loadError = const ApiProblem(status: 403);
    final ProviderContainer c = containerFor(planning);
    c.read(planningControllerProvider);
    await pumpEventQueue();
    expect(c.read(planningControllerProvider).failed, isTrue);

    planning.loadError = const UnexpectedPlanningResponse();
    await c.read(planningControllerProvider.notifier).refresh();
    final PlanningState state = c.read(planningControllerProvider);
    expect(state.failed, isTrue);
    expect(state.shifts, isNull);
  });

  test('« Actualiser » : une lecture réussie remplace la version et lève l\'échec', () async {
    final FakePlanningGateway planning = FakePlanningGateway()..loadError = const ApiProblem(status: 500);
    final ProviderContainer c = containerFor(planning);
    c.read(planningControllerProvider);
    await pumpEventQueue();

    planning
      ..loadError = null
      ..shifts = demoPlanning();
    await c.read(planningControllerProvider.notifier).refresh();

    final PlanningState state = c.read(planningControllerProvider);
    expect(state.failed, isFalse);
    expect(state.shifts, hasLength(2));
    expect(planning.loadCount, 2);
  });

  test('pas de seconde lecture pendant une lecture en cours', () async {
    final FakePlanningGateway planning = FakePlanningGateway(shifts: demoPlanning())..gate = Completer<void>();
    final ProviderContainer c = containerFor(planning);
    c.read(planningControllerProvider);
    await pumpEventQueue();

    await c.read(planningControllerProvider.notifier).refresh();

    expect(planning.loadCount, 1);
    planning.gate!.complete();
    await pumpEventQueue();
    expect(c.read(planningControllerProvider).hasVersion, isTrue);
  });

  test('retour du réseau après un échec : le planning est relu', () async {
    final _Network network = _Network();
    final FakePlanningGateway planning = FakePlanningGateway(shifts: demoPlanning())
      ..loadError = const NetworkUnavailable(NetworkFailure.unreachable);
    final ProviderContainer c = containerFor(planning, network: network);
    c.read(planningControllerProvider);
    await pumpEventQueue();
    expect(c.read(planningControllerProvider).failed, isTrue);

    planning.loadError = null;
    network.changes.add(true);
    await pumpEventQueue();

    final PlanningState state = c.read(planningControllerProvider);
    expect(state.failed, isFalse);
    expect(state.shifts, hasLength(2));
  });

  test('retour du réseau sans échec : aucune relecture', () async {
    final _Network network = _Network();
    final FakePlanningGateway planning = FakePlanningGateway(shifts: demoPlanning());
    final ProviderContainer c = containerFor(planning, network: network);
    c.read(planningControllerProvider);
    await pumpEventQueue();

    network.changes.add(true);
    await pumpEventQueue();

    expect(planning.loadCount, 1);
  });

  group('perte du réseau après une lecture réussie', () {
    test('la version gardée est marquée ancienne, avec sa date, sans relecture', () async {
      final _Network network = _Network();
      final FakePlanningGateway planning = FakePlanningGateway(shifts: demoPlanning());
      final ProviderContainer c = containerFor(planning, network: network);
      c.read(planningControllerProvider);
      await pumpEventQueue();
      expect(c.read(planningControllerProvider).stale, isFalse);

      network.changes.add(false);
      await pumpEventQueue();

      final PlanningState state = c.read(planningControllerProvider);
      expect(state.offline, isTrue);
      expect(state.stale, isTrue);
      expect(state.failed, isFalse);
      expect(state.shifts, hasLength(2));
      expect(state.receivedAt, demoNow);
      expect(planning.loadCount, 1);
    });

    test('réseau revenu : relecture, la marque est levée si elle réussit', () async {
      DateTime now = demoNow;
      final _Network network = _Network();
      final FakePlanningGateway planning = FakePlanningGateway(shifts: demoPlanning());
      final ProviderContainer c = containerFor(planning, clock: () => now, network: network);
      c.read(planningControllerProvider);
      await pumpEventQueue();
      network.changes.add(false);
      await pumpEventQueue();

      now = demoNow.add(const Duration(hours: 1));
      network.changes.add(true);
      await pumpEventQueue();

      final PlanningState state = c.read(planningControllerProvider);
      expect(planning.loadCount, 2);
      expect(state.stale, isFalse);
      expect(state.offline, isFalse);
      expect(state.receivedAt, now);
    });

    test('réseau revenu mais relecture en échec : la version reste ancienne avec sa date', () async {
      final _Network network = _Network();
      final FakePlanningGateway planning = FakePlanningGateway(shifts: demoPlanning());
      final ProviderContainer c = containerFor(planning, network: network);
      c.read(planningControllerProvider);
      await pumpEventQueue();
      network.changes.add(false);
      await pumpEventQueue();

      planning.loadError = const NetworkUnavailable(NetworkFailure.timeout);
      network.changes.add(true);
      await pumpEventQueue();

      final PlanningState state = c.read(planningControllerProvider);
      expect(planning.loadCount, 2);
      expect(state.stale, isTrue);
      expect(state.failed, isTrue);
      expect(state.receivedAt, demoNow);
    });

    test('réseau perdu pendant une lecture qui aboutit : la version reçue reste marquée', () async {
      final _Network network = _Network();
      final FakePlanningGateway planning = FakePlanningGateway(shifts: demoPlanning())..gate = Completer<void>();
      final ProviderContainer c = containerFor(planning, network: network);
      c.read(planningControllerProvider);
      await pumpEventQueue();

      network.changes.add(false);
      await pumpEventQueue();
      planning.gate!.complete();
      await pumpEventQueue();

      expect(c.read(planningControllerProvider).stale, isTrue);
    });

    test('réseau revenu pendant une lecture qui échoue : une nouvelle lecture part', () async {
      final _Network network = _Network();
      final _ManualGateway planning = _ManualGateway();
      final ProviderContainer c = ProviderContainer(
        overrides: <Override>[
          planningGatewayProvider.overrideWithValue(planning),
          serviceClockProvider.overrideWithValue(() => demoNow),
          networkStatusProvider.overrideWithValue(network),
        ],
      );
      addTearDown(c.dispose);
      c.read(planningControllerProvider);
      await pumpEventQueue();
      network.changes.add(false);
      network.changes.add(true);
      await pumpEventQueue();
      expect(planning.calls, hasLength(1));

      planning.calls[0].completeError(const NetworkUnavailable(NetworkFailure.unreachable));
      await pumpEventQueue();
      expect(planning.calls, hasLength(2));

      planning.calls[1].complete(demoPlanning());
      await pumpEventQueue();
      final PlanningState state = c.read(planningControllerProvider);
      expect(state.stale, isFalse);
      expect(state.shifts, hasLength(2));
    });
  });

  group('fin de session', () {
    final Provider<ServiceScopeListener> listenerProvider = Provider<ServiceScopeListener>(
      (Ref ref) => ServiceScopeListener(ref),
    );

    for (final bool expired in <bool>[false, true]) {
      test('${expired ? 'session expirée' : 'changement de compte'} : la version reçue est effacée', () async {
        final FakePlanningGateway planning = FakePlanningGateway(shifts: demoPlanning());
        final ProviderContainer c = ProviderContainer(
          overrides: <Override>[
            planningGatewayProvider.overrideWithValue(planning),
            serviceClockProvider.overrideWithValue(() => demoNow),
            networkStatusProvider.overrideWithValue(_Network()),
          ],
        );
        addTearDown(c.dispose);
        c.read(planningControllerProvider);
        await pumpEventQueue();
        expect(c.read(planningControllerProvider).shifts, hasLength(2));

        // Le compte suivant ne doit retrouver ni créneau ni heure de réception.
        planning.gate = Completer<void>();
        await (expired ? c.read(listenerProvider).onSessionExpired() : c.read(listenerProvider).onUserChanged());

        final PlanningState state = c.read(planningControllerProvider);
        expect(state.shifts, isNull);
        expect(state.receivedAt, isNull);
        expect(state.loading, isTrue, reason: 'nouvelle lecture, sans l\'ancien planning');
      });
    }

    test('réponse de l\'ancienne session arrivée après la fin de session : jamais dans l\'état', () async {
      final _ManualGateway planning = _ManualGateway();
      final ProviderContainer c = ProviderContainer(
        overrides: <Override>[
          planningGatewayProvider.overrideWithValue(planning),
          serviceClockProvider.overrideWithValue(() => demoNow),
          networkStatusProvider.overrideWithValue(_Network()),
        ],
      );
      addTearDown(c.dispose);
      c.read(planningControllerProvider);
      await pumpEventQueue();
      expect(planning.calls, hasLength(1));

      // Fin de session : la relecture immédiate du listener crée tout de suite le nouveau contrôleur.
      await c.read(listenerProvider).onSessionExpired();
      await pumpEventQueue();
      expect(planning.calls, hasLength(2), reason: 'relecture immédiate, sans attendre l\'écran');

      // L'ancienne session répond avec ses créneaux : ils ne doivent jamais apparaître.
      planning.calls[0].complete(demoPlanning());
      await pumpEventQueue();
      PlanningState state = c.read(planningControllerProvider);
      expect(state.shifts, isNull);
      expect(state.receivedAt, isNull);
      expect(state.loading, isTrue);

      // La nouvelle session répond avec d'autres créneaux : seuls ceux-là sont gardés.
      final PlannedShift other = demoPlannedShift(
        id: 'cccccccc-2222-4333-8444-0000000000ff',
        startsAt: DateTime.utc(2026, 12, 9, 7),
        endsAt: DateTime.utc(2026, 12, 9, 15),
      );
      planning.calls[1].complete(<PlannedShift>[other]);
      await pumpEventQueue();
      state = c.read(planningControllerProvider);
      expect(state.shifts?.map((PlannedShift s) => s.id), <String>[other.id]);
    });
  });
}
