import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:passager/features/receipt/receipt_controller.dart';
import 'package:passager/features/receipt/receipt_gateway.dart';
import 'package:passager/features/receipt/receipt_models.dart';
import 'package:passager/features/receipt/receipt_sms_controller.dart';
import 'package:passager/features/receipt/receipt_sms_sender.dart';
import 'package:passager/l10n/generated/app_localizations.dart';

import 'receipt_fakes.dart';

void main() {
  final AppLocalizations fr = frTexts();
  late FakeReceiptGateway receipts;
  late FakeReceiptSmsSender sms;

  setUpAll(DakarTime.ensureInitialized);
  setUp(() {
    receipts = FakeReceiptGateway();
    sms = FakeReceiptSmsSender();
  });

  Future<ProviderContainer> open(WidgetTester tester, {double textScale = 1}) async {
    final ProviderContainer container = await pumpPaid(
      tester,
      receipts: receipts,
      sms: sms,
      textScale: textScale,
    );
    await openReceipt(tester);
    return container;
  }

  Future<void> ask(WidgetTester tester) async {
    await tapKey(tester, smsKey);
    await pumpFrames(tester);
  }

  testWidgets('bouton d\'au moins 48 dp, sans champ de destinataire ni envoi avant le toucher', (
    WidgetTester tester,
  ) async {
    await open(tester);

    final Size size = tester.getSize(
      find.descendant(of: find.byKey(smsKey), matching: find.byType(TextButton)),
    );
    expect(size.height, greaterThanOrEqualTo(48));
    expect(find.byType(TextField), findsNothing);
    expect(sms.sent, isEmpty);
  });

  testWidgets('202 : confirmation avec le numéro masqué, plus de bouton', (
    WidgetTester tester,
  ) async {
    await open(tester);
    await ask(tester);

    expect(sms.sent, <String>[rideId]);
    expect(find.text(fr.receiptSmsSent('+221 77 *** ** 67')), findsOneWidget);
    expect(find.byKey(smsKey), findsNothing);
    expect(find.byKey(cardKey), findsOneWidget);
  });

  testWidgets('envoi en cours : un second toucher ne demande rien de plus', (
    WidgetTester tester,
  ) async {
    sms.gate = Completer<void>();
    final ProviderContainer container = await open(tester);
    await ask(tester);

    expect(find.text(fr.receiptSmsSending), findsOneWidget);
    expect(isActive(tester, smsKey), isFalse);
    unawaited(container.read(receiptSmsProvider.notifier).send());
    await pumpFrames(tester);
    expect(sms.sent, hasLength(1));
    sms.gate!.complete();
    await pumpFrames(tester);
  });

  for (final (ReceiptSmsFailure failure, String message, bool retry)
      in <(ReceiptSmsFailure, String, bool)>[
        (ReceiptSmsFailure.notPaid, fr.receiptSmsNotPaid, false),
        (ReceiptSmsFailure.noRecipient, fr.receiptSmsNoRecipient, false),
        (ReceiptSmsFailure.forbidden, fr.receiptSmsForbidden, false),
        (ReceiptSmsFailure.notFound, fr.receiptNotFound, false),
        (ReceiptSmsFailure.session, fr.receiptSessionEnded, false),
        (ReceiptSmsFailure.limited, fr.receiptSmsLimited, true),
        (ReceiptSmsFailure.offline, fr.receiptSmsOffline, true),
        (ReceiptSmsFailure.unavailable, fr.receiptSmsUnavailable, true),
      ]) {
    testWidgets('refus ${failure.name} : message en français', (WidgetTester tester) async {
      sms.answer = ReceiptSmsRefused(failure);
      await open(tester);
      await ask(tester);

      expect(find.text(message), findsOneWidget);
      expect(
        tester
            .widget<StatusBanner>(find.byKey(const ValueKey<String>('receipt-sms-refused')))
            .variant,
        failure == ReceiptSmsFailure.limited
            ? StatusBannerVariant.warning
            : StatusBannerVariant.error,
      );
      expect(find.byKey(smsKey), retry ? findsOneWidget : findsNothing);
      expect(find.byKey(cardKey), findsOneWidget);
    });
  }

  testWidgets('sans réseau : demande gardée, reçu consultable, puis confirmation', (
    WidgetTester tester,
  ) async {
    await open(tester);
    await closeReceipt(tester);
    receipts.answer = () => const ReceiptFailed(ReceiptFailure.offline);
    sms.answer = const ReceiptSmsKept('k-1', ReceiptSmsWait.offline);
    await openReceipt(tester);
    await ask(tester);

    expect(find.text(fr.receiptSmsKeptOffline), findsOneWidget);
    expect(find.byKey(smsKey), findsNothing);
    expect(find.byKey(cardKey), findsOneWidget);

    sms.results.add((idempotencyKey: 'k-1', result: const ReceiptSmsSent(null)));
    await pumpFrames(tester);
    expect(find.text(fr.receiptSmsSentNoNumber), findsOneWidget);
    expect(find.byKey(smsKeptKey), findsNothing);
  });

  testWidgets('demande gardée retrouvée à l\'ouverture, puis limite : bouton de nouveau là', (
    WidgetTester tester,
  ) async {
    sms.stored = const ReceiptSmsKept('k-1', ReceiptSmsWait.pending);
    await open(tester);

    expect(find.text(fr.receiptSmsKeptPending), findsOneWidget);
    expect(find.byKey(smsKey), findsNothing);

    sms.results.add((
      idempotencyKey: 'k-1',
      result: const ReceiptSmsRefused(ReceiptSmsFailure.limited),
    ));
    await pumpFrames(tester);
    expect(find.text(fr.receiptSmsLimited), findsOneWidget);
    expect(find.byKey(smsKeptKey), findsNothing);
    expect(sms.sent, isEmpty);

    await ask(tester);
    expect(sms.sent, hasLength(1));
  });

  testWidgets('demande gardée disparue sans résultat : bouton de nouveau là', (
    WidgetTester tester,
  ) async {
    sms.stored = const ReceiptSmsKept('k-1', ReceiptSmsWait.offline);
    await open(tester);
    expect(find.byKey(smsKey), findsNothing);

    sms.kept.add(null);
    await pumpFrames(tester);
    expect(find.byKey(smsKeptKey), findsNothing);
    expect(find.byKey(smsKey), findsOneWidget);

    await ask(tester);
    expect(sms.sent, <String>[rideId]);
  });

  testWidgets('sortie de la file vue avant le résultat : le résultat est appliqué', (
    WidgetTester tester,
  ) async {
    sms.stored = const ReceiptSmsKept('k-1', ReceiptSmsWait.pending);
    await open(tester);

    sms.kept.add(null);
    await pumpFrames(tester);
    sms.results.add((idempotencyKey: 'k-1', result: const ReceiptSmsSent(null)));
    await pumpFrames(tester);

    expect(find.text(fr.receiptSmsSentNoNumber), findsOneWidget);
    expect(find.byKey(smsKey), findsNothing);
  });

  testWidgets('résultat arrivé avant la demande retrouvée : appliqué, pas de seconde demande', (
    WidgetTester tester,
  ) async {
    sms
      ..stored = const ReceiptSmsKept('k-1', ReceiptSmsWait.pending)
      ..watchGate = Completer<void>();
    await open(tester);
    sms.results.add((idempotencyKey: 'k-1', result: const ReceiptSmsSent(null)));
    await pumpFrames(tester);
    sms.watchGate!.complete();
    await pumpFrames(tester);

    expect(find.text(fr.receiptSmsSentNoNumber), findsOneWidget);
    expect(find.byKey(smsKey), findsNothing);
    expect(sms.sent, isEmpty);
  });

  testWidgets('résultat arrivé avant le retour de l\'envoi : il n\'est pas perdu', (
    WidgetTester tester,
  ) async {
    sms
      ..gate = Completer<void>()
      ..answer = const ReceiptSmsKept('k-1', ReceiptSmsWait.offline);
    await open(tester);
    await ask(tester);
    sms.results.add((idempotencyKey: 'k-1', result: const ReceiptSmsSent(null)));
    await pumpFrames(tester);
    sms.gate!.complete();
    await pumpFrames(tester);

    expect(find.text(fr.receiptSmsSentNoNumber), findsOneWidget);
  });

  testWidgets('demande acceptée : reçu rouvert, toujours « envoyée », sans bouton', (
    WidgetTester tester,
  ) async {
    await open(tester);
    await ask(tester);
    await closeReceipt(tester);
    await openReceipt(tester);

    expect(find.text(fr.receiptSmsSent('+221 77 *** ** 67')), findsOneWidget);
    expect(find.byKey(smsKey), findsNothing);
    expect(sms.sent, hasLength(1));
  });

  testWidgets('fin de session : la confirmation est oubliée', (WidgetTester tester) async {
    final ProviderContainer container = await open(tester);
    await ask(tester);
    await closeReceipt(tester);
    container.read(receiptSmsProvider.notifier).endSession(accountDisabled: false);
    await openReceipt(tester);

    expect(find.byKey(smsKey), findsOneWidget);
  });

  testWidgets('compte désactivé pendant la demande : refus dit, rien de « gardé »', (
    WidgetTester tester,
  ) async {
    sms
      ..gate = Completer<void>()
      ..answer = const ReceiptSmsKept('k-1', ReceiptSmsWait.pending);
    final ProviderContainer container = await open(tester);
    container.listen<void>(receiptSessionGuardProvider, (_, _) {});
    await ask(tester);

    await container
        .read(sessionControllerProvider.notifier)
        .endBecause(SessionEndReason.accountDisabled);
    await pumpFrames(tester);
    sms.gate!.complete();
    await pumpFrames(tester);

    expect(find.text(fr.receiptSmsForbidden), findsOneWidget);
    expect(find.text(fr.receiptSmsKeptPending), findsNothing);
  });

  testWidgets('texte à 200 % : rien ne déborde, le message reste lisible', (
    WidgetTester tester,
  ) async {
    sms.answer = const ReceiptSmsRefused(ReceiptSmsFailure.limited);
    await open(tester, textScale: 2);
    await ask(tester);

    expect(tester.takeException(), isNull);
    expect(find.text(fr.receiptSmsLimited), findsOneWidget);
    expect(fitsInFrame(tester, find.byKey(receiptBackKey)), isTrue);
  });
}
