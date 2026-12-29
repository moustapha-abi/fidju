import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:passager/features/receipt/receipt_sms_sender.dart';

import '../../support/capture_fonts.dart';
import '../ride/destination/support.dart' show captureFrameKey;
import 'receipt_fakes.dart';

/// Captures de la demande du reçu par SMS (L1-PAY-04), golden tests à 360 × 800 dp. Données
/// toutes fictives.
///
///     flutter test --dart-define=FIDJU_CAPTURE=true --update-goldens \
///       test/features/receipt/receipt_sms_captures_test.dart
const bool _capture = bool.fromEnvironment('FIDJU_CAPTURE');
const String _folder = '../../../../../docs/design/captures/2026-12-29-passager-recu-sms-app';

Future<void> _shoot(WidgetTester tester, String name) async {
  expect(tester.takeException(), isNull);
  if (!_capture) return;
  await tester.runAsync(() async {
    final BuildContext context = tester.element(find.byType(Navigator).first);
    // Le logo est une image du paquet partagé : décodé avant la capture.
    await precacheImage(
      const AssetImage('assets/logo/logo-fidju-sans-slogan.png', package: 'fidju_shared'),
      context,
    );
  });
  await tester.pump(const Duration(milliseconds: 300));
  await expectLater(find.byKey(captureFrameKey), matchesGoldenFile('$_folder/$name.png'));
}

void main() {
  setUpAll(() async {
    await DakarTime.ensureInitialized();
    await loadCaptureFonts();
  });

  Future<void> open(WidgetTester tester, FakeReceiptSmsSender sms, {double textScale = 1}) async {
    await pumpPaid(tester, receipts: FakeReceiptGateway(), sms: sms, textScale: textScale);
    await openReceipt(tester);
    await tester.ensureVisible(find.byKey(smsKey));
    await pumpFrames(tester);
  }

  testWidgets('capture : bouton « Recevoir le reçu par SMS »', (WidgetTester tester) async {
    await open(tester, FakeReceiptSmsSender());
    await _shoot(tester, '01-recu-bouton-sms');
  });

  for (final (String file, ReceiptSmsResult answer) in <(String, ReceiptSmsResult)>[
    ('02-envoi-demande', const ReceiptSmsSent('+221 77 *** ** 67')),
    ('03-sans-reseau-demande-gardee', const ReceiptSmsKept('k-1', ReceiptSmsWait.offline)),
    ('04-limite-atteinte', const ReceiptSmsRefused(ReceiptSmsFailure.limited)),
    ('05-refus-numero-inconnu', const ReceiptSmsRefused(ReceiptSmsFailure.noRecipient)),
    ('06-panne-nouvel-essai', const ReceiptSmsRefused(ReceiptSmsFailure.unavailable)),
  ]) {
    testWidgets('capture : $file', (WidgetTester tester) async {
      await open(tester, FakeReceiptSmsSender()..answer = answer);
      await tapKey(tester, smsKey);
      await pumpFrames(tester);
      await _shoot(tester, file);
    });
  }

  testWidgets('capture : envoi en cours', (WidgetTester tester) async {
    final FakeReceiptSmsSender sms = FakeReceiptSmsSender()..gate = Completer<void>();
    await open(tester, sms);
    await tapKey(tester, smsKey);
    await pumpFrames(tester);
    await _shoot(tester, '08-envoi-en-cours');
    sms.gate!.complete();
    await pumpFrames(tester);
  });

  testWidgets('capture : limite, texte à 130 %', (WidgetTester tester) async {
    final FakeReceiptSmsSender sms = FakeReceiptSmsSender()
      ..answer = const ReceiptSmsRefused(ReceiptSmsFailure.limited);
    await open(tester, sms, textScale: 1.3);
    await tapKey(tester, smsKey);
    await pumpFrames(tester);
    await _shoot(tester, '07-limite-texte-130');
  });
}
