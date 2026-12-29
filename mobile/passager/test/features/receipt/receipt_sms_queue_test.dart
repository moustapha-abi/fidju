import 'dart:convert';
import 'dart:io';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';
import 'package:passager/core/api_providers.dart';
import 'package:passager/core/outbox_wiring.dart';
import 'package:passager/data/local/local_databases.dart';
import 'package:passager/features/alert/alert_gateway.dart';
import 'package:passager/features/alert/alert_queue.dart';
import 'package:passager/features/receipt/receipt_sms_queue.dart';
import 'package:passager/features/receipt/receipt_sms_sender.dart';
import 'package:path/path.dart' as p;

import '../../support/auth_fakes.dart' show MemoryTokenStore, fakeJwt, testUserId;
import '../../support/session_rig.dart' show FakeNetwork, ScriptedRefresher;

const String _rideId = 'c0ffee00-1111-4222-8333-444455556666';
const String _path = '/api/v1/rides/$_rideId/receipt/sms';

http.Response _json(int status, Object body) => http.Response.bytes(
  utf8.encode(jsonEncode(body)),
  status,
  headers: <String, String>{'content-type': 'application/json'},
);

/// Base réelle, file réelle, faux cœur ; `stop` puis `start` vaut un redémarrage de l'app.
class _Phone {
  _Phone(this.dir);

  final Directory dir;
  final MemoryTokenStore tokens = MemoryTokenStore();
  final FakeNetwork network = FakeNetwork();
  final List<http.Request> core = <http.Request>[];

  bool offline = false;

  /// Refus imposé à la demande du reçu.
  (int, String)? problem;

  LocalDatabases? databases;
  ProviderContainer? container;

  List<http.Request> get smsCalls => core.where((http.Request r) => r.url.path == _path).toList();

  Set<String?> get smsKeys =>
      smsCalls.map((http.Request r) => r.headers['Idempotency-Key']).toSet();

  Future<http.Response> _answer(http.Request request) async {
    core.add(request);
    if (offline) throw http.ClientException('coupé');
    if (request.url.path != _path) return _json(201, <String, Object>{'ok': true});
    final (int, String)? refused = problem;
    if (refused != null) {
      return _json(refused.$1, <String, Object>{'status': refused.$1, 'code': refused.$2});
    }
    return _json(202, <String, Object>{
      'smsRequested': true,
      'recipientPhoneMasked': '+221 77 *** ** 67',
    });
  }

  Future<ProviderContainer> start() async {
    final LocalDatabases opened = await LocalDatabases.open(directory: dir);
    databases = opened;
    final ApiConfig config = ApiConfig(
      baseUrl: Uri.parse('https://core.exemple.test'),
      debug: false,
    );
    final ProviderContainer c = ProviderContainer(
      overrides: [
        apiConfigProvider.overrideWithValue(config),
        apiClientProvider.overrideWith(
          (Ref ref) => ApiClient(
            config: config,
            httpClient: MockClient(_answer),
            tokens: ref.watch(sessionAccessTokenSourceProvider),
          ),
        ),
        tokenStoreProvider.overrideWithValue(tokens),
        tokenRefresherProvider.overrideWithValue(ScriptedRefresher()),
        sessionClockProvider.overrideWithValue(() => DateTime.utc(2026, 12, 29, 8)),
        outboxClockProvider.overrideWithValue(() => DateTime.utc(2026, 12, 29, 8)),
        networkStatusProvider.overrideWithValue(network),
        ...passengerOutboxOverrides(opened),
      ],
    );
    container = c;
    await c.read(sessionControllerProvider.future);
    return c;
  }

  Future<void> signIn() => container!
      .read(sessionControllerProvider.notifier)
      .signIn(
        SessionGrant(
          accessToken: fakeJwt(testUserId),
          refreshToken: 'renouvellement',
          expiresIn: 300,
          refreshExpiresIn: 1800,
        ),
      );

  ReceiptSmsSender get sender => container!.read(receiptSmsSenderProvider);
  OutboxRepository get outbox => container!.read(outboxRepositoryProvider);

  Future<void> stop() async {
    container?.dispose();
    container = null;
    await databases?.close();
    databases = null;
  }
}

Future<void> _settle() async {
  for (int i = 0; i < 40; i++) {
    await Future<void>.delayed(const Duration(milliseconds: 5));
  }
}

