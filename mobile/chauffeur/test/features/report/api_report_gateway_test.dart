import 'dart:io';

import 'package:chauffeur/features/report/report_gateway.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_test/flutter_test.dart';

import 'report_fakes.dart';

/// Faux transport : enregistre l'appel et rend ce que le test a posé.
class FakeReportTransport implements ReportTransport {
  final List<({String path, Object body, String key})> posts =
      <({String path, Object body, String key})>[];
  ApiResponse response = const ApiResponse(status: 201, headers: <String, String>{});
  Object? error;

  @override
  Future<ApiResponse> post(
    String path, {
    required Object body,
    required String idempotencyKey,
  }) async {
    posts.add((path: path, body: body, key: idempotencyKey));
    if (error != null) throw error!;
    return response;
  }
}

void main() {
  late FakeReportTransport transport;
  late ApiReportGateway gateway;
  final String key = IdempotencyKey.generate();

  setUp(() {
    transport = FakeReportTransport();
    gateway = ApiReportGateway(transport);
  });

  Future<ReportResult> report() =>
      gateway.report(demoRideId, description: demoReportText, idempotencyKey: key);

  group('conformité au contrat (docs/api/openapi.yaml)', () {
    final String contract = File('../../docs/api/openapi.yaml').readAsStringSync();

    /// Bloc d'indentation fixe qui commence à [header] (jusqu'à la ligne suivante de même
    /// indentation ou moins).
    String block(String header, {required int indent}) {
      final List<String> lines = contract.split('\n');
      final int start = lines.indexWhere((String line) => line == '${' ' * indent}$header');
      expect(start, greaterThanOrEqualTo(0), reason: 'bloc « $header » absent du contrat');
      final List<String> body = <String>[];
      for (final String line in lines.skip(start + 1)) {
        final int lead = line.length - line.trimLeft().length;
        if (line.trim().isNotEmpty && lead <= indent) break;
        body.add(line);
      }
      return body.join('\n');
    }

    test('opération déclarée : POST /api/v1/safety/reports, reportRideIssue', () {
      expect(ApiOperation.reportRideIssue.operationId, 'reportRideIssue');
      expect(ApiOperation.reportRideIssue.method, 'POST');
      expect(ApiOperation.reportRideIssue.path, '/api/v1/safety/reports');
      expect(ApiOperation.declared, contains(ApiOperation.reportRideIssue));
      expect(ApiReportGateway.path, '/api/v1/safety/reports');

      final String path = block('/api/v1/safety/reports:', indent: 2);
      expect(path, contains('    post:'));
      expect(path, contains('operationId: reportRideIssue'));
      expect(path, contains('x-roles: [PASSENGER, DRIVER]'));
      expect(path, contains('IdempotencyKeyRequired'), reason: 'la clé est obligatoire');
      for (final String status in <String>["'201'", "'400'", "'401'", "'403'", "'404'", "'409'"]) {
        expect(path, contains('        $status:'), reason: 'réponse $status au contrat');
      }
    });

    test('corps ReportCreate : rideId et description obligatoires, 1 à 2 000 caractères', () {
      final String schema = block('ReportCreate:', indent: 4);
      expect(schema, contains('required: [rideId, description]'));
      expect(schema, contains('format: uuid'));
      expect(schema, contains('minLength: 1'));
      expect(schema, contains('maxLength: 2000'));
      expect(reportTextMaxLength, 2000);
    });

    test('le corps envoyé ne porte que les champs du contrat', () async {
      await report();

      final Map<String, Object> body = transport.posts.single.body as Map<String, Object>;
      expect(body.keys.toSet(), <String>{'rideId', 'description'});
    });
  });

  test('le corps porte la course et le texte ; la clé d\'idempotence est jointe telle quelle', () async {
    await report();

    expect(transport.posts, hasLength(1));
    expect(transport.posts.single.path, '/api/v1/safety/reports');
    expect(transport.posts.single.body, <String, Object>{
      'rideId': demoRideId,
      'description': demoReportText,
    });
    expect(transport.posts.single.key, key);
  });

  test('201 : signalement enregistré', () async {
    expect(await report(), isA<ReportSaved>());
  });

  test('un succès autre que 201 n\'est pas « enregistré » : rien n\'est affirmé, même clé au renvoi', () async {
    for (final int status in <int>[200, 202, 204]) {
      transport.response = ApiResponse(status: status, headers: const <String, String>{});

      final ReportResult result = await report();

      expect(result, isA<ReportRetry>(), reason: 'statut $status');
      expect((result as ReportRetry).failure, ReportFailure.unexpected);
      expect(result.offline, isFalse);
    }
  });

  test('409 RIDE_NOT_FINISHED : « Signalement impossible », avec la trace', () async {
    transport.error = const ApiProblem(status: 409, code: 'RIDE_NOT_FINISHED', traceId: 'T-9');

    final ReportResult result = await report();

    expect(result, isA<ReportDeclined>());
    expect((result as ReportDeclined).decline, ReportDecline.notReportable);
    expect(result.traceId, 'T-9');
  });

  test('un autre 409 n\'est pas « course non signalable » : refus définitif', () async {
    transport.error = const ApiProblem(status: 409, code: 'RIDE_NOT_ACTIVE');

    final ReportResult result = await report();

    expect(result, isA<ReportRefused>());
    expect((result as ReportRefused).failure, ReportFailure.refused);
  });

  test('403 et 404 : refus rendus en gabarit « formulaire », avec la trace', () async {
    transport.error = const ApiProblem(status: 403, code: 'FORBIDDEN', traceId: 'T-403');
    ReportResult result = await report();
    expect(result, isA<ReportDeclined>());
    expect((result as ReportDeclined).decline, ReportDecline.forbidden);
    expect(result.traceId, 'T-403');

    transport.error = const ApiProblem(status: 404, code: 'RESOURCE_NOT_FOUND', traceId: 'T-404');
    result = await report();
    expect(result, isA<ReportDeclined>());
    expect((result as ReportDeclined).decline, ReportDecline.notFound);
    expect(result.traceId, 'T-404');
  });

  test('401, 400 et 422 : refus définitifs en ligne', () async {
    final Map<int, ReportFailure> cases = <int, ReportFailure>{
      401: ReportFailure.sessionRequired,
      400: ReportFailure.refused,
      422: ReportFailure.refused,
    };
    for (final MapEntry<int, ReportFailure> entry in cases.entries) {
      transport.error = ApiProblem(status: entry.key, traceId: 'T-${entry.key}');

      final ReportResult result = await report();

      expect(result, isA<ReportRefused>(), reason: '${entry.key}');
      expect((result as ReportRefused).failure, entry.value, reason: '${entry.key}');
      expect(result.traceId, 'T-${entry.key}');
    }
  });

  test('coupure : à renvoyer avec la même clé, sans réponse du cœur', () async {
    transport.error = const NetworkUnavailable(NetworkFailure.unreachable);

    final ReportResult result = await report();

    expect(result, isA<ReportRetry>());
    expect((result as ReportRetry).offline, isTrue);
    expect(result.failure, isNull);
  });

  test('délai dépassé : issue incertaine, jamais « pas de réseau »', () async {
    transport.error = const NetworkUnavailable(NetworkFailure.timeout);

    final ReportResult result = await report();

    expect(result, isA<ReportRetry>());
    expect((result as ReportRetry).offline, isFalse);
    expect(result.failure, ReportFailure.serverBusy);
  });

  test('panne passagère (5xx, 429) : à renvoyer avec la même clé', () async {
    for (final int status in <int>[500, 502, 503, 429]) {
      transport.error = ApiProblem(status: status);

      final ReportResult result = await report();

      expect(result, isA<ReportRetry>(), reason: '$status');
      expect((result as ReportRetry).offline, isFalse);
      expect(result.failure, ReportFailure.serverBusy);
    }
  });

  test('demande de même clé en cours : à renvoyer plus tard', () async {
    transport.error = const ApiProblem(status: 409, code: ApiProblem.keyInProgress);

    final ReportResult result = await report();

    expect(result, isA<ReportRetry>());
    expect((result as ReportRetry).failure, ReportFailure.inProgress);
  });

  test('longueur : comptée en points de code, comme le cœur', () {
    expect(reportLength('abc'), 3);
    expect(reportLength('é'), 1);
    expect(reportLength('😀'), 1, reason: 'un émoji vaut 1 caractère, pas 2 unités UTF-16');
    expect(reportLength('😀a'), 2);
  });

  test('texte plafonné à 2 000 points de code, sans couper une paire de substitution', () {
    final String long = '😀' * 2005;

    final String clamped = clampReportText(long);

    expect(reportLength(clamped), 2000);
    expect(clamped.length, 4000, reason: '2 000 émojis de 2 unités UTF-16');
    expect(clamped.runes.every((int rune) => rune == 0x1F600), isTrue);
    expect(clampReportText('a' * 2000), 'a' * 2000);
    expect(clampReportText('court'), 'court');
  });

  test('le caractère nul, refusé par le cœur, est retiré', () {
    expect(clampReportText('a\u0000b'), 'ab');
  });
}
