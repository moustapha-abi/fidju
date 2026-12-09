import 'package:fidju_shared/fidju_shared.dart';

import 'tracked_ride.dart';

/// Destination STOMP du statut de la course (`docs/api/websocket.md`, section 3.4).
/// Elle reste autorisée au passager quel que soit le statut de sa course (section 5).
String rideStatusTopic(String rideId) => '/topic/rides/$rideId/status';

/// Types de message de `/topic/rides/{rideId}/status` que le suivi applique :
/// les changements de statut et de contenu, et le cycle du paiement (ADR 0009).
/// Ces derniers portent l'objet `Ride` complet : ils sont fusionnés sur la course
/// par `revision`, sans écran de paiement ici. Tout autre type est ignoré
/// (section 2 : « un client ignore un type inconnu »).
const Set<String> rideLiveTypes = <String>{
  'RIDE_STATUS_CHANGED',
  'RIDE_UPDATED',
  'PAYMENT_AWAITED',
  'PAYMENT_STATUS_CHANGED',
  'PAYMENT_TIMEOUT',
  'PAYMENT_RECEIVED',
};

/// Course portée par un message du direct, ou `null` si le type n'est pas suivi
/// ou si `data.ride` est absent ou illisible (le message est alors ignoré).
TrackedRide? rideOfLiveMessage(StompEnvelope envelope) {
  if (!rideLiveTypes.contains(envelope.type)) return null;
  final Object? data = envelope.data;
  if (data is! Map<String, Object?>) return null;
  try {
    return TrackedRide.fromJson(data['ride']);
  } on FormatException {
    return null;
  }
}
