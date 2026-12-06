import 'package:chauffeur/features/ride/ride_models.dart';
import 'package:chauffeur/features/ride/widgets/ride_button.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import 'ride_captures_test.dart' show capture, loadFonts;
import 'ride_fakes.dart';

/// Captures du paiement Wave après la course (téléphone en portrait, 360 × 800 dp, sans
/// bandeau de débogage, données fictives) : « Paiement Wave en attente », sans réseau,
/// « Course payée », paiement refusé avec repli en espèces, et le texte à 130 %.
///
/// Lancées seulement avec `--dart-define=FIDJU_CAPTURE=true` : sinon elles sont
/// ignorées. Le dossier est celui de l'action `captures-tests` du workflow
/// `mobile-outillage.yml`. La carte de la maquette `c_paiement` n'existe pas encore
/// (partie suivante) : les captures montrent le panneau noir sans carte. L'anneau
/// d'attente tourne : la capture est prise à un instant fixe (`pump`), sans
/// `pumpAndSettle`.
const String folder = '../../../../../docs/design/captures/2026-12-06-chauffeur-paiement-wave-attente';

void main() {
  setUpAll(() async {
    if (capture) await loadFonts();
  });

  final AppLocalizations fr = frTexts();
  const Key boundary = ValueKey<String>('capture');
  const Duration interval = Duration(seconds: 5);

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

  FakeRideGateway waiting() => FakeRideGateway(ride: waveCompleted(deadline: demoDeadline));

  FakeRideGateway refused() => FakeRideGateway(
    ride: waveCompleted(
      paymentStatus: RidePaymentStatus.failed,
      deadline: demoDeadline,
      revision: 6,
    ),
  );

  testWidgets('capture paiement Wave en attente', (tester) async {
    await pumpRide(tester, waiting(), boundaryKey: boundary, settle: false);
    await shoot(tester, '01-paiement-wave-en-attente');
  }, skip: !capture);

  testWidgets('capture paiement Wave en attente sans reseau', (tester) async {
    final FakeRideGateway gateway = waiting();
    await pumpRide(tester, gateway, boundaryKey: boundary, settle: false, waveInterval: interval);
    gateway.loadError = const NetworkUnavailable(NetworkFailure.unreachable);
    await tester.pump(interval);
    await tester.pump(const Duration(milliseconds: 100));
    await shoot(tester, '02-paiement-wave-en-attente-sans-reseau');
  }, skip: !capture);

  testWidgets('capture course payee', (tester) async {
    final FakeRideGateway gateway = waiting();
    await pumpRide(
      tester,
      gateway,
      boundaryKey: boundary,
      settle: false,
      waveInterval: interval,
      onAvailable: () {},
    );
    gateway.ride = wavePaid();
    await tester.pump(interval);
    await tester.pump(const Duration(milliseconds: 100));
    expect(find.widgetWithText(RideButton, fr.cashAvailable), findsOneWidget);
    await shoot(tester, '03-course-payee');
  }, skip: !capture);

  testWidgets('capture paiement Wave refuse, repli en especes', (tester) async {
    await pumpRide(tester, refused(), boundaryKey: boundary, settle: false);
    await shoot(tester, '04-paiement-wave-refuse-especes');
  }, skip: !capture);

  testWidgets('capture paiement Wave abandonne', (tester) async {
    await pumpRide(
      tester,
      FakeRideGateway(
        ride: waveCompleted(
          paymentStatus: RidePaymentStatus.cancelled,
          deadline: demoDeadline,
          revision: 6,
        ),
      ),
      boundaryKey: boundary,
      settle: false,
    );
    await shoot(tester, '07-paiement-wave-abandonne-especes');
  }, skip: !capture);

  testWidgets('capture paiement Wave non recu, delai ecoule', (tester) async {
    DateTime now = demoNow;
    await pumpRide(
      tester,
      waiting(),
      boundaryKey: boundary,
      settle: false,
      clock: () => now,
      waveInterval: interval,
    );
    now = demoDeadline;
    await tester.pump(const Duration(minutes: 10));
    await tester.pump(const Duration(milliseconds: 100));
    await shoot(tester, '08-paiement-wave-non-recu-especes');
  }, skip: !capture);

  testWidgets('capture paiement Wave en attente texte a 130 %', (tester) async {
    await pumpRide(tester, waiting(), boundaryKey: boundary, textScale: 1.3, settle: false);
    await shoot(tester, '05-paiement-wave-en-attente-texte-130');
  }, skip: !capture);

  testWidgets('capture paiement Wave refuse texte a 130 %', (tester) async {
    await pumpRide(tester, refused(), boundaryKey: boundary, textScale: 1.3, settle: false);
    await shoot(tester, '06-paiement-wave-refuse-texte-130');
  }, skip: !capture);
}
