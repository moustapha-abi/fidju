/// Point WGS84, tel que le contrat le décrit (schéma `Point`).
class GeoPoint {
  /// Crée un point ; la latitude va de -90 à 90, la longitude de -180 à 180.
  const GeoPoint({required this.lat, required this.lng});

  /// Lit un objet JSON `{lat, lng}`. Lève une [FormatException] s'il est incomplet ou hors bornes.
  factory GeoPoint.fromJson(Object? json) {
    if (json is! Map<String, Object?>) throw const FormatException('point absent');
    final Object? lat = json['lat'];
    final Object? lng = json['lng'];
    if (lat is! num || lng is! num) throw const FormatException('point incomplet');
    if (lat < -90 || lat > 90 || lng < -180 || lng > 180) {
      throw const FormatException('point hors bornes');
    }
    return GeoPoint(lat: lat.toDouble(), lng: lng.toDouble());
  }

  /// Latitude en degrés décimaux.
  final double lat;

  /// Longitude en degrés décimaux.
  final double lng;

  /// Objet JSON du contrat.
  Map<String, Object?> toJson() => <String, Object?>{'lat': lat, 'lng': lng};

  @override
  bool operator ==(Object other) => other is GeoPoint && other.lat == lat && other.lng == lng;

  @override
  int get hashCode => Object.hash(lat, lng);
}

/// Repère local de la liste validée (schéma `Landmark` du contrat) : nom,
/// quartier et point d'un lieu public de Ziguinchor. Aucune donnée personnelle.
class Landmark {
  /// Crée un repère.
  const Landmark({required this.id, required this.name, required this.point, this.neighborhood});

  /// Lit un objet JSON du contrat. Lève une [FormatException] s'il est invalide.
  factory Landmark.fromJson(Object? json) {
    if (json is! Map<String, Object?>) throw const FormatException('repère invalide');
    final Object? id = json['id'];
    final Object? name = json['name'];
    final Object? neighborhood = json['neighborhood'];
    if (id is! String || id.isEmpty) throw const FormatException('identifiant absent');
    if (name is! String || name.trim().isEmpty) throw const FormatException('nom absent');
    if (neighborhood != null && neighborhood is! String) {
      throw const FormatException('quartier invalide');
    }
    final String? district = (neighborhood as String?)?.trim();
    return Landmark(
      id: id,
      name: name.trim(),
      neighborhood: district == null || district.isEmpty ? null : district,
      point: GeoPoint.fromJson(json['point']),
    );
  }

  /// Identifiant (UUID).
  final String id;

  /// Nom du repère.
  final String name;

  /// Quartier, absent pour certains repères.
  final String? neighborhood;

  /// Position du repère.
  final GeoPoint point;

  /// Objet JSON du contrat.
  Map<String, Object?> toJson() => <String, Object?>{
    'id': id,
    'name': name,
    'neighborhood': neighborhood,
    'point': point.toJson(),
  };
}

/// Destination choisie par le passager : ce que l'écran suivant (prix et
/// paiement) lit pour estimer la course.
class DestinationSelection {
  /// Crée une destination.
  const DestinationSelection({required this.id, required this.name, required this.point});

  /// Destination qui correspond à un repère.
  factory DestinationSelection.fromLandmark(Landmark landmark) =>
      DestinationSelection(id: landmark.id, name: landmark.name, point: landmark.point);

  /// Identifiant du repère.
  final String id;

  /// Nom du repère.
  final String name;

  /// Position du repère.
  final GeoPoint point;

  @override
  bool operator ==(Object other) =>
      other is DestinationSelection && other.id == id && other.name == name && other.point == point;

  @override
  int get hashCode => Object.hash(id, name, point);
}
