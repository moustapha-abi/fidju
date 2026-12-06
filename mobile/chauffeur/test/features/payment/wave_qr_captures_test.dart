import 'dart:async';

import 'package:chauffeur/features/offer/offer_format.dart';
import 'package:chauffeur/features/payment/wave_qr_controller.dart';
import 'package:chauffeur/features/payment/wave_qr_gateway.dart';
import 'package:chauffeur/features/ride/ride_controller.dart' show rideControllerProvider;
import 'package:chauffeur/features/ride/ride_models.dart';
import 'package:chauffeur/features/ride/widgets/ride_button.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';

import '../ride/ride_captures_test.dart' show capture, loadFonts;
import '../ride/ride_fakes.dart';
import 'cash_fakes.dart';
import 'wave_qr_fakes.dart';

/// Captures des écrans de la déclaration « payé par Wave » par le QR fixe du marchand
/// (téléphone en portrait, 360 × 800 dp, sans bandeau de débogage, données fictives) :
/// choix du mode, « Paiement par Wave », « Course payée » par déclaration, « Payée · en
/// file » sans réseau, refus, paiement déjà en file, montant dû modifié, déclaration
/// non prise en compte, course payée pendant l'affichage, texte à 200 % sans réseau, et
/// l'écran d'encaissement en espèces avec un paiement Wave déjà en file.
///
/// Lancées seulement avec `--dart-define=FIDJU_CAPTURE=true` : sinon elles sont
/// ignorées. Le dossier est celui de l'action `captures-tests` du workflow
/// `mobile-outillage.yml`. La carte de la maquette n'existe pas encore : les captures
/// montrent le panneau noir sans carte. Les compteurs du jour de la maquette 05 et le
/// paiement en deux parts ne sont pas dans cette partie. Aucun QR réel, aucun numéro,
/// aucun nom de compte : pictogramme générique, marchand « [à fournir] ».
const String folder = '../../../../../docs/design/captures/2026-12-06-mobile-chauffeur-paiement-wave-qr';

