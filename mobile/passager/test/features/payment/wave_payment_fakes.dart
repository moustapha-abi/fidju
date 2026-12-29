import 'dart:async';

import 'package:passager/features/payment/wave_payment_gateway.dart';
import 'package:passager/features/payment/wave_payment_models.dart';

import '../ride/order/support.dart' show rideId;

/// Adresse de paiement fictive.
const String fakeCheckoutUrl = 'https://pay.test/c/demo';

/// Corps d'un `Payment` du contrat, tout fictif.
Map<String, Object?> paymentJson({
  String id = 'payment-demo-1',
  String ride = rideId,
  String status = 'PENDING',
  String method = 'WAVE',
  String? channel = 'ONLINE_CHECKOUT',
  int amount = 500,
  String? url = fakeCheckoutUrl,
  String? expiresAt,
}) => <String, Object?>{
  'id': id,
  'rideId': ride,
  'method': method,
  'channel': channel,
  'status': status,
  'revision': 1,
  'amountXof': amount,
  'refundedAmountXof': 0,
  'checkoutUrl': status == 'PENDING' ? url : null,
  'createdAt': '2026-12-28T10:42:00Z',
  'expiresAt': expiresAt,
};

RidePayment payment({
  String status = 'PENDING',
  String method = 'WAVE',
  String? channel = 'ONLINE_CHECKOUT',
  int amount = 500,
  String? url = fakeCheckoutUrl,
  String id = 'payment-demo-1',
  String? expiresAt,
}) => RidePayment.fromJson(
  paymentJson(
    id: id,
    status: status,
    method: method,
    channel: channel,
    amount: amount,
    url: url,
    expiresAt: expiresAt,
  ),
);

/// Faux cœur du paiement : le test décide de chaque réponse.
class FakeWavePaymentGateway implements WavePaymentGateway {
  /// Réponse de [list] ; par défaut, aucun paiement.
  PaymentsResult listAnswer = const PaymentsLoaded(<RidePayment>[]);

  /// Réponses successives de [initiate] ; la dernière se répète.
  final List<CheckoutResult> checkoutAnswers = <CheckoutResult>[];

  CashChoiceResult cashAnswer = const CashUnconfirmed();

  /// Si posés, l'appel attend ce signal.
  Completer<void>? listGate;
  Completer<void>? checkoutGate;

  final List<String> listed = <String>[];

  /// Clés d'idempotence des demandes de paiement, dans l'ordre.
  final List<String> checkoutKeys = <String>[];
  final List<String> cashKeys = <String>[];

  @override
  Future<PaymentsResult> list(String rideId) async {
    listed.add(rideId);
    final PaymentsResult result = listAnswer;
    final Completer<void>? held = listGate;
    if (held != null) await held.future;
    return result;
  }

  @override
  Future<CheckoutResult> initiate(String rideId, {required String idempotencyKey}) async {
    checkoutKeys.add(idempotencyKey);
    final CheckoutResult result = checkoutAnswers.isEmpty
        ? CheckoutCreated(payment())
        : checkoutAnswers.length > 1
        ? checkoutAnswers.removeAt(0)
        : checkoutAnswers.first;
    final Completer<void>? held = checkoutGate;
    if (held != null) await held.future;
    return result;
  }

  @override
  Future<CashChoiceResult> chooseCash(String rideId, {required String idempotencyKey}) async {
    cashKeys.add(idempotencyKey);
    return cashAnswer;
  }
}
