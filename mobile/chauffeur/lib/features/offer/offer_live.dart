import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;

import 'offer_models.dart';

/// File personnelle des propositions de course (`docs/api/websocket.md`, section 3.6) : le
/// client s'abonne à cette destination, le serveur ne rend que les messages du chauffeur
/// du jeton.
const String offerQueueDestination = '/user/queue/dispatch/offers';

/// Client du temps réel (STOMP, `wss://<hôte>/ws`) des propositions de course.
///
/// `null` par défaut : sans client, les propositions se lisent par le rattrapage REST
/// seulement (le repli du contrat, section 5). L'app le branche par [driverLiveOverrides] ;
/// les tests l'ignorent ou le remplacent par un client sur faux canal.
final Provider<StompClient?> offerLiveClientProvider = Provider<StompClient?>((Ref ref) => null);

/// Client STOMP de l'app chauffeur sur [config] (adresse du cœur) et la session de l'app :
/// jeton d'accès Keycloak dans `CONNECT`, renouvelé par la session. Libéré avec le provider.
StompClient createDriverLiveClient(Ref ref, ApiConfig config) {
  final StompClient client = StompClient(
    url: stompUrlFor(config),
    auth: SessionStompAuth(ref.read(sessionControllerProvider.notifier)),
    connect: WebSocketStompTransport.connect,
  );
  ref.onDispose(() => unawaited(client.dispose()));
  return client;
}

/// Surcharges qui branchent le temps réel des propositions, à fournir par l'app quand elle
/// connaît l'adresse du cœur ([config]).
List<Override> driverLiveOverrides(ApiConfig config) => <Override>[
  offerLiveClientProvider.overrideWith((Ref ref) => createDriverLiveClient(ref, config)),
];

/// Message lu sur la file des propositions.
sealed class OfferLiveEvent {
  const OfferLiveEvent();
}

/// `DISPATCH_OFFER` : nouvelle proposition.
final class OfferLiveOffered extends OfferLiveEvent {
  const OfferLiveOffered(this.offer, this.sentAt);

  final DispatchOffer offer;

  /// Heure d'émission par le serveur (UTC), si lisible.
  final DateTime? sentAt;
}

/// `DISPATCH_OFFER_CLOSED` : la proposition n'attend plus de réponse.
final class OfferLiveClosed extends OfferLiveEvent {
  const OfferLiveClosed(this.offerId, this.status);

  final String offerId;

  /// `EXPIRED`, `WITHDRAWN`, `ACCEPTED` ou `DECLINED` (`DispatchOfferStatus`).
  final String status;
}

/// Lit une enveloppe de la file. `null` pour un type inconnu (ignoré, section 2), pour
/// `RIDE_ASSIGNED` (partie suivante) et pour un contenu qui n'a pas la forme du contrat.
OfferLiveEvent? offerLiveEventOf(StompEnvelope envelope) {
  final Object? data = envelope.data;
  if (data is! Map<String, Object?>) return null;
  switch (envelope.type) {
    case 'DISPATCH_OFFER':
      final DispatchOffer? offer = DispatchOffer.tryParse(data['offer']);
      return offer == null ? null : OfferLiveOffered(offer, envelope.sentAt);
    case 'DISPATCH_OFFER_CLOSED':
      final Object? offerId = data['offerId'];
      final Object? status = data['status'];
      if (offerId is! String || offerId.isEmpty || status is! String) return null;
      return OfferLiveClosed(offerId, status);
  }
  return null;
}

/// Abonnement de l'app à la file des propositions, tant que l'écran Disponible est affiché
/// (service ouvert). Ordre de la section 5 : abonnement, puis connexion ; à chaque
/// `CONNECTED` (première connexion et reconnexions), [onConnected] relance le rattrapage REST.
class OfferLive {
  OfferLive({required this.client, required this.onEvent, required this.onConnected});

  final StompClient client;
  final void Function(OfferLiveEvent event) onEvent;
  final void Function() onConnected;

  StompSubscription? _subscription;
  StreamSubscription<StompStatus>? _statuses;

  /// Vrai tant que l'abonnement est ouvert.
  bool get isOpen => _subscription != null;

  /// S'abonne puis démarre la connexion. Sans effet s'il est déjà ouvert.
  void open() {
    if (isOpen) return;
    _statuses = client.statuses.listen((StompStatus status) {
      if (status == StompStatus.connected) onConnected();
    });
    _subscription = client.subscribe(offerQueueDestination, (StompMessage message) {
      final OfferLiveEvent? event = offerLiveEventOf(message.envelope);
      if (event != null) onEvent(event);
    });
    client.start();
  }

  /// Résilie l'abonnement et arrête la connexion.
  void close() {
    final StompSubscription? subscription = _subscription;
    final StreamSubscription<StompStatus>? statuses = _statuses;
    _subscription = null;
    _statuses = null;
    if (statuses != null) unawaited(statuses.cancel());
    if (subscription == null) return;
    client.unsubscribe(subscription);
    unawaited(client.stop());
  }
}