void main() {
  setUpAll(() async {
    if (capture) await loadFonts();
  });

  final AppLocalizations fr = frTexts();
  const Key boundary = ValueKey<String>('capture');

  String xof(int amount) => fr.offerAmountValue(formatXof(amount));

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

  FakeWaveQrGateway queuedGateway() =>
      FakeWaveQrGateway()..answer = (String _, int _) => const WaveQrQueued('k1');

  FakeNetworkStatus offline() => FakeNetworkStatus()..online = false;

  testWidgets('capture choix du mode', (tester) async {
    await pumpRide(tester, FakeRideGateway(ride: completedRide()), boundaryKey: boundary);
    await shoot(tester, '01-choix-du-mode');
  }, skip: !capture);

  testWidgets('capture paiement par wave', (tester) async {
    await pumpWaveQr(tester, FakeWaveQrGateway(), boundaryKey: boundary);
    await shoot(tester, '02-paiement-par-wave-qr');
  }, skip: !capture);

  testWidgets('capture paiement par wave sans reseau', (tester) async {
    await pumpWaveQr(tester, FakeWaveQrGateway(), network: offline(), boundaryKey: boundary);
    await shoot(tester, '03-paiement-par-wave-qr-sans-reseau');
  }, skip: !capture);

  testWidgets('capture declaration envoi en cours', (tester) async {
    final FakeWaveQrGateway waveQr = FakeWaveQrGateway()..gate = Completer<void>();
    await pumpWaveQr(tester, waveQr, boundaryKey: boundary);
    await tester.tap(button(fr.waveQrDeclare));
    await tester.pump(const Duration(milliseconds: 400));
    await shoot(tester, '04-declaration-envoi-en-cours');
    waveQr.gate!.complete();
    await tester.pumpAndSettle();
  }, skip: !capture);

  testWidgets('capture course payee par wave', (tester) async {
    await pumpWaveQr(tester, FakeWaveQrGateway(), boundaryKey: boundary);
    await tester.tap(button(fr.waveQrDeclare));
    await tester.pumpAndSettle();
    await shoot(tester, '05-course-payee-par-wave-qr');
  }, skip: !capture);

  testWidgets('capture course payee par wave en file sans reseau', (tester) async {
    await pumpWaveQr(tester, queuedGateway(), network: offline(), boundaryKey: boundary);
    await tester.tap(button(fr.waveQrDeclare));
    await tester.pumpAndSettle();
    await shoot(tester, '06-course-payee-en-file-sans-reseau');
  }, skip: !capture);

  testWidgets('capture declaration refusee montant', (tester) async {
    final FakeWaveQrGateway waveQr = FakeWaveQrGateway()
      ..answer = (String _, int _) => const WaveQrRefused(WaveQrFailure.amountMismatch, traceId: 'T-DEMO-1');
    await pumpWaveQr(tester, waveQr, boundaryKey: boundary);
    await tester.tap(button(fr.waveQrDeclare));
    await tester.pumpAndSettle();
    await shoot(tester, '07-declaration-refusee-montant');
  }, skip: !capture);

  testWidgets('capture attente wave avec declaration offerte', (tester) async {
    await pumpRide(
      tester,
      FakeRideGateway(ride: waveCompleted(deadline: demoDeadline)),
      boundaryKey: boundary,
      settle: false,
    );
    await shoot(tester, '08-attente-wave-declaration-offerte');
  }, skip: !capture);

  testWidgets('capture paiement par wave texte 200 pour cent', (tester) async {
    await pumpWaveQr(tester, FakeWaveQrGateway(), textScale: 2.0, boundaryKey: boundary);
    await shoot(tester, '09-paiement-par-wave-qr-texte-200');
  }, skip: !capture);

  testWidgets('capture paiement deja en file', (tester) async {
    await pumpWaveQr(tester, FakeWaveQrGateway(), cash: FakeCashGateway()..pending = 'c1', boundaryKey: boundary);
    await shoot(tester, '10-paiement-deja-en-file');
  }, skip: !capture);

  testWidgets('capture montant du modifie', (tester) async {
    final FakeWaveQrGateway waveQr = FakeWaveQrGateway()
      ..answer = (String _, int _) => const WaveQrRefused(WaveQrFailure.amountMismatch);
    final FakeRideGateway rides = FakeRideGateway(ride: completedRide(amount: 500));
    await pumpWaveQr(tester, waveQr, rides: rides, boundaryKey: boundary);
    await tester.tap(button(fr.waveQrDeclare));
    await tester.pumpAndSettle();
    rides.ride = completedRide(amount: 700, revision: 9);
    await tester.tap(button(fr.rideRefresh));
    await tester.pumpAndSettle();
    expect(find.text(fr.waveQrAmountChanged(xof(700))), findsOneWidget);
    await shoot(tester, '11-montant-du-modifie');
  }, skip: !capture);

  testWidgets('capture declaration non prise en compte', (tester) async {
    final FakeWaveQrGateway waveQr = queuedGateway();
    final ProviderContainer container = await pumpWaveQr(tester, waveQr, boundaryKey: boundary);
    await tester.tap(button(fr.waveQrDeclare));
    await tester.pumpAndSettle();
    waveQr.pending = null;
    await container.read(waveQrControllerProvider.notifier).refresh();
    await tester.pumpAndSettle();
    expect(find.text(fr.waveQrExpiredTitle), findsOneWidget);
    await shoot(tester, '12-declaration-non-prise-en-compte');
  }, skip: !capture);

  testWidgets('capture course payee pendant l affichage', (tester) async {
    final FakeRideGateway rides = FakeRideGateway(ride: completedRide());
    final ProviderContainer container = await pumpWaveQr(tester, FakeWaveQrGateway(), rides: rides, boundaryKey: boundary);
    rides.ride = completedRide(status: RideStatus.paid, revision: 6);
    await container.read(rideControllerProvider.notifier).open(demoRideId);
    await tester.pumpAndSettle();
    expect(find.text(fr.waveQrPaidAlready), findsOneWidget);
    await shoot(tester, '13-course-payee-pendant-affichage');
  }, skip: !capture);

  testWidgets('capture paiement par wave sans reseau texte 200 pour cent', (tester) async {
    await pumpWaveQr(tester, FakeWaveQrGateway(), network: offline(), textScale: 2.0, boundaryKey: boundary);
    await shoot(tester, '14-paiement-par-wave-qr-sans-reseau-texte-200');
  }, skip: !capture);

  testWidgets('capture encaissement especes avec paiement wave deja en file', (tester) async {
    await pumpCash(tester, FakeCashGateway(), waveQr: FakeWaveQrGateway()..pending = 'w1', boundaryKey: boundary);
    expect(find.text(fr.cashWaveQueuedTitle), findsOneWidget);
    await shoot(tester, '15-encaissement-especes-paiement-deja-en-file');
  }, skip: !capture);
}