void main() {
  late Directory tmp;
  late _Phone phone;

  setUp(() async {
    tmp = Directory.systemTemp.createTempSync('fidju_passager_receipt_sms_');
    phone = _Phone(Directory(p.join(tmp.path, localDatabaseDirectoryName)));
    await phone.start();
    await phone.signIn();
  });
  tearDown(() async {
    await phone.stop();
    if (tmp.existsSync()) tmp.deleteSync(recursive: true);
  });

  test('avec la base, la demande passe par la file ; 202 rend le numéro masqué', () async {
    expect(phone.sender, isA<OutboxReceiptSmsSender>());

    final ReceiptSmsResult result = await phone.sender.send(_rideId);

    expect((result as ReceiptSmsSent).maskedPhone, '+221 77 *** ** 67');
    expect(phone.smsCalls.single.method, 'POST');
    expect(phone.smsCalls.single.headers['Idempotency-Key'], isNotEmpty);
    expect(phone.smsCalls.single.body, isEmpty);
    expect(await phone.outbox.pendingCount(), 0);
  });

  test('sans réseau puis redémarrage : une seule demande, même clé, envoyée au retour', () async {
    phone.offline = true;
    final ReceiptSmsKept first = await phone.sender.send(_rideId) as ReceiptSmsKept;
    final ReceiptSmsKept second = await phone.sender.send(_rideId) as ReceiptSmsKept;

    expect(first.wait, ReceiptSmsWait.offline);
    expect(second.idempotencyKey, first.idempotencyKey);
    expect(await phone.outbox.pendingCount(), 1);

    await phone.stop();
    await phone.start();
    final List<ReceiptSmsOutcome> outcomes = <ReceiptSmsOutcome>[];
    phone.sender.outcomes.listen(outcomes.add);
    phone.offline = false;
    await phone.outbox.process(force: true);
    await _settle();

    expect(phone.smsKeys, <String?>{first.idempotencyKey});
    expect(await phone.outbox.pendingCount(), 0);
    expect(outcomes.single.idempotencyKey, first.idempotencyKey);
    expect(outcomes.single.result, isA<ReceiptSmsSent>());
  });

  test('429 : la demande reste en file avec sa clé (ADR 0014)', () async {
    phone.problem = (429, 'RATE_LIMITED');

    final ReceiptSmsKept result = await phone.sender.send(_rideId) as ReceiptSmsKept;

    expect(result.wait, ReceiptSmsWait.limited);
    expect((await phone.sender.watch(_rideId).first)!.idempotencyKey, result.idempotencyKey);
  });

  test('une demande retenue ne retarde pas l\'alerte de sécurité', () async {
    phone.problem = (429, 'RATE_LIMITED');
    await phone.sender.send(_rideId);

    final AlertResult alert = await phone.container!.read(alertQueueProvider)!.send(_rideId);

    expect(alert, isA<AlertSent>());
  });

  for (final (int status, String code, ReceiptSmsFailure failure)
      in <(int, String, ReceiptSmsFailure)>[
        (404, 'RESOURCE_NOT_FOUND', ReceiptSmsFailure.notFound),
        (409, 'RIDE_NOT_PAID', ReceiptSmsFailure.notPaid),
        (422, 'RECEIPT_RECIPIENT_UNKNOWN', ReceiptSmsFailure.noRecipient),
      ]) {
    test('$status $code : refus définitif, rien ne reste en file', () async {
      phone.problem = (status, code);

      final ReceiptSmsResult result = await phone.sender.send(_rideId);

      expect((result as ReceiptSmsRefused).failure, failure);
      expect(await phone.outbox.pendingCount(), 0);
    });
  }

  test(
    'envoi direct sans base : la clé est gardée tant que la réponse n\'est pas définitive',
    () async {
      final DirectReceiptSmsSender direct = DirectReceiptSmsSender(
        phone.container!.read(apiClientProvider),
      );
      phone.offline = true;
      final ReceiptSmsResult lost = await direct.send(_rideId);
      phone.offline = false;
      await direct.send(_rideId);
      await direct.send(_rideId);

      expect((lost as ReceiptSmsRefused).failure, ReceiptSmsFailure.offline);
      final List<String?> keys = phone.smsCalls
          .map((http.Request r) => r.headers['Idempotency-Key'])
          .toList();
      expect(keys[1], keys[0]);
      expect(keys[2], isNot(keys[0]));
    },
  );
}
