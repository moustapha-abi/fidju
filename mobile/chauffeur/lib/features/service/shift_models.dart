/// Véhicule du téléphone (`VehicleSummary` du contrat).
class VehicleInfo {
  const VehicleInfo({required this.plateNumber, this.fleetNumber});

  final String plateNumber;

  /// Numéro de parc, par exemple « 02 » ; absent pour certains véhicules.
  final String? fleetNumber;

  /// Lit un `VehicleSummary` ; `null` si la valeur n'en est pas un.
  static VehicleInfo? tryParse(Object? json) {
    if (json is! Map<String, Object?>) return null;
    final Object? plate = json['plateNumber'];
    if (plate is! String || plate.isEmpty) return null;
    final Object? fleet = json['fleetNumber'];
    return VehicleInfo(
      plateNumber: plate,
      fleetNumber: fleet is String && fleet.isNotEmpty ? fleet : null,
    );
  }
}

/// Service ouvert (`Shift` du contrat, statut `OPEN`).
class Shift {
  const Shift({
    required this.id,
    required this.startedAt,
    required this.vehicle,
    required this.startOdometerKm,
    this.currentRideId,
    this.waveQrPaymentEnabled = false,
  });

  final String id;

  /// Heure d'ouverture, en UTC.
  final DateTime startedAt;
  final VehicleInfo vehicle;
  final int startOdometerKm;

  /// Course `ACCEPTEE`, `SUR_PLACE` ou `EN_COURSE` du chauffeur (`Shift.currentRideId`,
  /// contrat 3.23.0), lue par `getCurrentShift` pour reprendre la course après un
  /// redémarrage. `null` sans course dans ces statuts, et pour un champ absent (cœur plus
  /// ancien que 3.23.0) ou illisible : l'app suit alors le chemin des propositions.
  final String? currentRideId;

  /// Réglage du cœur « paiement Wave par QR fixe actif » à la lecture du service
  /// (`Shift.waveQrPaymentEnabled`, contrat 3.26.0, ADR 0089). Rendu par `getCurrentShift` et
  /// `openShift`. Absent, `null`, `false` ou illisible : `false`, le bouton « Paiement par
  /// Wave » n'est pas offert. Aucun message n'annonce un changement du réglage : le refus
  /// `422 PAYMENT_PROVIDER_NOT_AVAILABLE` de la déclaration fait foi si la valeur est périmée.
  final bool waveQrPaymentEnabled;

  /// Lit un `Shift` ouvert ; `null` si la valeur n'en est pas un (statut autre
  /// que `OPEN`, champ obligatoire absent ou mal typé).
  static Shift? tryParse(Object? json) {
    if (json is! Map<String, Object?>) return null;
    final Object? id = json['id'];
    final Object? status = json['status'];
    final Object? startedAt = json['startedAt'];
    final Object? odometer = json['startOdometerKm'];
    final VehicleInfo? vehicle = VehicleInfo.tryParse(json['vehicle']);
    if (id is! String || id.isEmpty || status != 'OPEN' || startedAt is! String) return null;
    final DateTime? started = DateTime.tryParse(startedAt);
    if (started == null || vehicle == null || odometer is! int) return null;
    return Shift(
      id: id,
      startedAt: started.toUtc(),
      vehicle: vehicle,
      startOdometerKm: odometer,
      currentRideId: _rideId(json['currentRideId']),
      // Seul un booléen `true` active : tout autre contenu vaut « inactif » (ADR 0089).
      waveQrPaymentEnabled: json['waveQrPaymentEnabled'] == true,
    );
  }

  static String? _rideId(Object? value) => value is String && value.isNotEmpty ? value : null;
}

/// Ce que la configuration de la tablette dit du véhicule (`TabletReportingConfig`).
class TabletInfo {
  const TabletInfo({this.vehicle, this.lastOdometerKm});

  /// Véhicule associé ; `null` si le téléphone n'est associé à aucun véhicule.
  final VehicleInfo? vehicle;

  /// Dernier relevé valide du véhicule ; `null` s'il n'y en a aucun.
  final int? lastOdometerKm;

  /// Lit la réponse de `getTabletReportingConfig`. Une clé absente vaut `null`
  /// (règle du contrat) ; les cadences d'envoi sont ignorées ici.
  static TabletInfo fromJson(Object? json) {
    if (json is! Map<String, Object?>) return const TabletInfo();
    final Object? last = json['lastOdometerKm'];
    return TabletInfo(
      vehicle: VehicleInfo.tryParse(json['vehicle']),
      lastOdometerKm: last is int && last >= 0 ? last : null,
    );
  }
}

/// Ce que l'app sait au démarrage de l'écran de service.
class ServiceContext {
  const ServiceContext({this.openShift, this.tablet = const TabletInfo()});

  /// Service déjà ouvert (retrouvé après un redémarrage), sinon `null`.
  final Shift? openShift;
  final TabletInfo tablet;
}

/// Raison d'un refus ou d'un échec, rangée pour l'interface (le texte vient du
/// fichier de traduction).
enum ServiceFailure {
  /// Validation sans aucun chiffre saisi (contrôle local, rien n'est envoyé).
  odometerMissing,

  /// Le cœur refuse : relevé inférieur au dernier (`422 ODOMETER_INVALID`).
  odometerInvalid,

  /// `409 SHIFT_ALREADY_OPEN`.
  shiftAlreadyOpen,

  /// `409 VEHICLE_IN_SHIFT`.
  vehicleInShift,

  /// `409 VEHICLE_NOT_AVAILABLE`.
  vehicleNotAvailable,

  /// `409 TABLET_NOT_ASSOCIATED`.
  tabletNotAssociated,

  /// `403 TABLET_REVOKED` ou `403 TABLET_IDENTITY_REQUIRED`.
  tabletRefused,

  /// `403 ACCOUNT_DISABLED`.
  accountDisabled,

  /// `401` ou aucune session ouverte : reconnexion nécessaire.
  sessionRequired,

  /// Autre refus du cœur (code inconnu de cette version, validation).
  refused,

  /// Réponse inattendue ou erreur interne : rien n'est affirmé.
  unexpected,
}
