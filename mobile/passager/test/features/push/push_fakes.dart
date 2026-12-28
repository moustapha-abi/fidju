import 'dart:async';
import 'dart:convert';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';
import 'package:passager/core/api_providers.dart';
import 'package:passager/features/push/installation_id_store.dart';
import 'package:passager/features/push/notification_prompt_store.dart';
import 'package:passager/features/push/push_registration.dart';
import 'package:passager/features/push/push_token_source.dart';

import '../../support/session_rig.dart';

/// Jetons push fictifs.
const String firstToken = 'jeton-push-fictif-un';
const String secondToken = 'jeton-push-fictif-deux';

class FakePushTokenSource implements PushTokenSource {
  final StreamController<String> refreshes = StreamController<String>.broadcast();
  String? current = firstToken;
  Object? tokenFailure;
  int permissionRequests = 0;
  int permissionReads = 0;
  int deletions = 0;

  /// Appelé par [deleteToken], pour vérifier l'ordre des étapes.
  void Function()? onDelete;

  /// État rapporté par le système.
  PushPermission permission = PushPermission.notDetermined;

  /// Réponse de l'utilisateur à la demande.
  PushPermission answer = PushPermission.granted;

  @override
  PushPlatform platform = PushPlatform.android;

  @override
  Future<PushPermission> permissionStatus() async {
    permissionReads++;
    return permission;
  }

  @override
  Future<void> requestPermission() async {
    permissionRequests++;
    permission = answer;
  }

  @override
  Future<String?> token() async {
    final Object? failure = tokenFailure;
    if (failure != null) throw failure;
    return current;
  }

  @override
  Stream<String> get tokenRefreshes => refreshes.stream;

  @override
  Future<void> deleteToken() async {
    onDelete?.call();
    deletions++;
  }
}

class MemoryNotificationPromptStore implements NotificationPromptStore {
  bool asked = false;

  @override
  Future<bool> wasAsked() async => asked;

  @override
  Future<void> markAsked() async => asked = true;
}

class MemoryInstallationIdStore implements InstallationIdStore {
  String? value;
  int renewals = 0;

  @override
  Future<String?> read() async => value;

  @override
  Future<String> readOrCreate() async => value ?? await renew();

  @override
  Future<String> renew() async {
    renewals++;
    return value = IdempotencyKey.generate();
  }
}

/// Faux cœur : garde les requêtes reçues ; [answers] impose les réponses suivantes (une
/// exception à lever, ou un couple statut et code d'erreur). Sans réponse imposée, succès.
class FakeCore {
  final List<http.Request> calls = <http.Request>[];
  final List<Object> answers = <Object>[];

  /// Coupure durable.
  bool offline = false;

  /// Retient les `PUT` tant qu'il n'est pas terminé.
  Completer<void>? putGate;

  /// Retient les `DELETE` tant qu'il n'est pas terminé.
  Completer<void>? deleteGate;

  /// Appelé à chaque requête, avant la réponse.
  void Function(http.Request request)? onCall;

  List<http.Request> get puts => calls.where((http.Request r) => r.method == 'PUT').toList();
  List<http.Request> get deletes => calls.where((http.Request r) => r.method == 'DELETE').toList();

  Future<http.Response> handle(http.Request request) async {
    calls.add(request);
    onCall?.call(request);
    if (request.method == 'PUT') await putGate?.future;
    if (request.method == 'DELETE') await deleteGate?.future;
    if (offline) throw http.ClientException('coupé');
    if (answers.isNotEmpty) {
      final Object next = answers.removeAt(0);
      if (next is (int, String)) {
        return http.Response.bytes(
          utf8.encode(jsonEncode(<String, Object?>{'status': next.$1, 'code': next.$2, 'title': 'x'})),
          next.$1,
          headers: <String, String>{'content-type': 'application/problem+json'},
        );
      }
      throw next;
    }
    if (request.method == 'DELETE') return http.Response('', 204);
    return http.Response('{}', 200, headers: <String, String>{'content-type': 'application/json'});
  }
}

/// Session réelle, faux cœur et fausse source de jeton.
class PushRig {
  PushRig({
    bool signedIn = true,
    PushTokenSource? source,
    Duration refreshLeft = const Duration(days: 20),
  }) {
    rig = SessionRig(
      signedIn: signedIn,
      refreshLeft: refreshLeft,
      extra: <Override>[
        ...pushOverrides(source ?? this.source),
        installationIdStoreProvider.overrideWithValue(ids),
        notificationPromptStoreProvider.overrideWithValue(prompts),
        pushRetryDelayProvider.overrideWithValue(const Duration(milliseconds: 2)),
        apiClientProvider.overrideWith(
          (Ref ref) => ApiClient(
            config: ApiConfig(baseUrl: Uri.parse('https://core.exemple.test'), debug: false),
            httpClient: MockClient(core.handle),
            tokens: ref.watch(sessionAccessTokenSourceProvider),
          ),
        ),
      ],
    );
  }

  final FakePushTokenSource source = FakePushTokenSource();
  final MemoryInstallationIdStore ids = MemoryInstallationIdStore();
  final MemoryNotificationPromptStore prompts = MemoryNotificationPromptStore();
  final FakeCore core = FakeCore();
  late final SessionRig rig;

  /// Démarre l'enregistrement push comme la racine de l'app et attend la session.
  Future<void> start() async {
    rig.container.listen(pushRegistrationProvider, (Object? previous, Object? next) {});
    await rig.loaded();
    await settle();
  }

  void dispose() {
    rig.dispose();
    unawaited(source.refreshes.close());
  }
}

/// Laisse passer les envois et les renvois (attentes de quelques millisecondes).
Future<void> settle() => Future<void>.delayed(const Duration(milliseconds: 120));
