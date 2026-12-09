import 'package:chauffeur/features/service/close_gateway.dart';
import 'package:chauffeur/features/service/day_counters.dart';
import 'package:chauffeur/features/service/service_scope_listener.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';

import 'day_counters_fakes.dart';
import 'service_fakes.dart';

/// Compteurs du jour (L1-DRV-01, L1-PAY-01) : lecture au cœur, dernière valeur lue
/// gardée en cas d'échec, aucune valeur inventée.
void main() {
  late FakeCloseGateway close;
  late ProviderContainer container;
  final String shiftId = demoShift().id;

  setUp(() {
    close = FakeCloseGateway();
    container = ProviderContainer(
      overrides: <Override>[closeGatewayProvider.overrideWithValue(close)],
    );
    addTearDown(container.dispose);
  });

  DayCounters counters() => container.read(dayCountersProvider);
  DayCountersController controller() => container.read(dayCountersProvider.notifier);

  test('avant toute lecture : aucune valeur', () {
    expect(counters().rideCount, isNull);
    expect(counters().cashCollectedXof, isNull);
  });

  test('lecture réussie : les valeurs du cœur, sans recalcul', () async {
    close.summary = countersSummary(rides: 7, cash: 4200);

    await controller().refresh(shiftId);

    expect(counters().rideCount, 7);
    expect(counters().cashCollectedXof, 4200);
    expect(counters().shiftId, shiftId);
    expect(close.summaryReads, 1);
  });

  test('une nouvelle lecture remplace les valeurs (relecture au retour sur « Disponible »)', () async {
    close.summary = countersSummary(rides: 7, cash: 4200);
    await controller().refresh(shiftId);

    close.summary = countersSummary(rides: 8, cash: 4700);
    await controller().refresh(shiftId);

    expect(counters().rideCount, 8);
    expect(counters().cashCollectedXof, 4700);
    expect(close.summaryReads, 2);
  });

  test('refreshCurrent relit le service déjà connu', () async {
    close.summary = countersSummary(rides: 1, cash: 500);
    await controller().refresh(shiftId);

    close.summary = countersSummary(rides: 2, cash: 1000);
    await controller().refreshCurrent();

    expect(counters().rideCount, 2);
    expect(close.summaryReads, 2);
  });

  test('refreshCurrent sans service connu : rien n’est lu', () async {
    await controller().refreshCurrent();

    expect(close.summaryReads, 0);
    expect(counters().rideCount, isNull);
  });

  group('échec de lecture', () {
    final List<(String, Object)> errors = <(String, Object)>[
      ('sans réseau', const NetworkUnavailable(NetworkFailure.unreachable)),
      ('401', const ApiProblem(status: 401)),
      ('403', const ApiProblem(status: 403, code: 'TABLET_REVOKED')),
      ('500', const ApiProblem(status: 500)),
      ('erreur interne', StateError('inattendu')),
    ];

    for (final (String name, Object error) in errors) {
      test('$name, rien lu avant : aucune valeur inventée, aucune exception', () async {
        close.summaryError = error;

        await controller().refresh(shiftId);

        expect(counters().rideCount, isNull);
        expect(counters().cashCollectedXof, isNull);
        expect(counters().shiftId, shiftId);
      });

      test('$name, après une lecture : la dernière valeur lue reste', () async {
        close.summary = countersSummary(rides: 7, cash: 4200);
        await controller().refresh(shiftId);

        close.summaryError = error;
        await controller().refresh(shiftId);

        expect(counters().rideCount, 7);
        expect(counters().cashCollectedXof, 4200);
      });
    }

    test('réponse sans la forme du contrat (null) : rien n’est inventé', () async {
      close.summary = null;

      await controller().refresh(shiftId);

      expect(counters().rideCount, isNull);
    });

    test('récapitulatif d’un service fermé ou d’un autre service : ignoré', () async {
      close.summary = countersSummary(rides: 7, cash: 4200);
      await controller().refresh(shiftId);

      close.summary = countersSummary(rides: 9, cash: 9000, closed: true);
      await controller().refresh(shiftId);
      expect(counters().rideCount, 7);

      close.summary = countersSummary(rides: 9, cash: 9000, shiftId: '99999999-2222-4333-8444-555555555555');
      await controller().refresh(shiftId);
      expect(counters().rideCount, 7);
      expect(counters().cashCollectedXof, 4200);
    });
  });

  test('un autre service repart de rien : les valeurs du précédent ne sont jamais montrées', () async {
    close.summary = countersSummary(rides: 7, cash: 4200);
    await controller().refresh(shiftId);

    const String other = '99999999-2222-4333-8444-555555555555';
    close.summaryError = const NetworkUnavailable(NetworkFailure.unreachable);
    await controller().refresh(other);

    expect(counters().shiftId, other);
    expect(counters().rideCount, isNull);
    expect(counters().cashCollectedXof, isNull);
  });

  group('fin de session', () {
    final Provider<ServiceScopeListener> listenerProvider = Provider<ServiceScopeListener>(
      (Ref ref) => ServiceScopeListener(ref),
    );

    test('une session expirée vide les compteurs', () async {
      close.summary = countersSummary();
      await controller().refresh(shiftId);

      await container.read(listenerProvider).onSessionExpired();

      expect(counters().rideCount, isNull);
      expect(counters().cashCollectedXof, isNull);
      expect(counters().shiftId, isNull);
      await pumpEventQueue();
    });

    test('un changement de compte vide les compteurs', () async {
      close.summary = countersSummary();
      await controller().refresh(shiftId);

      await container.read(listenerProvider).onUserChanged();

      expect(counters().rideCount, isNull);
      await pumpEventQueue();
    });
  });
}
