import 'dart:async';
import 'dart:io';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';
import 'package:passager/core/api_providers.dart';
import 'package:passager/core/live_providers.dart';

import '../features/ride/order/support.dart' show FakeSession, signedInSession;

class _FakeNetwork implements NetworkStatus {
  final StreamController<bool> changes = StreamController<bool>.broadcast();

  @override
  Future<bool> get isOnline async => true;

  @override
  Stream<bool> get onlineChanges => changes.stream;
}

void main() {
  test('sans surcharge, aucun client : le suivi relit la course par REST seulement', () {
    final ProviderContainer container = ProviderContainer();
    addTearDown(container.dispose);

    expect(container.read(rideLiveClientProvider), isNull);
  });

  test('les surcharges de l\'app branchent un client STOMP sur wss://<hôte>/ws', () async {
    final _FakeNetwork network = _FakeNetwork();
    addTearDown(network.changes.close);
    final ProviderContainer container = ProviderContainer(
      overrides: <Override>[
        ...passengerLiveOverrides(),
        apiConfigProvider.overrideWithValue(
          ApiConfig(baseUrl: Uri.parse('https://api.fidju.test'), debug: false),
        ),
        sessionControllerProvider.overrideWith(() => FakeSession(signedInSession())),
        networkStatusProvider.overrideWithValue(network),
      ],
    );
    addTearDown(container.dispose);

    final StompClient? client = container.read(rideLiveClientProvider);

    expect(client, isNotNull);
    expect(client!.url, Uri.parse('wss://api.fidju.test/ws'));
    expect(client.status, StompStatus.idle);
    // Le retour du réseau ne démarre rien tant que le suivi n'a pas ouvert le direct.
    network.changes.add(true);
    await Future<void>.delayed(Duration.zero);
    expect(client.status, StompStatus.idle);
  });

  test('main.dart utilise la liste de surcharges du direct', () {
    expect(File('lib/main.dart').readAsStringSync(), contains('passengerLiveOverrides()'));
  });
}
