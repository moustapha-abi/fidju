import 'dart:async';

import 'package:chauffeur/features/cancel/cancel_gateway.dart';
import 'package:chauffeur/features/offer/offer_controller.dart';
import 'package:chauffeur/features/offer/offer_format.dart';
import 'package:chauffeur/features/report/report_controller.dart';
import 'package:chauffeur/features/report/report_gateway.dart';
import 'package:chauffeur/features/ride/ride_gateway.dart';
import 'package:chauffeur/features/ride/ride_models.dart';
import 'package:chauffeur/features/ride/ride_screen.dart';
import 'package:chauffeur/features/ride/widgets/ride_button.dart';
import 'package:chauffeur/features/service/shift_models.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';

import '../cancel/cancel_fakes.dart' show FakeCancelGateway, demoReason;
import '../offer/offer_fakes.dart' as offer_fakes show FakeOfferGateway, FakeTimer, demoNow, demoRideId;
import '../payment/cash_fakes.dart' show FakeCashGateway, completedRide;
import '../payment/wave_qr_fakes.dart' show FakeWaveQrGateway, waveQrContainer;
import '../service/service_fakes.dart' as svc show FakeShiftGateway, demoShift, pumpService;
import 'report_fakes.dart';

/// Remplacements communs aux parcours qui passent par « Course payée » ou « Disponible » :
/// faux accès au cœur du signalement, sans relecture de l'état du réseau.
List<Override> reportOverrides(FakeReportGateway reports) => <Override>[
  reportGatewayProvider.overrideWithValue(reports),
  reportNetworkPollProvider.overrideWithValue(const Duration(hours: 1)),
];

/// Écran de la course `TERMINEE` (espèces), comme l'app le pose : l'encaissement ou le
/// paiement Wave par le QR s'ouvre par-dessus. [hailed] : course hélée.
Future<ProviderContainer> pumpPaidFromRide(
  WidgetTester tester,
  FakeReportGateway reports, {
  bool hailed = false,
  FakeCashGateway? cash,
  FakeNetworkStatus? network,
  VoidCallback? onAvailable,
  double textScale = 1.0,
  RideOrigin? origin = RideOrigin.app,
  Key? boundaryKey,
}) async {
  usePhonePortrait(tester);
  final ProviderContainer container = waveQrContainer(
    FakeWaveQrGateway(),
    FakeRideGateway(ride: completedRide(origin: origin)),
    network: network,
    cash: cash ?? FakeCashGateway(),
    extraOverrides: reportOverrides(reports),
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
    home: RideScreen(rideId: demoRideId, hailed: hailed, onAvailable: onAvailable ?? () {}),
  );
  if (boundaryKey != null) app = RepaintBoundary(key: boundaryKey, child: app);
  await tester.pumpWidget(UncontrolledProviderScope(container: container, child: app));
  await tester.pump();
  await tester.pumpAndSettle();
  return container;
}

/// « Encaisser en espèces », puis « Confirmer 500 FCFA encaissés » : « Course payée ».
Future<void> payInCash(WidgetTester tester) async {
  final AppLocalizations fr = frTexts();
  await tester.tap(find.widgetWithText(RideButton, fr.rideCollectCash));
  await tester.pumpAndSettle();
  await tester.tap(
    find.widgetWithText(RideButton, fr.cashConfirm(fr.offerAmountValue(formatXof(500)))),
  );
  await tester.pumpAndSettle();
}

/// « Paiement par Wave », puis la déclaration : « Course payée ».
Future<void> payByWaveQr(WidgetTester tester) async {
  final AppLocalizations fr = frTexts();
  await tester.tap(find.widgetWithText(RideButton, fr.waveQrTitle));
  await tester.pumpAndSettle();
  await tester.tap(find.widgetWithText(RideButton, fr.waveQrDeclare));
  await tester.pumpAndSettle();
}

/// Course acceptée puis annulée par le chauffeur : retour à « Disponible » avec son message.
Future<ProviderContainer> pumpAfterCancellation(
  WidgetTester tester,
  FakeReportGateway reports, {
  double textScale = 1.0,
  FakeCancelGateway? cancel,
  RideOrigin? origin = RideOrigin.app,
  Key? boundaryKey,
}) async {
  final AppLocalizations fr = frTexts();
  final ProviderContainer container = await svc.pumpService(
    tester,
    svc.FakeShiftGateway(context: ServiceContext(openShift: svc.demoShift())),
    offers: offer_fakes.FakeOfferGateway(),
    textScale: textScale,
    boundaryKey: boundaryKey,
    extra: <Override>[
      offerClockProvider.overrideWithValue(() => offer_fakes.demoNow),
      offerTimerFactoryProvider.overrideWithValue(
        (Duration period, void Function(Timer timer) callback) => offer_fakes.FakeTimer(),
      ),
      rideGatewayProvider.overrideWithValue(FakeRideGateway(ride: demoRide(id: offer_fakes.demoRideId, origin: origin))),
      rideClockProvider.overrideWithValue(() => offer_fakes.demoNow),
      cancelGatewayProvider.overrideWithValue(cancel ?? FakeCancelGateway()),
      ...reportOverrides(reports),
    ],
  );
  await tester.runAsync(() => Future<void>.delayed(Duration.zero));
  await tester.pumpAndSettle();
  await tester.tap(find.widgetWithText(TextButton, fr.offerAccept));
  await tester.runAsync(() => Future<void>.delayed(Duration.zero));
  await tester.pumpAndSettle();
  await tester.tap(find.widgetWithText(RideButton, fr.cancelRideButton));
  await tester.pumpAndSettle();
  await tester.enterText(find.byType(TextField), demoReason);
  await tester.pump();
  await tester.tap(find.widgetWithText(RideButton, fr.cancelConfirm));
  await tester.runAsync(() => Future<void>.delayed(Duration.zero));
  await tester.pumpAndSettle();
  return container;
}
