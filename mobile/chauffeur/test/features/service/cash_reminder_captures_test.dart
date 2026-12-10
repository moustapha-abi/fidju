import 'package:chauffeur/features/payment/cash_gateway.dart';
import 'package:chauffeur/features/queue/queue_gateway.dart';
import 'package:chauffeur/features/service/shift_models.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';

import '../payment/cash_fakes.dart' show FakeCashGateway;
import '../queue/queue_fakes.dart' show FakeQueueGateway, cashAction;
import '../ride/ride_captures_test.dart' show capture, loadFonts;
import 'service_fakes.dart';

/// Captures de « Disponible » avec et sans rappel d'un encaissement en espèces en file
/// (téléphone en portrait, 360 × 800 dp, sans bandeau de débogage, données fictives).
///
/// Lancées seulement avec `--dart-define=FIDJU_CAPTURE=true` : sinon elles sont
/// ignorées. Le dossier est celui de l'action `captures-tests` du workflow
/// `mobile-outillage.yml`.
const String folder = '../../../../../docs/design/captures/2026-12-10-chauffeur-rappel-encaissement-en-file';

void main() {
  setUpAll(() async {
    await DakarTime.ensureInitialized();
    if (capture) await loadFonts();
  });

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

  Future<void> pumpAvailable(WidgetTester tester, FakeQueueGateway queue, {double textScale = 1.0}) =>
      pumpService(
        tester,
        FakeShiftGateway(context: ServiceContext(openShift: demoShift())),
        boundaryKey: boundary,
        textScale: textScale,
        extra: <Override>[
          queueGatewayProvider.overrideWithValue(queue),
          cashGatewayProvider.overrideWithValue(FakeCashGateway()),
        ],
      );

  FakeQueueGateway withReminder() => FakeQueueGateway(<OutboxPendingAction>[cashAction(amountXof: 500)]);

  testWidgets('capture Disponible avec rappel d\'un encaissement en file', (tester) async {
    await pumpAvailable(tester, withReminder());
    await shoot(tester, '01-disponible-rappel-encaissement-en-file');
  }, skip: !capture);

  testWidgets('capture Disponible sans rappel', (tester) async {
    await pumpAvailable(tester, FakeQueueGateway());
    await shoot(tester, '02-disponible-sans-rappel');
  }, skip: !capture);

  testWidgets('capture Disponible avec rappel, texte à 130 %', (tester) async {
    await pumpAvailable(tester, withReminder(), textScale: 1.3);
    await shoot(tester, '03-disponible-rappel-encaissement-en-file-texte-130');
  }, skip: !capture);

  testWidgets('capture Disponible sans rappel, texte à 130 %', (tester) async {
    await pumpAvailable(tester, FakeQueueGateway(), textScale: 1.3);
    await shoot(tester, '04-disponible-sans-rappel-texte-130');
  }, skip: !capture);
}
