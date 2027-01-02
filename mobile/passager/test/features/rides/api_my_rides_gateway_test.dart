import 'dart:convert';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';
import 'package:passager/features/rides/my_rides_gateway.dart';

import 'my_rides_fakes.dart';

void main() {
  final List<http.Request> requests = <http.Request>[];

  ApiMyRidesGateway gateway(Future<http.Response> Function(http.Request) answer) {
    requests.clear();
    return ApiMyRidesGateway(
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

  test('GET /api/v1/rides, puis avec le curseur ; une course illisible est ignorée', () async {
    final ApiMyRidesGateway api = gateway(
      (_) async => json(<String, Object?>{
        'items': <Object>[myRideJson(), <String, Object>{'id': 'x'}],
        'nextCursor': 'c1',
      }),
    );

    final MyRidesPage page = await api.fetch() as MyRidesPage;
    await api.fetch(cursor: 'c1');

    expect(requests.first.method, 'GET');
    expect(requests.first.url.path, '/api/v1/rides');
    expect(requests.first.url.queryParameters, isEmpty);
    expect(requests.last.url.queryParameters, <String, String>{'cursor': 'c1'});
    expect(page.rides.single.id, 'r-1');
    expect(page.nextCursor, 'c1');
  });

  test('refus et pannes rangés, sans lever', () async {
    for (final (int status, MyRidesFailure failure) in <(int, MyRidesFailure)>[
      (401, MyRidesFailure.session),
      (403, MyRidesFailure.forbidden),
      (429, MyRidesFailure.unavailable),
      (500, MyRidesFailure.unavailable),
    ]) {
      final MyRidesResult result = await gateway(
        (_) async => json(<String, Object>{'status': status, 'code': 'X'}, status),
      ).fetch();
      expect((result as MyRidesFailed).failure, failure, reason: '$status');
    }

    final MyRidesResult invalid = await gateway((_) async => json(<String, Object>{})).fetch();
    expect((invalid as MyRidesFailed).failure, MyRidesFailure.unavailable);

    final MyRidesResult offline = await gateway(
      (_) async => throw http.ClientException('coupure'),
    ).fetch();
    expect((offline as MyRidesFailed).failure, MyRidesFailure.offline);
  });
}
