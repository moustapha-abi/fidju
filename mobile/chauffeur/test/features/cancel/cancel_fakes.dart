import 'dart:async';

import 'package:chauffeur/features/cancel/cancel_controller.dart';
import 'package:chauffeur/features/cancel/cancel_gateway.dart';
import 'package:chauffeur/features/cancel/cancel_screen.dart';
import 'package:chauffeur/features/ride/ride_gateway.dart';
import 'package:chauffeur/features/ride/ride_models.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';

import '../payment/cash_fakes.dart' show FakeNetworkStatus;
import '../ride/ride_fakes.dart';

export '../payment/cash_fakes.dart' show FakeNetworkStatus;
export '../ride/ride_fakes.dart'
    show FakeRideGateway, demoNow, demoRide, demoRideId, frTexts, usePhonePortrait;

/// Motif fictif des tests : texte libre, jamais une liste de motifs.
const String demoReason = 'Le passager ne répond pas à mon appel.';

/// Faux accès au cœur : le test décide de chaque réponse et on retient ce qui est parti.
class FakeCancelGateway implements CancelGateway {
  /// Demandes parties : course, motif et clé d'idempotence.
  final List<({String rideId, String reason, String key})> calls =
      <({String rideId, String reason, String key})>[];

  /// Réponses successives ; sans réponse en réserve, le cœur répond `200`.
  final List<CancelResult> results = <CancelResult>[];

  /// Exception levée par [cancel] (erreur interne).
  Object? error;

  /// Si posé, [cancel] attend ce signal : l'état « envoi en cours » est visible.
  Completer<void>? gate;

  @override
  Future<CancelResult> cancel(
    String rideId, {
    required String reason,
    required String idempotencyKey,
  }) async {
    calls.add((rideId: rideId, reason: reason, key: idempotencyKey));
    if (gate != null) await gate!.future;
    if (error != null) throw error!;
    return results.isNotEmpty ? results.removeAt(0) : const CancelDone();
  }
}

/// Conteneur de test : faux accès au cœur de l'annulation et de la course, faux état du réseau.
ProviderContainer cancelContainer(
  FakeCancelGateway gateway, {
  FakeNetworkStatus? network,
  FakeRideGateway? rides,
}) {
  final ProviderContainer container = ProviderContainer(
    overrides: <Override>[
      cancelGatewayProvider.overrideWithValue(gateway),
      networkStatusProvider.overrideWithValue(network ?? FakeNetworkStatus()),
      rideGatewayProvider.overrideWithValue(rides ?? FakeRideGateway()),
      rideClockProvider.overrideWithValue(() => demoNow),
      // La relecture de l'état du réseau n'a pas lieu pendant un test.
      cancelNetworkPollProvider.overrideWithValue(const Duration(hours: 1)),
    ],
  );
  addTearDown(container.dispose);
  return container;
}

/// Écran d'annulation de [ride], ouvert par un lanceur de test posé sous lui (comme
/// `openCancelScreen` le fait depuis la course) ; téléphone en portrait de 360 × 800 dp.
///
/// [opened] reçoit, à chaque appel de `onCancelled`, une trace pour que le test sache que
/// l'appelant a été prévenu.
Future<ProviderContainer> pumpCancel(
  WidgetTester tester,
  FakeCancelGateway gateway, {
  DriverRide? ride,
  FakeNetworkStatus? network,
  FakeRideGateway? rides,
  List<String>? cancelledCalls,
  double textScale = 1.0,
  Key? boundaryKey,
}) async {
  usePhonePortrait(tester);
  final ProviderContainer container = cancelContainer(gateway, network: network, rides: rides);
  final DriverRide shown = ride ?? demoRide();
  Widget app = MaterialApp(
    debugShowCheckedModeBanner: false,
    theme: FidjuTheme.light(tablet: true),
    locale: const Locale('fr'),
    supportedLocales: AppLocalizations.supportedLocales,
    localizationsDelegates: AppLocalizations.localizationsDelegates,
    builder: (BuildContext context, Widget? child) => MediaQuery(
      data: MediaQuery.of(context).copyWith(textScaler: TextScaler.linear(textScale)),
      child: child!,
    ),
    home: Builder(
      builder: (BuildContext context) => Scaffold(
        body: TextButton(
          onPressed: () => unawaited(
            openCancelScreen(
              context,
              shown,
              onCancelled: () => cancelledCalls?.add('annulée'),
            ),
          ),
          child: const Text('lanceur-de-test'),
        ),
      ),
    ),
  );
  if (boundaryKey != null) app = RepaintBoundary(key: boundaryKey, child: app);
  await tester.pumpWidget(UncontrolledProviderScope(container: container, child: app));
  await tester.tap(find.text('lanceur-de-test'));
  await tester.pumpAndSettle();
  // La lecture de l'état du réseau se termine hors de l'horloge simulée.
  await tester.runAsync(() => Future<void>.delayed(Duration.zero));
  await tester.pumpAndSettle();
  return container;
}
