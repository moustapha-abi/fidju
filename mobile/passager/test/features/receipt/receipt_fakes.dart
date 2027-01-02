import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';
import 'package:passager/features/receipt/receipt_gateway.dart';
import 'package:passager/features/receipt/receipt_models.dart';
import 'package:passager/features/receipt/receipt_sms_sender.dart';

import '../rating/rate_fakes.dart';

export '../rating/rate_fakes.dart';

/// Faux accès au cœur : le test décide de chaque réponse.
class FakeReceiptGateway implements ReceiptGateway {
  /// Réponse de [fetch] ; par défaut, le reçu Wave d'exemple.
  ReceiptResult Function()? answer;

  /// Si posé, [fetch] attend ce signal : l'état « chargement » est visible.
  Completer<void>? gate;

  /// Courses demandées.
  final List<String> asked = <String>[];

  @override
  Future<ReceiptResult> fetch(String rideId) async {
    asked.add(rideId);
    // La réponse est figée au départ de la demande.
    final ReceiptResult result = answer?.call() ?? ReceiptLoaded(sampleReceipt());
    final Completer<void>? held = gate;
    if (held != null) await held.future;
    return result;
  }
}

/// Faux envoi du reçu par SMS : le test décide de chaque réponse et pilote la file.
class FakeReceiptSmsSender implements ReceiptSmsSender {
  /// Réponse de [send] ; par défaut, `202`.
  ReceiptSmsResult answer = const ReceiptSmsSent('+221 77 *** ** 67');

  /// Si posé, [send] attend ce signal : l'envoi en cours est visible.
  Completer<void>? gate;

  /// Courses pour lesquelles [send] a été appelé.
  final List<String> sent = <String>[];

  /// Demande déjà gardée, rendue à l'abonnement de [watch].
  ReceiptSmsKept? stored;

  /// Si posé, le premier événement de [watch] attend ce signal.
  Completer<void>? watchGate;

  final StreamController<ReceiptSmsKept?> kept = StreamController<ReceiptSmsKept?>.broadcast();
  final StreamController<ReceiptSmsOutcome> results =
      StreamController<ReceiptSmsOutcome>.broadcast();

  @override
  Future<ReceiptSmsResult> send(String rideId) async {
    sent.add(rideId);
    final ReceiptSmsResult result = answer;
    final Completer<void>? held = gate;
    if (held != null) await held.future;
    return result;
  }

  @override
  Stream<ReceiptSmsKept?> watch(String rideId) async* {
    final ReceiptSmsKept? first = stored;
    final Completer<void>? held = watchGate;
    if (held != null) await held.future;
    yield first;
    yield* kept.stream;
  }

  @override
  Stream<ReceiptSmsOutcome> get outcomes => results.stream;
}

/// Corps de `getRideReceipt`, tout fictif.
Map<String, Object?> receiptJson({
  String id = rideId,
  String method = 'WAVE',
  int price = 500,
  int discount = 0,
  int paid = 500,
  String? promoCode,
  String? reference = 'TEST-WAVE-000123',
  String? pickup = 'Marché Saint-Maur',
  String? dropoff = 'Gare routière',
  String paidAt = '2026-12-28T10:42:00Z',
  List<Map<String, Object?>> refunds = const <Map<String, Object?>>[],
}) => <String, Object?>{
  'receiptNumber': 'R-DEMO-1024',
  'rideId': id,
  'issuedAt': paidAt,
  'paidAt': paidAt,
  'pickupLabel': pickup,
  'dropoffLabel': dropoff,
  'announcedPriceXof': price,
  'promoCode': promoCode,
  'discountXof': discount,
  'amountPaidXof': paid,
  'refunds': refunds,
  'currency': 'XOF',
  'paymentMethod': method,
  'providerReference': reference,
};

Receipt sampleReceipt({
  String method = 'WAVE',
  int discount = 0,
  int paid = 500,
  String? promoCode,
  String? reference = 'TEST-WAVE-000123',
  String? pickup = 'Marché Saint-Maur',
  String? dropoff = 'Gare routière',
  String paidAt = '2026-12-28T10:42:00Z',
  List<Map<String, Object?>> refunds = const <Map<String, Object?>>[],
}) => Receipt.fromJson(
  receiptJson(
    method: method,
    discount: discount,
    paid: paid,
    promoCode: promoCode,
    reference: reference,
    pickup: pickup,
    dropoff: dropoff,
    paidAt: paidAt,
    refunds: refunds,
  ),
);

const Key openKey = ValueKey<String>('receipt-open');
const Key retryKey = ValueKey<String>('receipt-retry');
const Key receiptBackKey = ValueKey<String>('receipt-back');
const Key cardKey = ValueKey<String>('receipt-card');
const Key smsKey = ValueKey<String>('receipt-sms-send');
const Key smsKeptKey = ValueKey<String>('receipt-sms-kept');

/// La ligne [id] du reçu.
Finder line(String id) => find.byKey(ValueKey<String>('receipt-line-$id'));

/// Textes de la ligne [id] : libellé puis valeur.
List<String> lineTexts(WidgetTester tester, String id) => tester
    .widgetList<Text>(find.descendant(of: line(id), matching: find.byType(Text)))
    .map((Text t) => t.data!)
    .toList();

/// Écran « Course payée » avec le faux accès au reçu.
Future<ProviderContainer> pumpPaid(
  WidgetTester tester, {
  required FakeReceiptGateway receipts,
  FakeReceiptSmsSender? sms,
  double textScale = 1,
}) => pumpRate(
  tester,
  gateway: FakeRateGateway(),
  textScale: textScale,
  overrides: <Override>[
    receiptGatewayProvider.overrideWithValue(receipts),
    receiptSmsSenderProvider.overrideWithValue(sms ?? FakeReceiptSmsSender()),
  ],
);

/// Touche « Voir mon reçu » et laisse la page s'ouvrir.
Future<void> openReceipt(WidgetTester tester) async {
  await tester.ensureVisible(find.byKey(openKey));
  await tester.pump();
  await tester.tap(find.byKey(openKey));
  await pumpFrames(tester);
  await tester.pump(const Duration(milliseconds: 500));
}

/// Ferme le reçu.
Future<void> closeReceipt(WidgetTester tester) async {
  await tester.tap(find.byKey(receiptBackKey));
  await pumpFrames(tester);
  await tester.pump(const Duration(milliseconds: 500));
}
