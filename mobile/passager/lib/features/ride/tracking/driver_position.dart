import 'package:fidju_shared/fidju_shared.dart';

import '../destination/landmark.dart';

/// Destination STOMP de la position du chauffeur (`docs/api/websocket.md`, section 3.5).
/// Son autorisation dépend du statut de la course : l'abonnement n'est ouvert qu'après la
/// relecture REST de l'état de la course (section 5, étapes 4 à 7).
String driverPositionTopic(String rideId) => '/topic/rides/$rideId/driver-position';

/// Type du seul message de [driverPositionTopic]. Tout autre type est ignoré (section 2).
const String driverPositionType = 'DRIVER_POSITION';

/// Durée sans nouvelle position, direct du passager ouvert, au bout de laquelle la position
/// montrée est ancienne : tricycle gris et durée d'arrivée retirée, jusqu'à la position
/// suivante. Arbitrage écrit du product owner du 24 décembre 2026 sur la PR #737.
///
/// Elle se compte à partir de la réception du message, par une minuterie : ni `recordedAt`
/// ni l'horloge du téléphone ne sont comparés.
const Duration driverPositionStaleDelay = Duration(seconds: 60);

/// Position du chauffeur d'un message `DRIVER_POSITION`, réduite à ce que le suivi montre :
/// le point, l'heure de la mesure et le temps d'arrivée au départ.
///
/// Le cap (`headingDegrees`, souvent absent) n'est pas lu : le tricycle est dessiné sans
/// orientation. Rien n'est écrit sur le téléphone ni dans un journal, et [toString] ne montre
/// aucune coordonnée.
class DriverPosition {
  /// Crée une position.
  const DriverPosition({required this.point, required this.recordedAt, this.pickupEtaSeconds});

  /// Lit le message [envelope] de la course [rideId]. Rend `null`, sans erreur, quand le
  /// type n'est pas `DRIVER_POSITION`, quand `data` est illisible, quand `rideId` n'est pas
  /// celui de la course suivie, ou quand le point ou l'heure de mesure manquent, sont hors
  /// bornes ou ne sont pas un instant UTC.
  ///
  /// `pickupEtaSeconds` absent, nul ou illisible vaut « pas de temps servi » : la position
  /// reste valable, aucune durée n'est inventée.
  static DriverPosition? fromEnvelope(StompEnvelope envelope, {required String rideId}) {
    if (envelope.type != driverPositionType) return null;
    final Object? data = envelope.data;
    if (data is! Map<String, Object?>) return null;
    if (data['rideId'] != rideId) return null;
    final GeoPoint point;
    try {
      point = GeoPoint.fromJson(data['point']);
    } on FormatException {
      return null;
    }
    final Object? recorded = data['recordedAt'];
    final DateTime? recordedAt = recorded is String ? DateTime.tryParse(recorded) : null;
    // Le contrat sert un instant UTC (`…Z`) : un instant sans fuseau n'est pas daté avec certitude.
    if (recordedAt == null || !recordedAt.isUtc) return null;
    final Object? eta = data['pickupEtaSeconds'];
    return DriverPosition(
      point: point,
      recordedAt: recordedAt,
      pickupEtaSeconds: eta is int && eta >= 0 ? eta : null,
    );
  }

  /// Point WGS84 du tricycle.
  final GeoPoint point;

  /// Heure de la mesure (UTC) : seule référence d'ordre et de fraîcheur, jamais l'horloge du
  /// téléphone.
  final DateTime recordedAt;

  /// Durée de l'itinéraire jusqu'au départ, en secondes, servie de `ACCEPTEE` à `SUR_PLACE`
  /// quand le cœur sait la calculer ; `null` sinon.
  final int? pickupEtaSeconds;

  /// Heure de la mesure en heure de Dakar (`10:41`), ou `null` si la base des fuseaux n'est
  /// pas chargée (`DakarTime.ensureInitialized`) : le texte se passe alors de l'heure.
  String? get recordedAtLabel {
    try {
      return DakarTime.formatTime(recordedAt);
    } on StateError {
      return null;
    }
  }

  /// Aucune coordonnée dans le texte (journaux, rapports d'erreur).
  @override
  String toString() => 'DriverPosition(coordonnées masquées)';
}

/// Temps d'arrivée à dire au passager, en minutes entières, arrondi à la minute supérieure
/// (on n'annonce pas plus tôt que le cœur) ; `null` quand il n'y a rien d'honnête à dire :
/// durée absente ou nulle. Jamais `0`.
int? etaMinutes(int? seconds) {
  if (seconds == null || seconds <= 0) return null;
  return (seconds + 59) ~/ 60;
}
