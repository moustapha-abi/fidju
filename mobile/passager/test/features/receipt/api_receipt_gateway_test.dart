import 'dart:convert';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';
import 'package:passager/features/receipt/receipt_gateway.dart';
import 'package:passager/features/receipt/receipt_models.dart';

import 'receipt_fakes.dart';

void main() {
  final List<http.Request> requests = <http.Request>[];

  ApiReceiptGateway gateway(Future<http.Response> Function(http.Request) answer) {
    requests.clear();
    return ApiReceiptGateway(
      ApiClient(
        config: ApiConfig(baseUrl: Uri.parse('https://api.example.test')),
        httpClient: MockClient((http.Request request) {
          requests.add(request);
          return answer(request);
        }),
      ),
    );
  }

  http.Response json(Object body, [int status = 200]) => http.Response.bytes(
    utf8.encode(jsonEncode(body)),
    status,
    headers: <String, String>{'content-type': 'application/json'},
  );

  test('GET /api/v1/rides/{rideId}/receipt, sans clé d\'idempotence', () async {
    final ReceiptResult result = await gateway((_) async => json(receiptJson())).fetch(rideId);

    expect(requests.single.method, 'GET');
    expect(requests.single.url.path, '/api/v1/rides/$rideId/receipt');
    expect(requests.single.headers.keys.map((String k) => k.toLowerCase()), isNot(contains('idempotency-key')));
    final Receipt receipt = (result as ReceiptLoaded).receipt;
    expect(receipt.receiptNumber, 'R-DEMO-1024');
    expect(receipt.paidAt, DateTime.utc(2026, 12, 28, 10, 42));
    expect(receipt.providerReference, 'TEST-WAVE-000123');
    expect(receipt.amountPaidXof, 500);
  });

  test('refus et pannes rangés, sans lever', () async {
    for (final (int status, String code, ReceiptFailure failure) in <(int, String, ReceiptFailure)>[
      (401, 'UNAUTHENTICATED', ReceiptFailure.session),
      (403, 'FORBIDDEN', ReceiptFailure.forbidden),
      (404, 'RESOURCE_NOT_FOUND', ReceiptFailure.notFound),
      (409, 'RIDE_NOT_PAID', ReceiptFailure.notPaid),
      (429, 'RATE_LIMITED', ReceiptFailure.unavailable),
      (500, 'INTERNAL_ERROR', ReceiptFailure.unavailable),
    ]) {
      final ReceiptResult result = await gateway(
        (_) async => json(<String, Object>{'status': status, 'code': code}, status),
      ).fetch(rideId);
      expect((result as ReceiptFailed).failure, failure, reason: '$status $code');
    }
  });

  test('serveur injoignable : hors réseau', () async {
    final ReceiptResult result = await gateway(
      (_) async => throw http.ClientException('coupure'),
    ).fetch(rideId);
    expect((result as ReceiptFailed).failure, ReceiptFailure.offline);
  });

  test('réponse hors contrat ou autre course : indisponible', () async {
    for (final Object body in <Object>[
      <String, Object>{},
      receiptJson()..['amountPaidXof'] = 500.5,
      receiptJson()..['currency'] = 'EUR',
      receiptJson()..remove('refunds'),
      receiptJson()..['paidAt'] = '2026-12-28T10:42:00',
      receiptJson(method: 'AUTRE'),
      receiptJson(id: 'autre-course'),
    ]) {
      final ReceiptResult result = await gateway((_) async => json(body)).fetch(rideId);
      expect((result as ReceiptFailed).failure, ReceiptFailure.unavailable);
    }
  });

  test('montant dû : prix moins réduction, affiché pour un écart en espèces seulement', () {
    expect(sampleReceipt(method: 'CASH', discount: 100, paid: 400).showsAmountDue, isFalse);
    expect(sampleReceipt(method: 'CASH', discount: 100, paid: 300).showsAmountDue, isTrue);
    expect(sampleReceipt(method: 'CASH', paid: 600).showsAmountDue, isTrue);
    expect(sampleReceipt(paid: 300).showsAmountDue, isFalse);
    expect(sampleReceipt(method: 'CASH', discount: 100, paid: 300).amountDueXof, 400);
  });

  test('course anonymisée : ni départ ni arrivée, sans erreur', () {
    final Receipt receipt = sampleReceipt(pickup: null, dropoff: null);
    expect(receipt.pickupLabel, isNull);
    expect(receipt.dropoffLabel, isNull);
  });
}
