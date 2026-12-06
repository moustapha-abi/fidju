import 'dart:async';

import 'package:chauffeur/features/offer/offer_format.dart';
import 'package:chauffeur/features/payment/cash_gateway.dart';
import 'package:chauffeur/features/payment/cash_models.dart';
import 'package:chauffeur/features/ride/widgets/ride_button.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import '../ride/ride_captures_test.dart' show capture, loadFonts;
import '../ride/ride_fakes.dart';
import 'cash_fakes.dart';

/// Captures des écrans « Encaissement en espèces » et « Course payée » (téléphone en
/// portrait, 360 × 800 dp, sans bandeau de débogage, données fictives).
///
/// Lancées seulement avec `--dart-define=FIDJU_CAPTURE=true` : sinon elles sont
/// ignorées. Le dossier est celui de l'action `captures-tests` du workflow
/// `mobile-outillage.yml`. La carte de la maquette n'existe pas encore (partie
/// suivante) : les captures montrent le panneau noir sans carte. Les compteurs du
/// jour de la maquette `c_paye` et la saisie d'un montant différent ne sont pas dans
/// cette partie.
const String folder = '../../../../../docs/design/captures/2026-12-06-chauffeur-encaissement-especes';

void main() {
  setUpAll(() async {
    if (capture) await loadFonts();
  });

  final AppLocalizations fr = frTexts();
  const Key boundary = ValueKey<String>('capture');

  Finder button(String label) => find.widgetWithText(RideButton, label);

  String confirmLabel(int amount) => fr.cashConfirm(fr.offerAmountValue(formatXof(amount)));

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

  FakeCashGateway queuedGateway() =>
      FakeCashGateway()..answer = (String _, int _) => const CashQueued('k1');

  testWidgets('capture encaissement nominal', (tester) async {
    await pumpCash(tester, FakeCashGateway(), boundaryKey: boundary);
    await shoot(tester, '01-encaissement-nominal');
  }, skip: !capture);

  testWidgets('capture encaissement envoi en cours', (tester) async {
    final FakeCashGateway cash = FakeCashGateway()..gate = Completer<void>();
    await pumpCash(tester, cash, boundaryKey: boundary);
    await tester.tap(button(confirmLabel(500)));
    await tester.pump(const Duration(milliseconds: 400));
    await shoot(tester, '02-encaissement-envoi-en-cours');
    cash.gate!.complete();
    await tester.pumpAndSettle();
  }, skip: !capture);

  testWidgets('capture course payee en especes', (tester) async {
    await pumpCash(tester, FakeCashGateway(), boundaryKey: boundary);
    await tester.tap(button(confirmLabel(500)));
    await tester.pumpAndSettle();
    await shoot(tester, '03-course-payee-especes');
  }, skip: !capture);

  testWidgets('capture encaissement enregistre sans reseau', (tester) async {
    await pumpCash(tester, queuedGateway(), boundaryKey: boundary, network: FakeNetworkStatus()..online = false);
    await tester.tap(button(confirmLabel(500)));
    await tester.pumpAndSettle();
    await shoot(tester, '04-encaissement-enregistre-sans-reseau');
  }, skip: !capture);

  testWidgets('capture course deja payee', (tester) async {
    final FakeCashGateway cash = FakeCashGateway()
      ..answer = (String _, int _) => const CashRefused(CashFailure.alreadyCompleted);
    await pumpCash(tester, cash, boundaryKey: boundary);
    await tester.tap(button(confirmLabel(500)));
    await tester.pumpAndSettle();
    await shoot(tester, '05-course-deja-payee');
  }, skip: !capture);

  testWidgets('capture refus remise de caisse validee', (tester) async {
    final FakeCashGateway cash = FakeCashGateway()
      ..answer = (String _, int _) =>
          const CashRefused(CashFailure.handoverValidated, traceId: 'DEMO-TRACE-0409');
    await pumpCash(tester, cash, boundaryKey: boundary);
    await tester.tap(button(confirmLabel(500)));
    await tester.pumpAndSettle();
    await shoot(tester, '06-refus-remise-validee');
  }, skip: !capture);

  testWidgets('capture refus course introuvable', (tester) async {
    final FakeCashGateway cash = FakeCashGateway()
      ..answer = (String _, int _) =>
          const CashRefused(CashFailure.notFound, traceId: 'DEMO-TRACE-0404');
    await pumpCash(tester, cash, boundaryKey: boundary);
    await tester.tap(button(confirmLabel(500)));
    await tester.pumpAndSettle();
    await shoot(tester, '07-refus-course-introuvable');
  }, skip: !capture);

  testWidgets('capture encaissement texte a 130 %', (tester) async {
    await pumpCash(tester, FakeCashGateway(), boundaryKey: boundary, textScale: 1.3);
    await shoot(tester, '08-encaissement-texte-130');
  }, skip: !capture);
}
