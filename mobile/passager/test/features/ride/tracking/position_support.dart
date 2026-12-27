import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';
import 'package:passager/features/ride/departure/departure_map.dart';
import 'package:passager/features/ride/tracking/ride_tracking.dart';
import 'package:passager/features/ride/tracking/tracking_map.dart';
import 'package:passager/l10n/generated/app_localizations.dart';

import '../order/support.dart' show pumpFrames, rideId;
import 'live_support.dart';
import 'support.dart';

final AppLocalizations fr = lookupAppLocalizations(const Locale('fr'));

final String statusTopic = '/topic/rides/$rideId/status';
final String positionTopic = '/topic/rides/$rideId/driver-position';

const ValueKey<String> trackingTitleKey = ValueKey<String>('tracking-status');

/// Double de la carte du suivi : un fond, qui garde les paramètres reçus.
class MapRecorder {
  final List<TrackingMapParams> params = <TrackingMapParams>[];

  TrackingMapParams get last => params.last;

  Widget build(BuildContext context, TrackingMapParams value) {
    params.add(value);
    return const ColoredBox(
      key: ValueKey<String>('tracking-map-double'),
      color: mapBackgroundColor,
      child: SizedBox.expand(),
    );
  }
}

Map<String, Object?> acceptedRide({int revision = 2}) => trackedRideJson(
  status: 'ACCEPTEE',
  revision: revision,
  driver: driverJson(),
  vehicle: vehicleJson(),
);

typedef Rig = (ProviderContainer, TrackingBackend, LiveHarness, MapRecorder);

/// Suivi d'une course `ACCEPTEE` avec un direct sur faux canal et une carte simulée.
Future<Rig> pumpPosition(
  WidgetTester tester, {
  List<Object>? script,
  double textScale = 1,
  bool simulatedMap = true,
  List<Override> overrides = const <Override>[],
}) async {
  final TrackingBackend backend = TrackingBackend()
    ..rideScript.addAll(script ?? <Object>[acceptedRide()]);
  final LiveHarness live = LiveHarness()..restCalls = (() => backend.rideCalls.length);
  final MapRecorder map = MapRecorder();
  final ProviderContainer container = await pumpTracking(
    tester,
    backend: backend,
    live: live.build,
    textScale: textScale,
    overrides: <Override>[
      if (simulatedMap) trackingMapBuilderProvider.overrideWithValue(map.build),
      ...overrides,
    ],
  );
  addTearDown(live.client.dispose);
  return (container, backend, live, map);
}

/// Connexion du direct : `CONNECTED`, abonnement au statut, relecture REST, abonnement à la position.
Future<Rig> pumpConnected(WidgetTester tester, {List<Object>? script}) async {
  final Rig rig = await pumpPosition(tester, script: script);
  rig.$3.serverConnected();
  await pumpFrames(tester);
  return rig;
}

TrackingState trackingState(ProviderContainer container) => container.read(rideTrackingProvider);

Finder bannerTitle(String text) =>
    find.descendant(of: find.byKey(trackingTitleKey), matching: find.text(text));

/// Laisse échoir le délai de reconnexion, puis répond `CONNECTED`.
Future<void> reconnect(WidgetTester tester, LiveHarness live, {int seconds = 2}) async {
  await elapse(tester, Duration(seconds: seconds));
  live.serverConnected();
  await pumpFrames(tester);
}

/// Annonce un changement d'état de l'app au framework, comme le système.
Future<void> sendLifecycle(WidgetTester tester, AppLifecycleState state) async {
  final ByteData message = const StringCodec().encodeMessage('AppLifecycleState.${state.name}')!;
  await tester.binding.defaultBinaryMessenger.handlePlatformMessage(
    'flutter/lifecycle',
    message,
    (ByteData? _) {},
  );
  await pumpFrames(tester);
}

/// Textes qui disent une durée en minutes (« 3 min », espace insécable).
Finder minutesTexts() => find.byWidgetPredicate(
  (Widget w) => w is Text && (w.data ?? '').contains('\u00a0min'),
);

Future<void> unmount(WidgetTester tester) async {
  await tester.pumpWidget(const SizedBox());
  await tester.pump();
}

