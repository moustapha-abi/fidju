import 'dart:convert';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';
import 'package:passager/features/account/account_gateway.dart';
import 'package:passager/features/account/account_screen.dart';

void main() {
  final List<http.Request> requests = <http.Request>[];
  const String key = '3f1c2b9e-6a4d-4c1e-9d8a-0b7e5f2a1c34';

  ApiAccountGateway gateway(Future<http.Response> Function(http.Request) answer) {
    requests.clear();
    return ApiAccountGateway(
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

  Map<String, Object?> ack(String? due) => <String, Object?>{
    'deletionRequestId': key,
    'status': 'ACCOUNT_DISABLED',
    'requestedAt': '2026-12-28T10:15:00Z',
    'erasureDueAt': due,
  };

  test('POST /api/v1/me/deletion-request : clé d\'idempotence, aucun corps', () async {
    final DeletionResult result = await gateway(
      (_) async => json(ack(null), 202),
    ).requestDeletion(idempotencyKey: key);

    expect(requests.single.method, 'POST');
    expect(requests.single.url.path, '/api/v1/me/deletion-request');
    expect(requests.single.headers['Idempotency-Key'], key);
    expect(requests.single.body, isEmpty);
    expect((result as DeletionAccepted).delayDays, isNull);
  });

  test('le délai vient de l\'échéance rendue', () async {
    final DeletionResult result = await gateway(
      (_) async => json(ack('2027-01-27T10:15:00Z'), 202),
    ).requestDeletion(idempotencyKey: key);

    expect((result as DeletionAccepted).delayDays, 30);
  });

  Future<DeletionResult> problem(int status, String code) => gateway(
    (_) async => json(<String, Object>{'status': status, 'code': code}, status),
  ).requestDeletion(idempotencyKey: key);

  test('refus de course', () async {
    expect(
      ((await problem(409, 'ACCOUNT_DELETION_RIDE_IN_PROGRESS')) as DeletionRefusedForRide).unpaid,
      isFalse,
    );
    expect(
      ((await problem(409, 'ACCOUNT_DELETION_RIDE_UNPAID')) as DeletionRefusedForRide).unpaid,
      isTrue,
    );
  });

  test('autres réponses : déjà demandée, non confirmée ou rien d\'enregistré', () async {
    expect(await problem(409, 'ACCOUNT_DELETION_IN_PROGRESS'), isA<DeletionAlreadyRequested>());
    expect(await problem(403, 'ACCOUNT_DISABLED'), isA<DeletionAlreadyRequested>());
    expect(await problem(409, 'IDEMPOTENCY_REQUEST_IN_PROGRESS'), isA<DeletionUnconfirmed>());
    expect(await problem(408, 'TIMEOUT'), isA<DeletionUnconfirmed>());
    for (final (int status, String code, bool kept) in <(int, String, bool)>[
      (500, 'INTERNAL_ERROR', true),
      (503, 'UNAVAILABLE', true),
      (429, 'RATE_LIMITED', true),
      (401, 'UNAUTHENTICATED', false),
      (403, 'FORBIDDEN', false),
      (422, 'IDEMPOTENCY_KEY_REUSED', false),
    ]) {
      expect(((await problem(status, code)) as DeletionFailed).keyKept, kept, reason: '$status');
    }
  });

  test('coupure ou succès hors 202 : non confirmée', () async {
    expect(
      await gateway(
        (_) async => throw http.ClientException('coupure'),
      ).requestDeletion(idempotencyKey: key),
      isA<DeletionUnconfirmed>(),
    );
    expect(
      await gateway((_) async => json(ack(null))).requestDeletion(idempotencyKey: key),
      isA<DeletionUnconfirmed>(),
    );
  });

  test('durées : lues, nulles ou illisibles, sans rien inventer', () async {
    final DeletionTerms set = await gateway(
      (_) async => json(<String, Object?>{
        'processingDelayDays': 30,
        'accountingRecordsRetentionMonths': 120,
      }),
    ).terms();
    expect(requests.single.method, 'GET');
    expect(requests.single.url.path, '/api/v1/me/deletion-terms');
    expect(set.processingDelayDays, 30);
    expect(set.retentionMonths, 120);

    for (final Future<http.Response> Function(http.Request) answer
        in <Future<http.Response> Function(http.Request)>[
          (_) async => json(<String, Object?>{
            'processingDelayDays': null,
            'accountingRecordsRetentionMonths': null,
          }),
          (_) async => json(<String, Object?>{}, 500),
          (_) async => throw http.ClientException('coupure'),
        ]) {
      expect((await gateway(answer).terms()).isEmpty, isTrue);
    }
  });

  test('numéro du compte', () async {
    expect(
      await gateway((_) async => json(<String, Object>{'phoneNumber': '+221770000012'}))
          .phoneNumber(),
      '+221770000012',
    );
    expect(requests.single.url.path, '/api/v1/me');
    expect(
      formatAccountNumber('+221770000012'),
      '+221\u00a077\u00a0000\u00a000\u00a012',
    );
  });
}
