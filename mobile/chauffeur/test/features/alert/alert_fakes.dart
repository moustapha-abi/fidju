import 'dart:async';

import 'package:chauffeur/features/alert/alert_gateway.dart';
import 'package:chauffeur/features/alert/alert_screen.dart';
import 'package:chauffeur/features/ride/ride_gateway.dart';
import 'package:chauffeur/features/ride/ride_models.dart';
import 'package:chauffeur/features/ride/ride_screen.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';

import '../payment/cash_fakes.dart' show FakeNetworkStatus;
import '../ride/ride_fakes.dart';

export '../payment/cash_fakes.dart' show FakeNetworkStatus;
export '../ride/ride_fakes.dart' show demoRide, demoRideId, frTexts, usePhonePortrait, FakeRideGateway;

/// Faux accès au cœur : le test décide de chaque réponse et on retient ce qui est parti.
class FakeAlertGateway implements AlertGateway {
  /// Réponse de [send] ; par défaut, le cœur répond `201`.
  AlertResult Function()? answer;

  /// Exception levée par [send] (erreur interne).
  Object? error;

  /// Si posé, [send] attend ce signal : l'état « envoi en cours » est visible.
  Completer<void>? gate;

  /// Envois partis : course et clé d'idempotence.
  final List<(String rideId, String key)> sent = <(String, String)>[];

  @override
  Future<AlertResult> send(String rideId, {required String idempotencyKey}) async {
    sent.add((rideId, idempotencyKey));
    if (gate != null) await gate!.future;
    if (error != null) throw error!;
    return answer?.call() ?? const AlertSent();
  }
}

/// Conteneur de test : faux accès au cœur de l'alerte et de la course, faux état du réseau.
ProviderContainer alertContainer(
  FakeAlertGateway gateway, {
  FakeNetworkStatus? network,
  FakeRideGateway? rides,
}) {
  final ProviderContainer container = ProviderContainer(
    overrides: <Override>[
      alertGatewayProvider.overrideWithValue(gateway),
      networkStatusProvider.overrideWithValue(network ?? FakeNetworkStatus()),
      rideGatewayProvider.overrideWithValue(rides ?? FakeRideGateway()),
      rideClockProvider.overrideWithValue(() => demoNow),
    ],
  );
  addTearDown(container.dispose);
  return container;
}

/// Course « En course » avec le bouton « Alerte », puis, si [open] est vrai, l'écran
/// d'alerte ouvert par ce bouton. Téléphone en portrait de 360 × 800 dp.
Future<ProviderContainer> pumpAlert(
  WidgetTester tester,
  FakeAlertGateway gateway, {
  FakeNetworkStatus? network,
  FakeRideGateway? rides,
  bool open = true,
  double textScale = 1.0,
  Key? boundaryKey,
  bool hailed = false,
  DriverRide? initialRide,
}) async {
  usePhonePortrait(tester);
  final ProviderContainer container = alertContainer(
    gateway,
    network: network,
    rides: rides ?? FakeRideGateway(ride: demoRide(status: RideStatus.inProgress, revision: 4)),
  );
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
    home: RideScreen(rideId: demoRideId, hailed: hailed, initialRide: initialRide),
  );
  if (boundaryKey != null) app = RepaintBoundary(key: boundaryKey, child: app);
  await tester.pumpWidget(UncontrolledProviderScope(container: container, child: app));
  await tester.pump();
  await tester.pumpAndSettle();
  if (open) {
    await tester.tap(find.widgetWithText(TextButton, frTexts().alertButton));
    await tester.pumpAndSettle();
  }
  return container;
}

/// Confirmation de l'alerte ouverte depuis la course hélée (`hailed: true`), par un
/// lanceur de test posé sous l'écran ; téléphone en portrait de 360 × 800 dp.
Future<ProviderContainer> pumpHailedAlert(
  WidgetTester tester,
  FakeAlertGateway gateway, {
  Key? boundaryKey,
}) async {
  usePhonePortrait(tester);
  final ProviderContainer container = alertContainer(gateway);
  Widget app = MaterialApp(
    debugShowCheckedModeBanner: false,
    theme: FidjuTheme.light(tablet: true),
    locale: const Locale('fr'),
    supportedLocales: AppLocalizations.supportedLocales,
    localizationsDelegates: AppLocalizations.localizationsDelegates,
    home: Builder(
      builder: (BuildContext context) => Scaffold(
        body: TextButton(
          onPressed: () => unawaited(openAlertScreen(context, demoRideId, hailed: true)),
          child: const Text('lanceur-de-test'),
        ),
      ),
    ),
  );
  if (boundaryKey != null) app = RepaintBoundary(key: boundaryKey, child: app);
  await tester.pumpWidget(UncontrolledProviderScope(container: container, child: app));
  await tester.tap(find.text('lanceur-de-test'));
  await tester.pumpAndSettle();
  return container;
}

/// Écran d'alerte sorti de la pile : la course est de retour.
void expectOnRide(AppLocalizations fr) {
  expect(find.byType(AlertScreen), findsNothing);
  expect(find.text(fr.rideComplete), findsOneWidget);
}
