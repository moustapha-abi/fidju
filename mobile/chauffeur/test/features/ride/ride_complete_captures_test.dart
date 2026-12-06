import 'dart:async';

import 'package:chauffeur/features/offer/offer_models.dart';
import 'package:chauffeur/features/ride/ride_controller.dart';
import 'package:chauffeur/features/ride/ride_gateway.dart';
import 'package:chauffeur/features/ride/ride_models.dart';
import 'package:chauffeur/features/ride/widgets/ride_button.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';

import 'ride_captures_test.dart' show capture, loadFonts;
import 'ride_fakes.dart';

/// Captures des écrans « En course » et « Course terminée » (téléphone en portrait,
/// 360 × 800 dp, sans bandeau de débogage, données fictives).
///
/// Lancées seulement avec `--dart-define=FIDJU_CAPTURE=true` : sinon elles sont
/// ignorées. Le dossier est celui de l'action `captures-tests` du workflow
/// `mobile-outillage.yml`. La carte de la maquette `c_encourse` n'existe pas encore
/// (partie suivante) : les captures montrent le panneau noir sans carte.
const String folder = '../../../../../docs/design/captures/2026-12-06-chauffeur-en-course';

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

  FakeRideGateway inProgressGateway({String? dropoffLabel = 'Marché Saint-Maur', int amount = 500}) =>
      FakeRideGateway(
        ride: demoRide(
          status: RideStatus.inProgress,
          revision: 4,
          dropoffLabel: dropoffLabel,
          amountDueXof: amount,
        ),
      );

  FakeRideGateway queuedGateway() =>
      inProgressGateway()..answer = ((RideAction _) => const RideActionQueued('k3'));

  testWidgets('capture en course', (tester) async {
    await pumpRide(tester, inProgressGateway(), boundaryKey: boundary);
    await shoot(tester, '01-en-course');
  }, skip: !capture);

  testWidgets('capture en course envoi en cours', (tester) async {
    final FakeRideGateway gateway = inProgressGateway()..gate = Completer<void>();
    await pumpRide(tester, gateway, boundaryKey: boundary);
    await tester.tap(button(fr.rideComplete));
    await tester.pump(const Duration(milliseconds: 400));
    await shoot(tester, '02-en-course-envoi-en-cours');
    gateway.gate!.complete();
    await tester.pumpAndSettle();
  }, skip: !capture);

  testWidgets('capture fin de course enregistree sans reseau', (tester) async {
    await pumpRide(tester, queuedGateway(), boundaryKey: boundary);
    await tester.tap(button(fr.rideComplete));
    await tester.pumpAndSettle();
    await shoot(tester, '03-fin-de-course-enregistree-sans-reseau');
  }, skip: !capture);

  testWidgets('capture en course hors reseau', (tester) async {
    final FakeRideGateway gateway = inProgressGateway();
    final ProviderContainer container = await pumpRide(tester, gateway, boundaryKey: boundary);
    gateway.loadError = const NetworkUnavailable(NetworkFailure.unreachable);
    await container.read(rideControllerProvider.notifier).reload();
    await tester.pumpAndSettle();
    await shoot(tester, '04-en-course-hors-reseau');
  }, skip: !capture);

  testWidgets('capture refus transition invalide', (tester) async {
    final FakeRideGateway gateway = inProgressGateway()
      ..answer = ((RideAction _) =>
          const RideActionRefused(RideFailure.invalidTransition, traceId: 'DEMO-TRACE-0042'));
    await pumpRide(tester, gateway, boundaryKey: boundary);
    await tester.tap(button(fr.rideComplete));
    await tester.pumpAndSettle();
    await shoot(tester, '05-refus-transition-invalide');
  }, skip: !capture);

  testWidgets('capture refus destination manquante', (tester) async {
    final FakeRideGateway gateway = inProgressGateway(dropoffLabel: null)
      ..answer = ((RideAction _) =>
          const RideActionRefused(RideFailure.dropoffRequired, traceId: 'DEMO-TRACE-0422'));
    await pumpRide(tester, gateway, boundaryKey: boundary);
    await tester.tap(button(fr.rideComplete));
    await tester.pumpAndSettle();
    await shoot(tester, '06-refus-destination-manquante');
  }, skip: !capture);

  testWidgets('capture etat incertain', (tester) async {
    final FakeRideGateway gateway = inProgressGateway()..performError = StateError('panne');
    await pumpRide(tester, gateway, boundaryKey: boundary);
    await tester.tap(button(fr.rideComplete));
    await tester.pumpAndSettle();
    await shoot(tester, '07-etat-incertain');
  }, skip: !capture);

  testWidgets('capture course terminee avec montant', (tester) async {
    final FakeRideGateway gateway = inProgressGateway();
    await pumpRide(tester, gateway, boundaryKey: boundary);
    await tester.tap(button(fr.rideComplete));
    await tester.pumpAndSettle();
    await shoot(tester, '08-course-terminee-avec-montant');
  }, skip: !capture);

  testWidgets('capture course terminee payee', (tester) async {
    await pumpRide(
      tester,
      FakeRideGateway(ride: demoRide(status: RideStatus.paid, revision: 6, amountDueXof: 0)),
      boundaryKey: boundary,
    );
    await shoot(tester, '09-course-terminee-payee');
  }, skip: !capture);

  testWidgets('capture en course texte a 130 %', (tester) async {
    await pumpRide(tester, inProgressGateway(), boundaryKey: boundary, textScale: 1.3);
    await shoot(tester, '10-en-course-texte-130');
  }, skip: !capture);

  testWidgets('capture fin de course enregistree texte a 130 %', (tester) async {
    await pumpRide(tester, queuedGateway(), boundaryKey: boundary, textScale: 1.3);
    await tester.tap(button(fr.rideComplete));
    await tester.pumpAndSettle();
    await shoot(tester, '11-fin-de-course-enregistree-texte-130');
  }, skip: !capture);

  testWidgets('capture course terminee texte a 130 %', (tester) async {
    await pumpRide(
      tester,
      FakeRideGateway(
        ride: demoRide(
          status: RideStatus.completed,
          revision: 5,
          amountDueXof: 500,
          paymentMethod: OfferPaymentMethod.cash,
        ),
      ),
      boundaryKey: boundary,
      textScale: 1.3,
    );
    await shoot(tester, '12-course-terminee-texte-130');
  }, skip: !capture);

  testWidgets('capture en course sans destination', (tester) async {
    await pumpRide(tester, inProgressGateway(dropoffLabel: null), boundaryKey: boundary);
    await shoot(tester, '13-en-course-sans-destination');
  }, skip: !capture);
}
