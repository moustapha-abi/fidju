import 'package:chauffeur/features/hailed/hailed_gateway.dart';
import 'package:chauffeur/features/hailed/hailed_models.dart';
import 'package:chauffeur/features/ride/ride_gateway.dart';
import 'package:chauffeur/features/ride/ride_models.dart';
import 'package:chauffeur/features/ride/ride_screen.dart';
import 'package:chauffeur/features/ride/widgets/ride_button.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';

import '../payment/cash_fakes.dart' show FakeNetworkStatus;
import '../ride/ride_captures_test.dart' show capture, loadFonts;
import '../ride/ride_fakes.dart' show FakeRideGateway;
import 'hailed_fakes.dart';

/// Captures de la course hélée reprise après un redémarrage, sans destination (L1-RID-03, #661) :
/// « En course » avec « Ajouter la destination », la liste des repères, le refus « destination
/// requise » avec le geste proposé, la destination enregistrée sur le téléphone, et « En course »
/// à 130 % de texte. Téléphone en portrait, 360 × 800 dp, sans bandeau de débogage, données
/// fictives.
///
/// Lancées seulement avec `--dart-define=FIDJU_CAPTURE=true` : sinon elles sont
/// ignorées. Le dossier est celui de l'action `captures-tests` du workflow
/// `mobile-outillage.yml`. La carte de la maquette n'existe pas encore : les captures
/// montrent le panneau noir sans carte.
const String folder = '../../../../../docs/design/captures/2026-12-15-chauffeur-helee-reprise';

