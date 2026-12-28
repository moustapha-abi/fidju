import 'package:chauffeur/features/payment/cash_gateway.dart' show CashQueued;
import 'package:chauffeur/features/ride/widgets/ride_button.dart';
import 'package:chauffeur/features/service/shift_models.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import '../payment/cash_fakes.dart';
import '../payment/wave_qr_fakes.dart';
import '../ride/ride_captures_test.dart' show capture, loadFonts;
import 'day_counters_fakes.dart';
import 'service_fakes.dart';

/// Captures des compteurs du jour sur « Disponible » et sur « Course payée »
/// (téléphone en portrait, 360 × 800 dp, sans bandeau de débogage, données fictives).
///
/// Lancées seulement avec `--dart-define=FIDJU_CAPTURE=true` : sinon elles sont
/// ignorées. Le dossier est celui de l'action `captures-tests` du workflow
/// `mobile-outillage.yml`. La carte de la maquette n'existe pas encore : les captures
/// montrent le panneau noir sans carte.
const String folder = '../../../../../docs/design/captures/2026-12-09-chauffeur-compteurs-du-jour';

void main() {
  setUpAll(() async {
    await DakarTime.ensureInitialized();
    if (capture) await loadFonts();
  });

  final AppLocalizations fr = frTexts();
  const Key boundary = ValueKey<String>('capture');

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

  FakeCloseGateway closeWith(int rides, int cashXof) => FakeCloseGateway()..summary = countersSummary(rides: rides, cash: cashXof);

  Future<void> pumpAvailable(WidgetTester tester, FakeCloseGateway close, {double textScale = 1.0}) =>
      pumpService(
        tester,
        FakeShiftGateway(context: ServiceContext(openShift: demoShift())),
        close: close,
        boundaryKey: boundary,
        textScale: textScale,
      );

  testWidgets('capture Disponible avec compteurs', (tester) async {
    await pumpAvailable(tester, closeWith(6, 4000));
    await shoot(tester, '01-disponible-compteurs');
  }, skip: !capture);

  testWidgets('capture Disponible sans valeur lue', (tester) async {
    await pumpAvailable(tester, FakeCloseGateway());
    await shoot(tester, '02-disponible-compteurs-sans-valeur');
  }, skip: !capture);

  testWidgets('capture Disponible texte agrandi', (tester) async {
    await pumpAvailable(tester, closeWith(12, 12500), textScale: 1.5);
    await shoot(tester, '03-disponible-compteurs-texte-agrandi');
  }, skip: !capture);

  testWidgets('capture Course payée en espèces avec compteurs', (tester) async {
    await pumpCash(tester, FakeCashGateway(), boundaryKey: boundary, extra: seededCounters(closeWith(6, 4000)));
    await tester.tap(find.widgetWithText(RideButton, fr.cashConfirm(fr.offerAmountValue('500'))));
    await tester.pumpAndSettle();
    await shoot(tester, '04-course-payee-especes-compteurs');
  }, skip: !capture);

  testWidgets('capture Course payée Wave QR avec compteurs', (tester) async {
    await pumpWaveQr(tester, FakeWaveQrGateway(), boundaryKey: boundary, extra: seededCounters(closeWith(6, 4000)));
    await tester.tap(find.widgetWithText(RideButton, fr.waveQrDeclare));
    await tester.pumpAndSettle();
    await shoot(tester, '05-course-payee-wave-qr-compteurs');
  }, skip: !capture);

  testWidgets('capture Payée en file avec compteurs', (tester) async {
    await pumpCash(
      tester,
      FakeCashGateway()..answer = (String _, int _) => const CashQueued('k1'),
      boundaryKey: boundary,
      network: FakeNetworkStatus()..online = false,
      extra: seededCounters(closeWith(6, 4000)),
    );
    await tester.tap(find.widgetWithText(RideButton, fr.cashConfirm(fr.offerAmountValue('500'))));
    await tester.pumpAndSettle();
    await shoot(tester, '06-payee-en-file-compteurs');
  }, skip: !capture);
}
