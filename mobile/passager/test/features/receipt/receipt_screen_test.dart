import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:passager/features/receipt/receipt_gateway.dart';
import 'package:passager/features/receipt/receipt_models.dart';
import 'package:passager/l10n/generated/app_localizations.dart';

import 'receipt_fakes.dart';

void main() {
  final AppLocalizations fr = frTexts();
  late FakeReceiptGateway receipts;

  setUpAll(DakarTime.ensureInitialized);
  setUp(() => receipts = FakeReceiptGateway());

  Future<void> open(WidgetTester tester, {double textScale = 1}) async {
    await pumpPaid(tester, receipts: receipts, textScale: textScale);
    await openReceipt(tester);
  }

  FidjuButtonVariant variantOf(WidgetTester tester, Key key) =>
      tester.widget<FidjuButton>(find.byKey(key)).variant;

  void show(Receipt receipt) => receipts.answer = () => ReceiptLoaded(receipt);

  testWidgets('« Voir mon reçu » est une zone d\'au moins 48 dp, sans appel avant le toucher', (
    WidgetTester tester,
  ) async {
    await pumpPaid(tester, receipts: receipts);

    final Size size = tester.getSize(
      find.descendant(of: find.byKey(openKey), matching: find.byType(TextButton)),
    );
    expect(size.height, greaterThanOrEqualTo(48));
    expect(receipts.asked, isEmpty);
  });

  testWidgets('paiement Wave : toutes les lignes, heure de Dakar, référence', (
    WidgetTester tester,
  ) async {
    await open(tester);

    expect(receipts.asked, <String>[rideId]);
    expect(lineTexts(tester, 'date'), <String>[fr.receiptDate, '28/12/2026\u00a0·\u00a010:42']);
    expect(lineTexts(tester, 'pickup'), <String>[fr.receiptPickup, 'Marché Saint-Maur']);
    expect(lineTexts(tester, 'dropoff'), <String>[fr.receiptDropoff, 'Gare routière']);
    expect(lineTexts(tester, 'price'), <String>[fr.receiptAnnouncedPrice, fr.priceAmount('500')]);
    expect(lineTexts(tester, 'paid'), <String>[fr.receiptAmountPaid, fr.priceAmount('500')]);
    expect(lineTexts(tester, 'method'), <String>[fr.receiptMethod, fr.pricePaymentWave]);
    expect(lineTexts(tester, 'reference'), <String>[fr.receiptReference, 'TEST-WAVE-000123']);
    expect(line('discount'), findsNothing);
    expect(line('due'), findsNothing);
    expect(line('refund-0'), findsNothing);
  });

  testWidgets('réduction et écart en espèces : « Montant dû », sans référence ni solde', (
    WidgetTester tester,
  ) async {
    show(sampleReceipt(method: 'CASH', discount: 100, promoCode: 'DEMO', paid: 300, reference: null));
    await open(tester);

    expect(lineTexts(tester, 'discount'), <String>['Réduction (DEMO)', fr.receiptDiscountValue(fr.priceAmount('100'))]);
    expect(lineTexts(tester, 'due'), <String>[fr.receiptAmountDue, fr.priceAmount('400')]);
    expect(lineTexts(tester, 'paid'), <String>[fr.receiptAmountPaid, fr.priceAmount('300')]);
    expect(line('reference'), findsNothing);
    for (final String word in <String>['reste', 'solde', 'à régler', 'à payer']) {
      expect(find.textContaining(word), findsNothing, reason: word);
    }
  });

  testWidgets('Wave sans référence (QR fixe) : aucune ligne « Référence »', (
    WidgetTester tester,
  ) async {
    show(sampleReceipt(reference: null));
    await open(tester);

    expect(line('method'), findsOneWidget);
    expect(line('reference'), findsNothing);
  });

  testWidgets('course remboursée : date et montant', (WidgetTester tester) async {
    show(
      sampleReceipt(
        refunds: <Map<String, Object?>>[
          <String, Object?>{'amountXof': 500, 'refundedAt': '2026-12-29T09:00:00Z'},
        ],
      ),
    );
    await open(tester);

    expect(lineTexts(tester, 'refund-0'), <String>['Remboursé le 29/12/2026', fr.priceAmount('500')]);
  });

  testWidgets('course anonymisée : ni départ ni arrivée, sans erreur', (
    WidgetTester tester,
  ) async {
    show(sampleReceipt(pickup: null, dropoff: null));
    await open(tester);

    expect(tester.takeException(), isNull);
    expect(find.byKey(cardKey), findsOneWidget);
    expect(line('pickup'), findsNothing);
    expect(line('dropoff'), findsNothing);
  });

  testWidgets('chargement', (WidgetTester tester) async {
    receipts.gate = Completer<void>();
    await open(tester);

    expect(find.text(fr.receiptLoading), findsOneWidget);
    expect(find.byKey(cardKey), findsNothing);
    receipts.gate!.complete();
    await pumpFrames(tester);
    expect(find.byKey(cardKey), findsOneWidget);
  });

  testWidgets('sans réseau au premier chargement, puis « Réessayer »', (WidgetTester tester) async {
    receipts.answer = () => const ReceiptFailed(ReceiptFailure.offline);
    await open(tester);

    expect(find.text(fr.receiptOffline), findsOneWidget);
    expect(find.byKey(cardKey), findsNothing);
    expect(variantOf(tester, retryKey), FidjuButtonVariant.primary);
    expect(variantOf(tester, receiptBackKey), FidjuButtonVariant.secondary);

    receipts.answer = null;
    await tapKey(tester, retryKey);
    expect(find.byKey(cardKey), findsOneWidget);
    expect(find.byKey(retryKey), findsNothing);
    expect(variantOf(tester, receiptBackKey), FidjuButtonVariant.primary);
  });

  testWidgets('reçu déjà chargé : consultable sans réseau après réouverture', (
    WidgetTester tester,
  ) async {
    await open(tester);
    await closeReceipt(tester);
    receipts.answer = () => const ReceiptFailed(ReceiptFailure.offline);
    await openReceipt(tester);

    expect(find.text(fr.receiptOfflineKept), findsOneWidget);
    expect(find.byKey(cardKey), findsOneWidget);
    expect(fitsInFrame(tester, find.byKey(retryKey)), isTrue);
    expect(variantOf(tester, retryKey), FidjuButtonVariant.primary);
    expect(variantOf(tester, receiptBackKey), FidjuButtonVariant.secondary);
  });

  testWidgets('erreur serveur : message et « Réessayer »', (WidgetTester tester) async {
    receipts.answer = () => const ReceiptFailed(ReceiptFailure.unavailable);
    await open(tester);

    expect(find.text(fr.receiptUnavailable), findsOneWidget);
    expect(variantOf(tester, retryKey), FidjuButtonVariant.primary);
    expect(variantOf(tester, receiptBackKey), FidjuButtonVariant.secondary);
  });

  testWidgets('refus : message, sans « Réessayer »', (WidgetTester tester) async {
    receipts.answer = () => const ReceiptFailed(ReceiptFailure.notFound);
    await open(tester);

    expect(find.text(fr.receiptNotFound), findsOneWidget);
    expect(find.byKey(retryKey), findsNothing);
  });

  testWidgets('« Retour » revient à « Course payée », la note choisie conservée', (
    WidgetTester tester,
  ) async {
    await pumpPaid(tester, receipts: receipts);
    await pickStars(tester, 4);
    await openReceipt(tester);
    await closeReceipt(tester);

    expect(textOf(tester, valueKey), '4 étoiles sur 5');
  });

  testWidgets('texte à 200 % : rien ne déborde, « Retour » reste visible', (
    WidgetTester tester,
  ) async {
    await open(tester, textScale: 2);

    expect(tester.takeException(), isNull);
    expect(fitsInFrame(tester, find.byKey(receiptBackKey)), isTrue);
  });
}
