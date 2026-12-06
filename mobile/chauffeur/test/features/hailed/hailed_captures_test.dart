import 'dart:async';

import 'package:chauffeur/features/hailed/hailed_gateway.dart';
import 'package:chauffeur/features/hailed/hailed_models.dart';
import 'package:chauffeur/features/hailed/widgets/hailed_parts.dart';
import 'package:chauffeur/features/ride/ride_gateway.dart';
import 'package:chauffeur/features/ride/ride_models.dart';
import 'package:chauffeur/features/ride/widgets/ride_button.dart';
import 'package:chauffeur/features/service/widgets/service_button.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import '../ride/ride_captures_test.dart' show capture, loadFonts;
import '../payment/cash_fakes.dart' show FakeNetworkStatus;
import '../ride/ride_fakes.dart' show FakeRideGateway;
import 'hailed_fakes.dart';

/// Captures de la course hélée (téléphone en portrait, 360 × 800 dp, sans bandeau de
/// débogage, données fictives).
///
/// Lancées seulement avec `--dart-define=FIDJU_CAPTURE=true` : sinon elles sont
/// ignorées. Le dossier est celui de l'action `captures-tests` du workflow
/// `mobile-outillage.yml`. La carte de la maquette n'existe pas encore (partie
/// suivante) : les captures montrent le panneau noir sans carte.
const String folder = '../../../../../docs/design/captures/2026-12-06-chauffeur-course-helee';

