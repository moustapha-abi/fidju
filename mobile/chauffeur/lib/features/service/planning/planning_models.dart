import '../shift_models.dart';

/// Statut d'un créneau (`PlannedShiftStatus` du contrat). Une valeur inconnue de
/// cette version donne [unknown] : le créneau n'est pas affiché, la lecture n'échoue pas.
enum PlannedShiftStatus {
  /// À venir, ou en cours sans service ouvert.
  planned,

  /// Un service y est rattaché.
  started,

  /// Créneau passé sans service rattaché : pas affiché.
  missed,

  /// Annulé : le cœur ne le renvoie pas, pas affiché s'il l'était.
  cancelled,

  /// Valeur que cette version ne connaît pas : pas affiché.
  unknown;

  static PlannedShiftStatus fromContract(String value) => switch (value) {
    'PLANNED' => planned,
    'STARTED' => started,
    'MISSED' => missed,
    'CANCELLED' => cancelled,
    _ => unknown,
  };
}

/// Créneau du planning du chauffeur (`PlannedShift` du contrat, champs utiles à l'écran).
class PlannedShift {
  const PlannedShift({
    required this.id,
    required this.startsAt,
    required this.endsAt,
    required this.vehicle,
    required this.status,
  });

  final String id;

  /// Début et fin du créneau, en UTC.
  final DateTime startsAt;
  final DateTime endsAt;

  /// Tricycle du créneau.
  final VehicleInfo vehicle;
  final PlannedShiftStatus status;

  /// Seuls les créneaux à venir ou en cours (`PLANNED`, `STARTED`) sont montrés au chauffeur.
  bool get isShown => status == PlannedShiftStatus.planned || status == PlannedShiftStatus.started;

  /// Lit un `PlannedShift` ; `null` si un champ obligatoire manque ou est mal typé.
  static PlannedShift? tryParse(Object? json) {
    if (json is! Map<String, Object?>) return null;
    final Object? id = json['id'];
    final Object? startsAt = json['startsAt'];
    final Object? endsAt = json['endsAt'];
    final Object? status = json['status'];
    final VehicleInfo? vehicle = VehicleInfo.tryParse(json['vehicle']);
    if (id is! String || id.isEmpty || startsAt is! String || endsAt is! String) return null;
    if (status is! String || vehicle == null) return null;
    final DateTime? start = DateTime.tryParse(startsAt);
    final DateTime? end = DateTime.tryParse(endsAt);
    if (start == null || end == null) return null;
    return PlannedShift(
      id: id,
      startsAt: start.toUtc(),
      endsAt: end.toUtc(),
      vehicle: vehicle,
      status: PlannedShiftStatus.fromContract(status),
    );
  }

  /// Lit les créneaux d'une `PlannedShiftPage` ; `null` si la page n'a pas la forme du
  /// contrat (un seul créneau illisible suffit : rien n'est montré à moitié). Seule la
  /// première page est lue ; `nextCursor` est ignoré.
  static List<PlannedShift>? tryParsePage(Object? json) {
    if (json is! Map<String, Object?>) return null;
    final Object? items = json['items'];
    if (items is! List<Object?>) return null;
    final List<PlannedShift> shifts = <PlannedShift>[];
    for (final Object? item in items) {
      final PlannedShift? shift = PlannedShift.tryParse(item);
      if (shift == null) return null;
      shifts.add(shift);
    }
    return shifts;
  }
}
