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

/// `RIDE_ASSIGNED` valide : course attribuée à la main par l'opérateur, déjà `ACCEPTEE`.
/// Seuls l'identifiant et la révision sont gardés : la course se lit par REST à l'ouverture
/// de l'écran « Vers le passager ».
final class OfferLiveAssigned extends OfferLiveEvent {
  const OfferLiveAssigned(this.rideId, this.revision);

  final String rideId;

  /// Révision de `data.ride` (règle de fusion de la section 2 du contrat).
  final int revision;
}

/// `RIDE_ASSIGNED` mal formé (sans `data.ride`, statut autre qu'`ACCEPTEE`, révision
/// illisible) mais avec un `rideId` : rien du contenu n'est gardé, la course en cours du
/// service est relue (le `rideId` n'est pas utilisé pour la lecture).
final class OfferLiveAssignmentUnreadable extends OfferLiveEvent {
  const OfferLiveAssignmentUnreadable(this.rideId);

  final String rideId;
}

/// Lit une enveloppe de la file. `null` pour un type inconnu (ignoré, section 2) et pour un
/// contenu qui n'a pas la forme du contrat (un `RIDE_ASSIGNED` sans `rideId` chaîne compris).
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
    case 'RIDE_ASSIGNED':
      final Object? rideId = data['rideId'];
      if (rideId is! String || rideId.isEmpty) return null;
      final Object? revision = data['revision'];
      final Object? ride = data['ride'];
      if (revision is! int || ride is! Map<String, Object?>) {
        return OfferLiveAssignmentUnreadable(rideId);
      }
      final Object? rideStatus = ride['status'];
      final Object? id = ride['id'];
      if (rideStatus != 'ACCEPTEE' || id != rideId || ride['revision'] != revision) {
        return OfferLiveAssignmentUnreadable(rideId);
      }
      return OfferLiveAssigned(rideId, revision);
  }
  return null;
}

/// Abonnement de l'app à la file des propositions, tant que l'écran Disponible est affiché
/// (service ouvert). Ordre de la section 5 : abonnement, puis connexion ; à chaque
/// `CONNECTED` (première connexion et reconnexions), [onConnected] relance le rattrapage REST.
class OfferLive {
  OfferLive({
    required this.client,
    required this.onEvent,
    required this.onConnected,
    this.onStopped,
    this.onWaiting,
  });

  final StompClient client;
  final void Function(OfferLiveEvent event) onEvent;
  final void Function() onConnected;

  /// Le client s'est arrêté sans reconnexion (refus, plus de session) : l'app suit par REST.
  /// Pas appelé après [close].
  final void Function()? onStopped;

  /// Une tentative de connexion a échoué (ou la connexion est perdue) : le client attend avant
  /// de réessayer. Sert de bascule REST (section 5, dernier alinéa) tant que le direct ne
  /// revient pas. Pas appelé après [close].
  final void Function()? onWaiting;

  StompSubscription? _subscription;
  StreamSubscription<StompStatus>? _statuses;

  /// Vrai tant que l'abonnement est ouvert.
  bool get isOpen => _subscription != null;

  /// S'abonne puis démarre la connexion. Sans effet s'il est déjà ouvert.
  void open() {
    if (isOpen) return;
    _statuses = client.statuses.listen((StompStatus status) {
      if (status == StompStatus.connected) onConnected();
      if (status == StompStatus.stopped && isOpen) onStopped?.call();
      if (status == StompStatus.waiting && isOpen) onWaiting?.call();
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
