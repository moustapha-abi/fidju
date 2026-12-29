import 'package:chauffeur/features/tracking/tracking_providers.dart';
import 'package:flutter/widgets.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';

import 'tracking_fakes.dart';

void main() {
  testWidgets('l\'app quitte le premier plan : GPS arrêté ; elle revient : la mesure reprend', (
    WidgetTester tester,
  ) async {
    final TrackerHarness h = TrackerHarness();
    addTearDown(() => tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.resumed));
    await tester.pumpWidget(
      ProviderScope(
        overrides: [
          optionalPositionTrackerProvider.overrideWithValue(h.tracker),
          trackingRunnerProvider.overrideWithValue(null),
          positionQueueCleanupProvider.overrideWithValue(null),
        ],
        child: const TrackingHost(child: SizedBox.shrink()),
      ),
    );
    await h.advance(Duration.zero);
    expect(h.location.updating, isTrue);

    tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.inactive);
    await h.advance(const Duration(seconds: 15));
    expect(h.location.updating, isTrue, reason: 'app encore visible');
    expect(h.location.reads, 2);

    tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.hidden);
    tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.paused);
    expect(h.location.updating, isFalse);
    await h.advance(const Duration(seconds: 15));
    expect(h.location.reads, 2);

    tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.hidden);
    tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.inactive);
    tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.resumed);
    await h.advance(const Duration(seconds: 15));
    expect(h.location.reads, 3);
    expect(h.location.updating, isTrue);
  });
}
