import 'dart:async';

import 'package:chauffeur/features/cancel/cancel_gateway.dart';
import 'package:chauffeur/features/offer/offer_controller.dart';
import 'package:chauffeur/features/ride/ride_gateway.dart';
import 'package:chauffeur/features/ride/ride_models.dart';
import 'package:chauffeur/features/ride/widgets/ride_button.dart';
import 'package:chauffeur/features/service/shift_models.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';

import '../offer/offer_fakes.dart';
import '../ride/ride_captures_test.dart' show capture, loadFonts;
import '../ride/ride_fakes.dart' as rd show FakeRideGateway, demoRide, pumpRide;
import '../service/service_fakes.dart' as svc show FakeShiftGateway, demoShift, pumpService;
import 'cancel_fakes.dart' as cf;

/// Captures de l'annulation de la course par le chauffeur dans l'app (téléphone en portrait,
/// 360 × 800 dp, sans bandeau de débogage, données fictives) : les boutons d'entrée des
/// écrans « Vers le passager » et « Sur place », l'écran d'annulation (motif vide, motif
/// saisi, « Passager absent », sans réseau, texte agrandi), le refus 409 et le retour à
/// Disponible avec son message.
///
/// Lancées seulement avec `--dart-define=FIDJU_CAPTURE=true` : sinon elles sont
/// ignorées. La carte de la maquette n'existe pas encore (partie suivante) : les captures
/// montrent le panneau noir sans carte. Le motif est un texte fictif, pas une liste de motifs.
const String folder = '../../../../../docs/design/captures/2026-12-10-chauffeur-annulation-app';
const String folderUncertain =
    '../../../../../docs/design/captures/2026-12-10-chauffeur-annulation-incertaine-app';

