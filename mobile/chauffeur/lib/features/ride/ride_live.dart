import 'package:fidju_shared/fidju_shared.dart';

import 'ride_models.dart';

/// Destination du statut d'une course (`docs/api/websocket.md`, section 3.4) : le chauffeur
/// attribué y reçoit chaque transition de statut et le cycle du paiement.
String rideStatusDestination(String rideId) => '/topic/rides/$rideId/status';

/// Types de message de la destination qui portent la course dans `data.ride` (section 3.4).
const Set<String> _rideMessageTypes = <String>{
  'RIDE_STATUS_CHANGED',
  'RIDE_UPDATED',
  'PAYMENT_AWAITED',
  'PAYMENT_STATUS_CHANGED',
  'PAYMENT_TIMEOUT',
  'PAYMENT_RECEIVED',
};

/// Course portée par un message de la destination du statut, ou `null` : type inconnu
/// (ignoré, section 2), course absente ou d'une autre course que [rideId], statut inconnu, ou
/// `revision` illisible (sans jeton d'ordre, le message ne se fusionne pas : la relecture REST
/// tranche).
DriverRide? rideOfStatusEnvelope(StompEnvelope envelope, String rideId) {
  if (!_rideMessageTypes.contains(envelope.type)) return null;
  final Object? data = envelope.data;
  if (data is! Map<String, Object?>) return null;
  final DriverRide? ride = DriverRide.tryParse(data['ride']);
  if (ride == null || ride.id != rideId || ride.revision == null) return null;
  return ride;
}

/// Abonnement de l'app à `/topic/rides/{rideId}/status` pour la course ouverte à l'écran
/// (acceptée, attribuée par l'opérateur ou reprise après un redémarrage, L1-RID-04). Il partage
/// le client du direct des propositions. Client pas encore connecté : il s'enregistre AVANT la
/// connexion, si bien que le client l'envoie à chaque `CONNECTED`, avant de signaler
/// « connecté » ; la relecture REST de la course ne part qu'à ce signal (section 5). Client déjà
/// connecté : l'abonnement part tout de suite, sans nouveau signal ; la relecture REST de la
/// course doit alors partir APRÈS cet appel (l'écran de la course relit à son ouverture).
class RideLive {
  RideLive({
    required this.client,
    required this.rideId,
    required this.onRide,
    this.onRefused,
  });

  final StompClient client;
  final String rideId;

  /// Reçoit la course portée par un message valide ; la fusion se fait par `revision`.
  final void Function(DriverRide ride) onRide;

  /// Le cœur a refusé l'abonnement un nombre plafonné de fois d'affilée (section 5, étape 8 ;
  /// course qui n'est plus attribuée à ce chauffeur sur ce véhicule, par exemple) : le client l'a
  /// abandonné et se reconnecte sans lui, la file des propositions reste en direct. La course
  /// se suit alors par REST.
  final void Function()? onRefused;

  StompSubscription? _subscription;

  /// Vrai tant que l'abonnement est ouvert.
  bool get isOpen => _subscription != null;

  /// S'abonne. Sans effet s'il est déjà ouvert. Ne démarre pas la connexion.
  void open() {
    if (isOpen) return;
    // « À l'essai » : un `FORBIDDEN` ne coupe jamais le direct des propositions, il n'abandonne
    // que cet abonnement, après le plafond de refus consécutifs du client.
    _subscription = client.subscribe(rideStatusDestination(rideId), (StompMessage message) {
      final DriverRide? ride = rideOfStatusEnvelope(message.envelope, rideId);
      if (ride != null) onRide(ride);
    }, onRefused: () {
      _subscription = null;
      onRefused?.call();
    });
  }

  /// Résilie l'abonnement ; la connexion reste à son propriétaire.
  void close() {
    final StompSubscription? subscription = _subscription;
    _subscription = null;
    if (subscription != null) client.unsubscribe(subscription);
  }
}
