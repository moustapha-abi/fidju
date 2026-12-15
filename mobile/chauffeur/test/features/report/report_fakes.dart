import 'dart:async';

import 'package:chauffeur/features/report/report_controller.dart';
import 'package:chauffeur/features/report/report_gateway.dart';
import 'package:chauffeur/features/report/report_screen.dart';
import 'package:chauffeur/features/report/report_state.dart';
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

/// Signalement fictif des tests : texte libre sur un passager fictif.
const String demoReportText = 'Le passager a insulté le chauffeur pendant la course.';

/// Repère de prise en charge de la course fictive.
const String demoPickup = 'Boucotte, près de la pharmacie';

/// Faux accès au cœur : le test décide de chaque réponse et on retient ce qui est parti.
class FakeReportGateway implements ReportGateway {
  /// Demandes parties : course, texte et clé d'idempotence.
  final List<({String rideId, String description, String key})> calls =
      <({String rideId, String description, String key})>[];

  /// Réponses successives ; sans réponse en réserve, le cœur répond `201`.
  final List<ReportResult> results = <ReportResult>[];

  /// Exception levée par [report] (erreur interne).
  Object? error;

  /// Si posé, [report] attend ce signal : l'état « envoi en cours » est visible.
  Completer<void>? gate;

  @override
  Future<ReportResult> report(
    String rideId, {
    required String description,
    required String idempotencyKey,
  }) async {
    calls.add((rideId: rideId, description: description, key: idempotencyKey));
    if (gate != null) await gate!.future;
    if (error != null) throw error!;
    return results.isNotEmpty ? results.removeAt(0) : const ReportSaved();
  }
}

/// Conteneur de test : faux accès au cœur du signalement, faux état du réseau.
ProviderContainer reportContainer(
  FakeReportGateway gateway, {
  FakeNetworkStatus? network,
  List<Override> extra = const <Override>[],
}) {
  final ProviderContainer container = ProviderContainer(
    overrides: <Override>[
      reportGatewayProvider.overrideWithValue(gateway),
      networkStatusProvider.overrideWithValue(network ?? FakeNetworkStatus()),
      // La relecture de l'état du réseau n'a pas lieu pendant un test.
      reportNetworkPollProvider.overrideWithValue(const Duration(hours: 1)),
      ...extra,
    ],
  );
  addTearDown(container.dispose);
  return container;
}

/// Écran de signalement de [demoRideId], ouvert par un lanceur de test posé sous lui (comme
/// `openReportScreen` le fait depuis « Course payée » ou « Disponible ») ; téléphone en
/// portrait de 360 × 800 dp.
Future<ProviderContainer> pumpReport(
  WidgetTester tester,
  FakeReportGateway gateway, {
  ReportOrigin origin = ReportOrigin.paid,
  String? pickupLabel = demoPickup,
  FakeNetworkStatus? network,
  double textScale = 1.0,
  double keyboard = 0,
  Key? boundaryKey,
}) async {
  usePhonePortrait(tester);
  if (keyboard > 0) {
    tester.view.viewInsets = FakeViewPadding(bottom: keyboard);
  }
  final ProviderContainer container = reportContainer(gateway, network: network);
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
            openReportScreen(
              context,
              rideId: demoRideId,
              origin: origin,
              pickupLabel: pickupLabel,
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
