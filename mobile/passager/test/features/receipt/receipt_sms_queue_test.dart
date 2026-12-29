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
import 'package:passager/features/receipt/receipt_controller.dart';
import 'package:passager/features/receipt/receipt_sms_controller.dart';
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

  DateTime now = DateTime.utc(2026, 12, 29, 8);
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
        outboxClockProvider.overrideWithValue(() => now),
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

  test('429 : refus définitif, rien en file, aucun nouvel appel', () async {
    phone.problem = (429, 'RATE_LIMITED');

    final ReceiptSmsResult result = await phone.sender.send(_rideId);

    expect((result as ReceiptSmsRefused).failure, ReceiptSmsFailure.limited);
    expect(await phone.outbox.pendingCount(), 0);
    phone.now = phone.now.add(const Duration(seconds: 31));
    await phone.outbox.process();
    await phone.outbox.process(force: true);
    await _settle();
    expect(phone.smsCalls, hasLength(1));

    // Le nouvel essai du passager est une autre action, avec une autre clé.
    phone.problem = null;
    expect(await phone.sender.send(_rideId), isA<ReceiptSmsSent>());
    expect(phone.smsKeys, hasLength(2));
  });

  test('429 au retour du réseau : la demande gardée est abandonnée et dite', () async {
    phone.offline = true;
    final ReceiptSmsKept kept = await phone.sender.send(_rideId) as ReceiptSmsKept;
    final List<ReceiptSmsOutcome> outcomes = <ReceiptSmsOutcome>[];
    phone.sender.outcomes.listen(outcomes.add);
    phone
      ..offline = false
      ..problem = (429, 'RATE_LIMITED');
    await phone.outbox.process(force: true);
    await _settle();

    expect(await phone.outbox.pendingCount(), 0);
    expect(outcomes.single.idempotencyKey, kept.idempotencyKey);
    expect((outcomes.single.result as ReceiptSmsRefused).failure, ReceiptSmsFailure.limited);
  });

  test('ligne gardée sur le téléphone : chemin seul, ni corps, ni numéro, ni montant', () async {
    phone.offline = true;
    await phone.sender.send(_rideId);

    final OutboxEntry entry = (await phone.container!.read(outboxStoreProvider).all()).single;

    expect(entry.method, 'POST');
    expect(entry.path, '/api/v1/rides/$_rideId/receipt/sms');
    expect(entry.body, isNull);
    final String row =
        (await phone.databases!.outbox.customSelect('SELECT * FROM outbox_actions').getSingle())
            .data
            .toString();
    for (final String secret in <String>['+221', 'recipient', 'amount', 'Xof']) {
      expect(row, isNot(contains(secret)), reason: secret);
    }
  });

  test('compte désactivé (403) : la file ne dit pas « demande gardée »', () async {
    final ProviderContainer c = phone.container!;
    c.listen<void>(receiptSessionGuardProvider, (_, _) {});
    c.listen<ReceiptSmsState>(receiptSmsProvider, (_, _) {});
    c.read(receiptSmsProvider.notifier).open(_rideId);
    phone.problem = (403, 'ACCOUNT_DISABLED');

    await c.read(receiptSmsProvider.notifier).send();
    await _settle();

    final ReceiptSmsState state = c.read(receiptSmsProvider);
    expect(state.phase, ReceiptSmsPhase.refused);
    expect(state.failure, ReceiptSmsFailure.forbidden);
  });

  test('demande gardée purgée après 72 h : retour au repos, nouvelle demande possible', () async {
    final ProviderContainer c = phone.container!;
    c.listen<ReceiptSmsState>(receiptSmsProvider, (_, _) {});
    c.read(receiptSmsProvider.notifier).open(_rideId);
    phone.offline = true;
    await c.read(receiptSmsProvider.notifier).send();
    await _settle();
    expect(c.read(receiptSmsProvider).phase, ReceiptSmsPhase.kept);

    phone.now = phone.now.add(const Duration(hours: 73));
    await phone.outbox.process();
    await _settle();

    expect(await phone.outbox.pendingCount(), 0);
    expect(c.read(receiptSmsProvider).phase, ReceiptSmsPhase.idle);

    phone.offline = false;
    await c.read(receiptSmsProvider.notifier).send();
    expect(c.read(receiptSmsProvider).phase, ReceiptSmsPhase.sent);
    expect(phone.smsKeys, hasLength(2));
  });

  test('une demande retenue ne retarde pas l\'alerte de sécurité', () async {
    phone.problem = (503, 'SERVICE_UNAVAILABLE');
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
