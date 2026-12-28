import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:passager/features/receipt/receipt_gateway.dart';
import 'package:passager/features/receipt/receipt_models.dart';

import '../../support/capture_fonts.dart';
import '../ride/destination/support.dart' show captureFrameKey;
import 'receipt_fakes.dart';

/// Captures du reçu (L1-PAY-04), golden tests à 360 × 800 dp. Données toutes fictives.
///
/// Sans option, chaque test vérifie seulement que l'état s'affiche sans erreur. Pour produire
/// les PNG (vraies polices, vraies icônes) :
///
///     flutter test --dart-define=FIDJU_CAPTURE=true --update-goldens \
///       test/features/receipt/receipt_captures_test.dart
const bool _capture = bool.fromEnvironment('FIDJU_CAPTURE');
const String _folder = '../../../../../docs/design/captures/2026-12-28-passager-recu-course-app';

Future<void> _shoot(WidgetTester tester, String name) async {
  expect(tester.takeException(), isNull);
  if (!_capture) return;
  await tester.pump(const Duration(milliseconds: 300));
  await expectLater(find.byKey(captureFrameKey), matchesGoldenFile('$_folder/$name.png'));
}

void main() {
  late FakeReceiptGateway receipts;

  setUpAll(() async {
    await DakarTime.ensureInitialized();
    await loadCaptureFonts();
  });
  setUp(() => receipts = FakeReceiptGateway());

  Future<void> open(WidgetTester tester, {double textScale = 1}) async {
    await pumpPaid(tester, receipts: receipts, textScale: textScale);
    await openReceipt(tester);
  }

  testWidgets('capture : accès depuis « Course payée »', (WidgetTester tester) async {
    await pumpPaid(tester, receipts: receipts);
    await _shoot(tester, '01-course-payee-voir-mon-recu');
  });

  for (final (String file, Receipt receipt) in <(String, Receipt)>[
    ('02-recu-wave', sampleReceipt()),
    (
      '03-recu-especes-reduction-ecart',
      sampleReceipt(method: 'CASH', discount: 100, promoCode: 'DEMO', paid: 300, reference: null),
    ),
    (
      '04-recu-rembourse',
      sampleReceipt(
        refunds: <Map<String, Object?>>[
          <String, Object?>{'amountXof': 500, 'refundedAt': '2026-12-29T09:00:00Z'},
        ],
      ),
    ),
    ('05-recu-course-anonymisee', sampleReceipt(pickup: null, dropoff: null)),
    ('06-recu-wave-sans-reference', sampleReceipt(reference: null)),
  ]) {
    testWidgets('capture : $file', (WidgetTester tester) async {
      receipts.answer = () => ReceiptLoaded(receipt);
      await open(tester);
      await _shoot(tester, file);
    });
  }

  testWidgets('capture : chargement', (WidgetTester tester) async {
    receipts.gate = Completer<void>();
    await open(tester);
    await _shoot(tester, '07-chargement');
    receipts.gate!.complete();
    await pumpFrames(tester);
  });

  for (final (String file, ReceiptFailure failure) in <(String, ReceiptFailure)>[
    ('08-sans-reseau', ReceiptFailure.offline),
    ('09-erreur-serveur', ReceiptFailure.unavailable),
  ]) {
    testWidgets('capture : $file', (WidgetTester tester) async {
      receipts.answer = () => ReceiptFailed(failure);
      await open(tester);
      await _shoot(tester, file);
    });
  }

  testWidgets('capture : reçu déjà chargé, sans réseau', (WidgetTester tester) async {
    await open(tester);
    await closeReceipt(tester);
    receipts.answer = () => const ReceiptFailed(ReceiptFailure.offline);
    await openReceipt(tester);
    await _shoot(tester, '10-recu-deja-charge-sans-reseau');
  });

  testWidgets('capture : texte à 130 %', (WidgetTester tester) async {
    await open(tester, textScale: 1.3);
    await _shoot(tester, '11-recu-texte-130');
  });
}
