import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;

import 'api_providers.dart';

/// Client du temps réel (STOMP, `wss://<hôte>/ws`) du suivi de la course.
///
/// `null` par défaut : sans client, le suivi relit la course par REST seulement
/// (le repli du contrat, `docs/api/websocket.md`, section 5). `main.dart` le
/// branche par [passengerLiveOverrides] ; les tests l'ignorent ou le remplacent
/// par un client sur faux canal.
final Provider<StompClient?> rideLiveClientProvider = Provider<StompClient?>((Ref ref) => null);

/// Client STOMP de l'app, sur la même adresse et la même session que l'API REST :
/// jeton d'accès Keycloak dans `CONNECT`, renouvelé par la session de l'app.
/// Au retour du réseau signalé par le système, une reconnexion en attente part
/// aussitôt (section 5, étape 2).
StompClient createPassengerLiveClient(Ref ref) {
  final StompClient client = StompClient(
    url: stompUrlFor(ref.watch(apiConfigProvider)),
    auth: SessionStompAuth(ref.read(sessionControllerProvider.notifier)),
    connect: WebSocketStompTransport.connect,
  );
  final StreamSubscription<bool> network = ref
      .watch(networkStatusProvider)
      .onlineChanges
      .where((bool online) => online)
      .listen((bool _) => client.reconnectNow());
  ref.onDispose(() {
    unawaited(network.cancel());
    unawaited(client.dispose());
  });
  return client;
}

/// Surcharges qui branchent le temps réel de l'app passager. Liste commune à
/// `main.dart` et au test de branchement.
List<Override> passengerLiveOverrides() => [
  rideLiveClientProvider.overrideWith(createPassengerLiveClient),
];
