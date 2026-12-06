import 'package:fidju_shared/fidju_shared.dart';

/// Repère local proposé comme destination d'une course hélée (`Landmark` du
/// contrat, `listLandmarks`). Aucune coordonnée n'est jamais affichée ni écrite
/// dans un texte.
class Landmark {
  const Landmark({
    required this.id,
    required this.name,
    required this.latitude,
    required this.longitude,
    this.neighborhood,
  });

  final String id;
  final String name;

  /// Quartier, quand le cœur le sert.
  final String? neighborhood;

  final double latitude;
  final double longitude;

  /// Lit un `Landmark` ; `null` si la valeur n'en est pas un (identifiant, nom ou
  /// point absent ou mal typé, coordonnées hors des bornes du contrat).
  static Landmark? tryParse(Object? json) {
    if (json is! Map<String, Object?>) return null;
    final Object? id = json['id'];
    final Object? name = json['name'];
    final Object? point = json['point'];
    if (id is! String || id.isEmpty || name is! String || name.trim().isEmpty) return null;
    if (point is! Map<String, Object?>) return null;
    final Object? lat = point['lat'];
    final Object? lng = point['lng'];
    if (lat is! num || lng is! num) return null;
    if (lat < -90 || lat > 90 || lng < -180 || lng > 180) return null;
    final Object? neighborhood = json['neighborhood'];
    final String? quarter = neighborhood is String && neighborhood.trim().isNotEmpty
        ? neighborhood.trim()
        : null;
    return Landmark(
      id: id,
      name: name.trim(),
      neighborhood: quarter,
      latitude: lat.toDouble(),
      longitude: lng.toDouble(),
    );
  }

  /// Corps `Place` de `setRideDropoff` : point, libellé et repère choisi.
  Map<String, Object> toPlaceJson() => <String, Object>{
    'point': <String, Object>{'lat': latitude, 'lng': longitude},
    'label': name,
    'landmarkId': id,
  };

  @override
  bool operator ==(Object other) => other is Landmark && other.id == id;

  @override
  int get hashCode => id.hashCode;

  /// Jamais de coordonnées dans un texte : une trace ou un journal ne doit pas
  /// pouvoir les reprendre.
  @override
  String toString() => 'Landmark(…)';
}

/// Raison d'un refus ou d'un échec de la course hélée, rangée pour l'interface :
/// le texte vient du fichier de traduction.
enum HailedFailure {
  /// `409 NO_OPEN_SHIFT` : aucun service ouvert.
  noOpenShift,

  /// `409 RIDE_IN_PROGRESS` : le chauffeur a déjà une course active.
  rideInProgress,

  /// `403` (rôle, compte désactivé, téléphone révoqué).
  forbidden,

  /// `401` ou aucune session ouverte : reconnexion nécessaire.
  sessionRequired,

  /// `422 OUTSIDE_SERVICE_AREA` : lieu hors de la zone de service.
  outsideServiceArea,

  /// `409 DROPOFF_NOT_EDITABLE` : la destination ne peut plus être modifiée.
  dropoffNotEditable,

  /// `404` : course inconnue ou qui n'est pas celle du chauffeur.
  notFound,

  /// Autre refus du cœur (validation, code inconnu de cette version).
  refused,

  /// Aucune réponse du cœur (lecture des repères).
  network,

  /// La destination est restée en file sans être envoyée, puis a disparu de la file
  /// (purge par âge) sans réponse du cœur : on ne sait pas si le cœur l'a reçue.
  dropoffNotSent,

  /// Réponse inattendue ou erreur interne : rien n'est affirmé.
  unexpected,
}

/// Raison pour laquelle la position de départ n'a pas pu être lue.
enum HailedPositionFailure { denied, serviceDisabled, timeout, unavailable }

/// Rangement d'une erreur du cœur pour l'interface. Un code inconnu de cette
/// version donne [HailedFailure.refused] (les clients tolèrent un code inconnu,
/// contrat `ErrorCode`).
HailedFailure hailedFailureFromProblem(ApiProblem problem) {
  switch (problem.code) {
    case 'NO_OPEN_SHIFT':
      return HailedFailure.noOpenShift;
    case 'RIDE_IN_PROGRESS':
      return HailedFailure.rideInProgress;
    case 'OUTSIDE_SERVICE_AREA':
      return HailedFailure.outsideServiceArea;
    case 'DROPOFF_NOT_EDITABLE':
      return HailedFailure.dropoffNotEditable;
    case 'RESOURCE_NOT_FOUND':
      return HailedFailure.notFound;
    case 'FORBIDDEN':
    case 'ACCOUNT_DISABLED':
    case 'TABLET_REVOKED':
    case 'TABLET_IDENTITY_REQUIRED':
      return HailedFailure.forbidden;
    case 'UNAUTHENTICATED':
      return HailedFailure.sessionRequired;
  }
  return switch (problem.status) {
    401 => HailedFailure.sessionRequired,
    403 => HailedFailure.forbidden,
    404 => HailedFailure.notFound,
    _ => HailedFailure.refused,
  };
}
