import 'package:chauffeur/features/tracking/tracking_models.dart';
import 'package:chauffeur/features/tracking/tracking_providers.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';

import 'tracking_fakes.dart';

void main() {
  group('positionProblemOf', () {
    test('trois états de position, trois problèmes ; tous les autres états : aucun', () {
      expect(positionProblemOf(TrackingStatus.locationServiceDisabled), PositionProblem.serviceDisabled);
      expect(positionProblemOf(TrackingStatus.locationUnavailable), PositionProblem.notFound);
      expect(positionProblemOf(TrackingStatus.locationDenied), PositionProblem.denied);
      for (final TrackingStatus status in <TrackingStatus>[
        TrackingStatus.noSession,
        TrackingStatus.noShift,
        TrackingStatus.noIntervals,
        TrackingStatus.measuring,
        TrackingStatus.tabletRevoked,
      ]) {
        expect(positionProblemOf(status), isNull, reason: status.name);
      }
    });
  });

  group('positionProblemProvider', () {
    test('suivi non fourni par l\'app : aucun problème, aucune erreur', () async {
      final ProviderContainer container = ProviderContainer();
      addTearDown(container.dispose);
      // Un fournisseur sans abonné est mis en pause par Riverpod 3 : l'écran l'écoute, le test aussi.
      final ProviderSubscription<AsyncValue<PositionProblem?>> sub = container.listen<AsyncValue<PositionProblem?>>(
        positionProblemProvider,
        (AsyncValue<PositionProblem?>? _, AsyncValue<PositionProblem?> _) {},
      );
      addTearDown(sub.close);

      expect(await container.read(positionProblemProvider.future), isNull);
      // « Réessayer » sans suivi ne fait rien et ne lève pas.
      await container.read(positionRetryProvider)();
    });

    test('suit le suivi : problème annoncé, puis levé quand la position est retrouvée', () async {
      final TrackerHarness h = TrackerHarness();
      final ProviderContainer container = ProviderContainer(
        overrides: <Override>[optionalPositionTrackerProvider.overrideWithValue(h.tracker)],
      );
      addTearDown(container.dispose);
      final List<PositionProblem?> seen = <PositionProblem?>[];
      container.listen<AsyncValue<PositionProblem?>>(
        positionProblemProvider,
        (AsyncValue<PositionProblem?>? _, AsyncValue<PositionProblem?> next) => seen.add(next.value),
        fireImmediately: true,
      );
      h.location.readError = const LocationReadException(LocationFailure.serviceDisabled);

      await h.advance(Duration.zero);
      await Future<void>.delayed(Duration.zero);
      expect(seen.last, PositionProblem.serviceDisabled);

      h.location.readError = null;
      await container.read(positionRetryProvider)();
      await Future<void>.delayed(Duration.zero);

      expect(seen.last, isNull);
      expect(h.tracker.status, TrackingStatus.measuring);
    });
  });
}