void main() {
  setUpAll(() async {
    if (capture) await loadFonts();
  });

  final AppLocalizations fr = frTexts();
  const Key boundary = ValueKey<String>('capture');

  Finder button(String label) => find.widgetWithText(RideButton, label);

  Future<void> shoot(WidgetTester tester, String name) async {
    await tester.runAsync(() async {
      final BuildContext context = tester.element(find.byKey(boundary));
      await precacheImage(
        const AssetImage('assets/logo/logo-fidju-sans-slogan.png', package: 'fidju_shared'),
        context,
      );
    });
    await tester.pump();
    expect(tester.takeException(), isNull);
    await expectLater(find.byKey(boundary), matchesGoldenFile('$folder/$name.png'));
  }

  /// `RideScreen` ouvert sur la course hélée reprise, sans destination.
  Future<void> pumpResumed(
    WidgetTester tester,
    FakeRideGateway rides,
    FakeHailedGateway hailed, {
    double textScale = 1.0,
  }) async {
    usePhonePortrait(tester);
    final ProviderContainer container = ProviderContainer(
      overrides: <Override>[
        rideGatewayProvider.overrideWithValue(rides),
        rideClockProvider.overrideWithValue(() => demoNow),
        hailedGatewayProvider.overrideWithValue(hailed),
        networkStatusProvider.overrideWithValue(FakeNetworkStatus()),
        hailedClockProvider.overrideWithValue(() => demoNow),
      ],
    );
    addTearDown(container.dispose);
    await tester.pumpWidget(
      UncontrolledProviderScope(
        container: container,
        child: RepaintBoundary(
          key: boundary,
          child: MaterialApp(
            debugShowCheckedModeBanner: false,
            theme: FidjuTheme.light(tablet: true),
            locale: const Locale('fr'),
            supportedLocales: AppLocalizations.supportedLocales,
            localizationsDelegates: AppLocalizations.localizationsDelegates,
            builder: (BuildContext context, Widget? child) => MediaQuery(
              data: MediaQuery.of(context).copyWith(textScaler: TextScaler.linear(textScale)),
              child: child!,
            ),
            home: const RideScreen(rideId: demoRideId),
          ),
        ),
      ),
    );
    await tester.pump();
    await tester.pumpAndSettle();
  }

  testWidgets('capture en course, course hélée reprise sans destination', (tester) async {
    await pumpResumed(tester, FakeRideGateway(ride: hailedRide()), FakeHailedGateway());
    expect(button(fr.hailedAddDropoff), findsOneWidget);
    await shoot(tester, '01-en-course-sans-destination');
  }, skip: !capture);

  testWidgets('capture en course, sans destination, texte a 130 %', (tester) async {
    await pumpResumed(
      tester,
      FakeRideGateway(ride: hailedRide()),
      FakeHailedGateway(),
      textScale: 1.3,
    );
    expect(button(fr.hailedAddDropoff), findsOneWidget);
    await shoot(tester, '02-en-course-sans-destination-texte-130');
  }, skip: !capture);

  testWidgets('capture liste des reperes', (tester) async {
    await pumpResumed(tester, FakeRideGateway(ride: hailedRide()), FakeHailedGateway());
    await tester.tap(button(fr.hailedAddDropoff));
    await tester.pumpAndSettle();
    expect(find.text(fr.hailedDropoffPickerTitle), findsOneWidget);
    await shoot(tester, '03-liste-des-reperes');
  }, skip: !capture);

  testWidgets('capture refus destination requise, geste propose', (tester) async {
    final FakeRideGateway rides = FakeRideGateway(ride: hailedRide())
      ..answer = ((RideAction _) =>
          const RideActionRefused(RideFailure.dropoffRequired, traceId: 'T-422'));
    await pumpResumed(tester, rides, FakeHailedGateway());
    await tester.tap(button(fr.rideComplete));
    await tester.pumpAndSettle();
    expect(find.text(fr.hailedDropoffRequired), findsOneWidget);
    expect(button(fr.hailedAddDropoff), findsOneWidget);
    await shoot(tester, '04-refus-destination-requise');
  }, skip: !capture);

  testWidgets('capture destination enregistree sur le telephone', (tester) async {
    final FakeHailedGateway hailed = FakeHailedGateway()
      ..dropoffAnswer = ((Landmark _) => const HailedQueued('k-dest'));
    await pumpResumed(tester, FakeRideGateway(ride: hailedRide()), hailed);
    await tester.tap(button(fr.hailedAddDropoff));
    await tester.pumpAndSettle();
    await tester.tap(find.text('Gare routière'));
    await tester.pumpAndSettle();
    expect(find.text(fr.hailedDropoffQueuedNote), findsOneWidget);
    await shoot(tester, '05-destination-sur-le-telephone');
  }, skip: !capture);

  /// Le cœur refuse de terminer sans destination.
  FakeRideGateway refusing422() => FakeRideGateway(ride: hailedRide())
    ..answer = ((RideAction _) =>
        const RideActionRefused(RideFailure.dropoffRequired, traceId: 'T-422'));

  testWidgets('capture refus destination requise, texte a 130 %', (tester) async {
    await pumpResumed(tester, refusing422(), FakeHailedGateway(), textScale: 1.3);
    await tester.tap(button(fr.rideComplete));
    await tester.pumpAndSettle();
    expect(button(fr.hailedAddDropoff), findsOneWidget);
    await shoot(tester, '06-refus-destination-requise-texte-130');
  }, skip: !capture);

  testWidgets('capture destination non enregistree avec reference', (tester) async {
    final FakeHailedGateway hailed = FakeHailedGateway()
      ..dropoffAnswer = ((Landmark _) =>
          const HailedRefused(HailedFailure.dropoffNotEditable, traceId: 'T-78'));
    await pumpResumed(tester, refusing422(), hailed);
    await tester.tap(button(fr.rideComplete));
    await tester.pumpAndSettle();
    await tester.tap(button(fr.hailedAddDropoff));
    await tester.pumpAndSettle();
    await tester.tap(find.text('Gare routière'));
    await tester.pumpAndSettle();
    expect(find.text(fr.hailedDropoffRefusedTitle), findsOneWidget);
    await shoot(tester, '07-destination-non-enregistree-reference');
  }, skip: !capture);

  testWidgets('capture destination encore en file au refus', (tester) async {
    final FakeHailedGateway hailed = FakeHailedGateway()..pendingDropoff = 'k-avant';
    await pumpResumed(tester, refusing422(), hailed);
    await tester.tap(button(fr.rideComplete));
    await tester.pumpAndSettle();
    expect(find.text(fr.hailedDropoffQueuedNote), findsOneWidget);
    await shoot(tester, '08-destination-en-file-au-refus');
  }, skip: !capture);
}
