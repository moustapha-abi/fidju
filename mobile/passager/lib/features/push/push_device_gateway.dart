import 'package:fidju_shared/fidju_shared.dart';

import 'push_token_source.dart';

/// Appels `registerPushDevice` et `unregisterPushDevice` du contrat.
class PushDeviceGateway {
  const PushDeviceGateway(this._client);

  final ApiClient _client;

  /// Valeur du champ `app` pour cette application.
  static const String appValue = 'PASSENGER';

  String _path(ApiOperation operation, String installationId) =>
      operation.path.replaceFirst('{installationId}', installationId);

  Future<void> register({
    required String installationId,
    required PushPlatform platform,
    required String pushToken,
    required String idempotencyKey,
  }) async {
    await _client.put(
      _path(ApiOperation.registerPushDevice, installationId),
      body: <String, String>{
        'platform': platform.apiValue,
        'app': appValue,
        'pushToken': pushToken,
      },
      idempotencyKey: idempotencyKey,
    );
  }

  Future<void> unregister({
    required String installationId,
    required String idempotencyKey,
    Duration? timeout,
  }) async {
    await _client.delete(
      _path(ApiOperation.unregisterPushDevice, installationId),
      idempotencyKey: idempotencyKey,
      timeout: timeout,
    );
  }
}