void main() {
  setUpAll(() async {
    await DakarTime.ensureInitialized();
    if (capture) await loadFonts();
  });

  final AppLocalizations fr = frTexts();
  const Key boundary = ValueKey<String>('capture');

  Finder rideButton(String label) => find.widgetWithText(RideButton, label);
  Finder outline(String label) => find.widgetWithText(HailedOutlineButton, label);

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

  FakeHailedGateway queuedGateway() =>
      FakeHailedGateway()..createAnswer = (() => const HailedQueued('k1'));

  testWidgets('capture disponible avec le geste course helee', (tester) async {
    await pumpAvailable(
      tester,
      FakeHailedGateway(),
      reader: FakeLocationReader(),
      boundaryKey: boundary,
    );
    expect(find.widgetWithText(ServiceButton, fr.hailedButton), findsOneWidget);
    await shoot(tester, '01-disponible-course-helee');
  }, skip: !capture);

  testWidgets('capture course helee nominale', (tester) async {
    await pumpHailed(tester, FakeHailedGateway(), boundaryKey: boundary);
    await shoot(tester, '02-course-helee-nominale');
  }, skip: !capture);

  testWidgets('capture course helee envoi en cours', (tester) async {
    final FakeHailedGateway gateway = FakeHailedGateway()..createGate = Completer<void>();
    await pumpHailed(tester, gateway, boundaryKey: boundary, settle: false);
    await tester.pump(const Duration(milliseconds: 400));
    await shoot(tester, '03-course-helee-envoi-en-cours');
    gateway.createGate!.complete();
    await tester.pumpAndSettle();
  }, skip: !capture);

  testWidgets('capture course helee enregistree sans reseau', (tester) async {
    await pumpHailed(tester, queuedGateway(), boundaryKey: boundary);
    await shoot(tester, '04-course-helee-enregistree-sans-reseau');
  }, skip: !capture);

  testWidgets('capture course helee refusee course deja en cours', (tester) async {
    await pumpHailed(
      tester,
      FakeHailedGateway()
        ..createAnswer = (() => const HailedRefused(HailedFailure.rideInProgress, traceId: 'DEMO-TRACE-0042')),
      boundaryKey: boundary,
    );
    await shoot(tester, '05-course-helee-refus-course-en-cours');
  }, skip: !capture);

  testWidgets('capture choix de la destination', (tester) async {
    await pumpHailed(tester, FakeHailedGateway(), boundaryKey: boundary);
    await tester.tap(outline(fr.hailedAddDropoff));
    await tester.pumpAndSettle();
    await shoot(tester, '06-course-helee-choix-destination');
  }, skip: !capture);

  testWidgets('capture destination choisie', (tester) async {
    await pumpHailed(tester, FakeHailedGateway(), boundaryKey: boundary);
    await tester.tap(outline(fr.hailedAddDropoff));
    await tester.pumpAndSettle();
    await tester.tap(find.text('Marché Saint-Maur'));
    await tester.pumpAndSettle();
    await shoot(tester, '07-course-helee-destination-choisie');
  }, skip: !capture);

  testWidgets('capture destination enregistree sans reseau', (tester) async {
    final FakeHailedGateway gateway = FakeHailedGateway()
      ..dropoffAnswer = ((Landmark _) => const HailedQueued('d1'));
    await pumpHailed(tester, gateway, boundaryKey: boundary);
    await tester.tap(outline(fr.hailedAddDropoff));
    await tester.pumpAndSettle();
    await tester.tap(find.text('Marché Saint-Maur'));
    await tester.pumpAndSettle();
    await shoot(tester, '08-course-helee-destination-enregistree-sans-reseau');
  }, skip: !capture);

  testWidgets('capture position introuvable', (tester) async {
    await pumpHailed(
      tester,
      FakeHailedGateway(),
      reader: FakeLocationReader()..readError = const LocationReadException(LocationFailure.serviceDisabled),
      boundaryKey: boundary,
    );
    await shoot(tester, '09-course-helee-position-introuvable');
  }, skip: !capture);

  testWidgets('capture fin de course refusee sans destination', (tester) async {
    final FakeRideGateway rides = FakeRideGateway(ride: hailedRide())
      ..answer = ((RideAction _) => const RideActionRefused(RideFailure.dropoffRequired));
    await pumpHailed(tester, FakeHailedGateway(), rides: rides, boundaryKey: boundary);
    await tester.tap(rideButton(fr.rideComplete));
    await tester.pumpAndSettle();
    await shoot(tester, '10-course-helee-destination-requise');
  }, skip: !capture);

  testWidgets('capture course helee nominale texte a 130 %', (tester) async {
    await pumpHailed(tester, FakeHailedGateway(), boundaryKey: boundary, textScale: 1.3);
    await shoot(tester, '11-course-helee-texte-130');
  }, skip: !capture);

  testWidgets('capture course helee enregistree texte a 130 %', (tester) async {
    await pumpHailed(tester, queuedGateway(), boundaryKey: boundary, textScale: 1.3);
    await shoot(tester, '12-course-helee-enregistree-texte-130');
  }, skip: !capture);

  testWidgets('capture choix de la destination texte a 130 %', (tester) async {
    await pumpHailed(tester, FakeHailedGateway(), boundaryKey: boundary, textScale: 1.3);
    await tester.tap(outline(fr.hailedAddDropoff));
    await tester.pumpAndSettle();
    await shoot(tester, '13-course-helee-choix-destination-texte-130');
  }, skip: !capture);

  testWidgets('capture course helee non confirmee apres purge de la file', (tester) async {
    final FakeHailedGateway gateway = queuedGateway();
    final FakeNetworkStatus network = FakeNetworkStatus();
    await pumpHailed(tester, gateway, network: network, boundaryKey: boundary);
    gateway.pendingKey = null; // purgée par âge, aucun résultat publié
    network.changes.add(true);
    await tester.pumpAndSettle();
    await shoot(tester, '15-course-helee-non-confirmee');
  }, skip: !capture);

  testWidgets('capture disponible texte a 130 %', (tester) async {
    await pumpAvailable(
      tester,
      FakeHailedGateway(),
      reader: FakeLocationReader(),
      boundaryKey: boundary,
      textScale: 1.3,
    );
    await shoot(tester, '14-disponible-course-helee-texte-130');
  }, skip: !capture);
}
