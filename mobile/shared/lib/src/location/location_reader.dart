/// Autorisation de localisation, lue sans ouvrir de dialogue système.
enum LocationAccess {
  /// Accordée (« pendant l'utilisation » ou plus).
  granted,

  /// Pas encore accordée : le système peut encore poser la question.
  notGranted,

  /// Refusée pour de bon : seul le réglage de l'appareil peut la rendre.
  deniedForever,
}

/// Raison pour laquelle une lecture de position a échoué.
enum LocationFailure {
  /// L'autorisation manque ou a été retirée.
  denied,

  /// La localisation de l'appareil est coupée.
  serviceDisabled,

  /// Aucune position dans le temps donné.
  timeout,

  /// Toute autre cause.
  unknown,
}

/// Lecture de position qui a échoué. Ne porte aucune coordonnée.
class LocationReadException implements Exception {
  const LocationReadException(this.failure);

  final LocationFailure failure;

  @override
  String toString() => 'LocationReadException: ${failure.name}';
}

/// Position lue sur l'appareil. Aucune précision brute, aucune heure : seul ce
/// qu'il faut pour placer le départ (ADR 0068, point 6).
class LocationFix {
  const LocationFix({
    required this.latitude,
    required this.longitude,
    this.approximate = false,
    this.measuredAt,
  });

  /// Latitude en degrés décimaux.
  final double latitude;

  /// Longitude en degrés décimaux.
  final double longitude;

  /// Vrai si le téléphone ne donne qu'une position approximative (précision
  /// réduite choisie par le passager).
  final bool approximate;

  /// Heure de la mesure GPS, si l'appareil la donne (suivi des positions du chauffeur).
  final DateTime? measuredAt;

  /// Jamais de coordonnées dans un texte : une trace ou un journal ne doit pas
  /// pouvoir les reprendre.
  @override
  String toString() => 'LocationFix(…)';
}

/// Lecture de la position de l'appareil, derrière une interface pour que la
/// logique des écrans se teste sans GPS (ADR 0068, décision 2).
///
/// Lecture ponctuelle seulement : aucun flux, aucune lecture en arrière-plan.
/// Une implémentation n'écrit jamais la position dans un journal, un fichier ou
/// une adresse.
abstract interface class LocationReader {
  /// Autorisation actuelle, sans dialogue.
  Future<LocationAccess> checkAccess();

  /// Ouvre le dialogue système si l'autorisation peut encore être demandée,
  /// puis rend l'autorisation obtenue.
  Future<LocationAccess> requestAccess();

  /// Lit la position, avec une limite de temps.
  ///
  /// Lève [LocationReadException] si l'autorisation manque, si la localisation
  /// est coupée, si le délai est dépassé ou en cas d'autre échec.
  Future<LocationFix> read({required Duration timeLimit});

  /// Ouvre les réglages de l'app. Rend vrai si l'ouverture a eu lieu.
  Future<bool> openAppSettings();

  /// Ouvre les réglages de localisation de l'appareil. Rend vrai si l'ouverture a eu lieu.
  Future<bool> openLocationSettings();
}