void main() {
  setUpAll(() async {
    if (capture) await loadFonts();
  });

  final AppLocalizations fr = frTexts();
  const Key boundary = ValueKey<String>('capture');

  Finder button(String label) => find.widgetWithText(RideButton, label);

  Future<void> shoot(WidgetTester tester, String name, {String dir = folder}) async {
    await tester.runAsync(() async {
      final BuildContext context = tester.element(find.byKey(boundary));
      await precacheImage(
        const AssetImage('assets/logo/logo-fidju-sans-slogan.png', package: 'fidju_shared'),
        context,
      );
    });
    await tester.pump();
    expect(tester.takeException(), isNull);
    await expectLater(find.byKey(boundary), matchesGoldenFile('$dir/$name.png'));
  }

  Future<void> writeReason(WidgetTester tester) async {
    await tester.enterText(find.byType(TextField), cf.demoReason);
    await tester.pump();
  }

  testWidgets('capture vers le passager avec « Annuler la course »', (tester) async {
    await rd.pumpRide(tester, rd.FakeRideGateway(), boundaryKey: boundary);
    await shoot(tester, '09-vers-le-passager-bouton-annuler');
  }, skip: !capture);

  testWidgets('capture sur place avec « Passager absent : annuler »', (tester) async {
    await rd.pumpRide(
      tester,
      rd.FakeRideGateway(ride: rd.demoRide(status: RideStatus.onSite)),
      boundaryKey: boundary,
    );
    await shoot(tester, '10-sur-place-bouton-passager-absent');
  }, skip: !capture);

  testWidgets('capture annuler motif vide', (tester) async {
    await cf.pumpCancel(tester, cf.FakeCancelGateway(), boundaryKey: boundary);
    await shoot(tester, '01-annuler-motif-vide-bouton-inactif');
  }, skip: !capture);

  testWidgets('capture annuler motif saisi', (tester) async {
    await cf.pumpCancel(tester, cf.FakeCancelGateway(), boundaryKey: boundary);
    await writeReason(tester);
    await shoot(tester, '02-annuler-motif-saisi');
  }, skip: !capture);

  testWidgets('capture refus 409 annulation impossible', (tester) async {
    final cf.FakeCancelGateway gateway = cf.FakeCancelGateway()
      ..results.add(const CancelNotCancellable());
    await cf.pumpCancel(tester, gateway, boundaryKey: boundary);
    await writeReason(tester);
    await tester.tap(button(fr.cancelConfirm));
    await tester.pumpAndSettle();
    await shoot(tester, '04-refus-409-annulation-impossible');
  }, skip: !capture);

  testWidgets('capture annuler sans reseau', (tester) async {
    final cf.FakeNetworkStatus network = cf.FakeNetworkStatus()..online = false;
    await cf.pumpCancel(tester, cf.FakeCancelGateway(), network: network, boundaryKey: boundary);
    await writeReason(tester);
    await shoot(tester, '05-annuler-sans-reseau');
  }, skip: !capture);

  testWidgets('capture passager absent motif vide', (tester) async {
    await cf.pumpCancel(
      tester,
      cf.FakeCancelGateway(),
      ride: cf.demoRide(status: RideStatus.onSite),
      boundaryKey: boundary,
    );
    await shoot(tester, '06-passager-absent-motif-vide');
  }, skip: !capture);

  testWidgets('capture annuler motif saisi texte a 200 %', (tester) async {
    await cf.pumpCancel(tester, cf.FakeCancelGateway(), boundaryKey: boundary, textScale: 2.0);
    await writeReason(tester);
    await shoot(tester, '07-annuler-motif-saisi-texte-200');
  }, skip: !capture);

  testWidgets('capture annuler motif saisi texte a 200 % defile', (tester) async {
    await cf.pumpCancel(tester, cf.FakeCancelGateway(), boundaryKey: boundary, textScale: 2.0);
    await writeReason(tester);
    await tester.ensureVisible(find.text(fr.cancelReady));
    await tester.pumpAndSettle();
    await shoot(tester, '11-annuler-motif-saisi-texte-200-defile');
  }, skip: !capture);

  testWidgets('capture annuler sans reseau texte a 200 % defile', (tester) async {
    final cf.FakeNetworkStatus network = cf.FakeNetworkStatus()..online = false;
    await cf.pumpCancel(
      tester,
      cf.FakeCancelGateway(),
      network: network,
      boundaryKey: boundary,
      textScale: 2.0,
    );
    await writeReason(tester);
    // À 200 %, la raison est plus haute que la zone visible du corps : le corps
    // défile jusqu'à la fin de la raison, posée juste au-dessus des boutons.
    await Scrollable.ensureVisible(
      tester.element(find.text(fr.cancelOfflineReason)),
      alignment: 1.0,
    );
    await tester.pumpAndSettle();
    await shoot(tester, '12-annuler-sans-reseau-texte-200-defile');
  }, skip: !capture);

  testWidgets('capture annulation non confirmee', (tester) async {
    final cf.FakeCancelGateway gateway = cf.FakeCancelGateway()
      ..results.add(const CancelRetry(offline: false, failure: CancelFailure.serverBusy));
    await cf.pumpCancel(tester, gateway, boundaryKey: boundary);
    await writeReason(tester);
    await tester.tap(button(fr.cancelConfirm));
    await tester.pumpAndSettle();
    await shoot(tester, '13-annulation-non-confirmee');
  }, skip: !capture);

  testWidgets('capture annuler sans reseau texte a 200 %', (tester) async {
    final cf.FakeNetworkStatus network = cf.FakeNetworkStatus()..online = false;
    await cf.pumpCancel(
      tester,
      cf.FakeCancelGateway(),
      network: network,
      boundaryKey: boundary,
      textScale: 2.0,
    );
    await writeReason(tester);
    await shoot(tester, '08-annuler-sans-reseau-texte-200');
  }, skip: !capture);

  testWidgets('capture annulation non confirmée après retour du réseau', (tester) async {
    final cf.FakeNetworkStatus network = cf.FakeNetworkStatus();
    final cf.FakeCancelGateway gateway = cf.FakeCancelGateway()
      ..results.add(const CancelRetry(offline: true));
    await cf.pumpCancel(tester, gateway, network: network, boundaryKey: boundary);
    await writeReason(tester);
    await tester.tap(button(fr.cancelConfirm));
    await tester.pumpAndSettle();
    network.online = true;
    network.changes.add(true);
    await tester.runAsync(() => Future<void>.delayed(Duration.zero));
    await tester.pumpAndSettle();
    await shoot(tester, '01-non-confirmee-reseau-revenu', dir: folderUncertain);
  }, skip: !capture);

  testWidgets('capture sans réseau à 100 %', (tester) async {
    final cf.FakeNetworkStatus network = cf.FakeNetworkStatus()..online = false;
    await cf.pumpCancel(tester, cf.FakeCancelGateway(), network: network, boundaryKey: boundary);
    await writeReason(tester);
    await shoot(tester, '02-sans-reseau-100', dir: folderUncertain);
  }, skip: !capture);

  testWidgets('capture sans réseau à 200 % avec indice de défilement', (tester) async {
    final cf.FakeNetworkStatus network = cf.FakeNetworkStatus()..online = false;
    await cf.pumpCancel(
      tester,
      cf.FakeCancelGateway(),
      network: network,
      boundaryKey: boundary,
      textScale: 2.0,
    );
    await writeReason(tester);
    await shoot(tester, '03-sans-reseau-200-indice', dir: folderUncertain);
  }, skip: !capture);

  testWidgets('capture retour a disponible course annulee', (tester) async {
    final FakeOfferGateway offers = FakeOfferGateway();
    await svc.pumpService(
      tester,
      svc.FakeShiftGateway(context: ServiceContext(openShift: svc.demoShift())),
      offers: offers,
      boundaryKey: boundary,
      extra: <Override>[
        offerClockProvider.overrideWithValue(() => demoNow),
        offerTimerFactoryProvider.overrideWithValue(
          (Duration period, void Function(Timer timer) callback) => FakeTimer(),
        ),
        rideGatewayProvider.overrideWithValue(rd.FakeRideGateway()),
        rideClockProvider.overrideWithValue(() => demoNow),
        cancelGatewayProvider.overrideWithValue(cf.FakeCancelGateway()),
      ],
    );
    await tester.runAsync(() => Future<void>.delayed(Duration.zero));
    await tester.pumpAndSettle();
    await tester.tap(find.widgetWithText(TextButton, fr.offerAccept));
    await tester.runAsync(() => Future<void>.delayed(Duration.zero));
    await tester.pumpAndSettle();
    await tester.tap(button(fr.cancelRideButton));
    await tester.pumpAndSettle();
    await writeReason(tester);
    await tester.tap(button(fr.cancelConfirm));
    await tester.runAsync(() => Future<void>.delayed(Duration.zero));
    await tester.pumpAndSettle();
    await shoot(tester, '03-retour-disponible-course-annulee');
  }, skip: !capture);
}
