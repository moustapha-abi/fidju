import '../destination/landmark.dart';
import '../order/order_models.dart';
import '../price/price_providers.dart';

/// Étape du suivi que montre l'écran, déduite du statut de la course.
enum TrackingStage {
  /// `DEMANDEE` et `RECHERCHE` : pas de chauffeur encore, la recherche continue.
  searching,

  /// `DISPATCH_OPERATEUR` : aucun tricycle libre, un opérateur attribue la course.
  operatorDispatch,

  /// `ACCEPTEE` : le chauffeur vient chercher le passager.
  accepted,

  /// `SUR_PLACE` : le chauffeur est au départ.
  arrived,

  /// `EN_COURSE` : le passager est à bord.
  inProgress,

  /// `TERMINEE` : arrivée, montant dû, pas encore payée (ADR 0009).
  completed,

  /// `PAYEE` : payée.
  paid,

  /// `ANNULEE`.
  cancelled,

  /// Statut que cette version de l'app ne connaît pas.
  unknown,
}

/// Qui a annulé la course, quand ce n'est ni le passager ni un rôle que l'écran
/// nomme (L1-RID-04, ADR 0084 décision 3). Le passager, un autre rôle, un rôle
/// inconnu ou une donnée absente ou illisible ne donnent aucune valeur : l'écran
/// reste celui d'une annulation sans auteur.
enum CancellationAuthor {
  /// `cancellation.cancelledBy.role` vaut `DRIVER`.
  driver,

  /// `cancellation.cancelledBy.role` vaut `OPERATOR`.
  operator,
}

/// Chauffeur de la course tel que le contrat le sert au passager
/// (`DriverSummary`) : le prénom et la note seulement. Le numéro à appeler n'est
/// pas repris ici.
class TrackedDriver {
  /// Crée un chauffeur.
  const TrackedDriver({required this.firstName, this.averageRating});

  /// Lit un `DriverSummary`. Lève une [FormatException] sans prénom.
  factory TrackedDriver.fromJson(Map<String, Object?> json) {
    final Object? name = json['firstName'];
    if (name is! String || name.trim().isEmpty) throw const FormatException('prénom absent');
    final Object? rating = json['averageRating'];
    return TrackedDriver(
      firstName: name.trim(),
      // Un champ absent vaut `null` (contrat). La valeur est gardée telle que le
      // cœur l'a calculée : l'app ne la recalcule ni ne l'arrondit (ADR 0033).
      averageRating: rating is num ? rating.toDouble() : null,
    );
  }

  /// Prénom du chauffeur.
  final String firstName;

  /// Note moyenne du serveur ; `null` sous le seuil de 5 notes ou hors des
  /// statuts `ACCEPTEE`, `SUR_PLACE` et `EN_COURSE`.
  final double? averageRating;
}

/// Véhicule de la course (`VehicleSummary`).
class TrackedVehicle {
  /// Crée un véhicule.
  const TrackedVehicle({required this.plateNumber, this.fleetNumber});

  /// Lit un `VehicleSummary`. Lève une [FormatException] sans plaque.
  factory TrackedVehicle.fromJson(Map<String, Object?> json) {
    final Object? plate = json['plateNumber'];
    if (plate is! String || plate.trim().isEmpty) throw const FormatException('plaque absente');
    final Object? fleet = json['fleetNumber'];
    return TrackedVehicle(
      plateNumber: plate.trim(),
      fleetNumber: fleet is String && fleet.trim().isNotEmpty ? fleet.trim() : null,
    );
  }

  /// Plaque d'immatriculation.
  final String plateNumber;

  /// Numéro du tricycle dans la flotte, quand il est servi.
  final String? fleetNumber;
}

/// Course suivie par le passager (schéma `Ride`), réduite à ce que le suivi
/// affiche. Les montants sont des francs CFA entiers (XOF).
class TrackedRide {
  /// Crée une course suivie.
  const TrackedRide({
    required this.id,
    required this.status,
    required this.revision,
    required this.amountDueXof,
    required this.paymentMethod,
    this.destinationName,
    this.pickupName,
    this.pickupPoint,
    this.dropoffPoint,
    this.driver,
    this.vehicle,
    this.anonymized = false,
    this.cancelledBy,
    this.mobilePaymentDeadlineAt,
  });

  /// Course créée ou retrouvée, avant la première relecture : sa révision vaut 0,
  /// toute lecture du cœur la remplace.
  factory TrackedRide.fromPlaced(PlacedRide ride) => TrackedRide(
    id: ride.id,
    status: ride.status,
    revision: 0,
    amountDueXof: ride.amountDueXof,
    paymentMethod: ride.paymentMethod,
    destinationName: ride.destinationName,
  );

  /// Lit la réponse de `getRide`. Lève une [FormatException] si un champ requis
  /// manque ou n'a pas le bon type.
  ///
  /// Une course anonymisée (`anonymizedAt` renseigné) n'a plus de départ et son
  /// arrivée vaut `null` : le nom de l'arrivée reste absent, sans erreur. Un
  /// chauffeur ou un véhicule illisible est ignoré plutôt que de perdre le statut.
  factory TrackedRide.fromJson(Object? json) {
    if (json is! Map<String, Object?>) throw const FormatException('course invalide');
    final Object? id = json['id'];
    final Object? status = json['status'];
    final Object? revision = json['revision'];
    final Object? due = json['amountDueXof'];
    if (id is! String || id.isEmpty) throw const FormatException('identifiant absent');
    if (status is! String || status.isEmpty) throw const FormatException('statut absent');
    if (revision is! int || revision < 0) throw const FormatException('révision invalide');
    if (due is! int || due < 0) throw const FormatException('montant invalide');
    final PassengerPaymentMethod? payment = PassengerPaymentMethod.fromApi(json['paymentMethod']);
    if (payment == null) throw const FormatException('mode de paiement inattendu');
    final Object? dropoff = json['dropoff'];
    final Object? label = dropoff is Map<String, Object?> ? dropoff['label'] : null;
    final Object? pickup = json['pickup'];
    final Object? pickupLabel = pickup is Map<String, Object?> ? pickup['label'] : null;
    return TrackedRide(
      id: id,
      status: status,
      revision: revision,
      amountDueXof: due,
      paymentMethod: payment,
      destinationName: label is String && label.isNotEmpty ? label : null,
      pickupName: pickupLabel is String && pickupLabel.trim().isNotEmpty ? pickupLabel.trim() : null,
      pickupPoint: _readPlacePoint(pickup),
      dropoffPoint: _readPlacePoint(dropoff),
      driver: _readDriver(json['driver']),
      vehicle: _readVehicle(json['vehicle']),
      anonymized: json['anonymizedAt'] != null,
      cancelledBy: _readCancelledBy(json['cancellation']),
      mobilePaymentDeadlineAt: _readInstant(json['mobilePaymentDeadlineAt']),
    );
  }

  /// Instant du contrat (UTC) ; `null` s'il est absent ou illisible.
  static DateTime? _readInstant(Object? value) =>
      value is String ? DateTime.tryParse(value)?.toUtc() : null;

  /// Lit le seul rôle de l'auteur de l'annulation. Le motif (`reason`) et le reste de
  /// `cancellation` ne sont jamais lus. Tout ce qui n'est pas `DRIVER` ou `OPERATOR`,
  /// ou qui est illisible, vaut `null`, sans erreur.
  static CancellationAuthor? _readCancelledBy(Object? cancellation) {
    if (cancellation is! Map<String, Object?>) return null;
    final Object? actor = cancellation['cancelledBy'];
    if (actor is! Map<String, Object?>) return null;
    return switch (actor['role']) {
      'DRIVER' => CancellationAuthor.driver,
      'OPERATOR' => CancellationAuthor.operator,
      _ => null,
    };
  }

  /// Point d'un `Place` du contrat ; `null` si le lieu est absent (course anonymisée, course
  /// hélée sans destination) ou si son point est illisible : la carte se passe alors du repère.
  static GeoPoint? _readPlacePoint(Object? place) {
    if (place is! Map<String, Object?>) return null;
    try {
      return GeoPoint.fromJson(place['point']);
    } on FormatException {
      return null;
    }
  }

  static TrackedDriver? _readDriver(Object? json) {
    if (json is! Map<String, Object?>) return null;
    try {
      return TrackedDriver.fromJson(json);
    } on FormatException {
      return null;
    }
  }

  static TrackedVehicle? _readVehicle(Object? json) {
    if (json is! Map<String, Object?>) return null;
    try {
      return TrackedVehicle.fromJson(json);
    } on FormatException {
      return null;
    }
  }

  /// Échéance du délai d'attente du paiement mobile (`Ride.mobilePaymentDeadlineAt`), en UTC ;
  /// `null` hors d'une course terminée en mode mobile ou sans délai saisi. Jamais affichée
  /// (proposition 77, choix 6).
  final DateTime? mobilePaymentDeadlineAt;

  /// Identifiant de la course.
  final String id;

  /// Statut du cœur.
  final String status;

  /// Jeton d'ordre : un état dont la révision n'est pas plus grande que celle déjà
  /// appliquée est ignoré (contrat, `Ride.revision`).
  final int revision;

  /// Montant dû, en francs CFA entiers (prix annoncé moins la réduction).
  final int amountDueXof;

  /// Mode de paiement annoncé.
  final PassengerPaymentMethod paymentMethod;

  /// Nom de l'arrivée ; `null` quand le cœur n'en rend pas (course hélée,
  /// anonymisée).
  final String? destinationName;

  /// Libellé du départ ; `null` quand le cœur n'en rend pas (course anonymisée).
  final String? pickupName;

  /// Point de départ, pour le repère de la carte ; `null` si absent (course anonymisée).
  /// Gardé en mémoire seulement, comme tout le suivi.
  final GeoPoint? pickupPoint;

  /// Point d'arrivée, pour le repère de la carte ; `null` si absent (course hélée sans
  /// destination, course anonymisée).
  final GeoPoint? dropoffPoint;

  /// Chauffeur, quand le cœur le sert.
  final TrackedDriver? driver;

  /// Véhicule, quand le cœur le sert.
  final TrackedVehicle? vehicle;

  /// Vrai pour une course anonymisée (`anonymizedAt` renseigné).
  final bool anonymized;

  /// Auteur de l'annulation quand c'est le chauffeur ou un opérateur ; `null`
  /// sinon (passager, autre rôle, donnée absente ou illisible). Une course anonymisée
  /// garde son auteur (contrat, `Ride` : seul le motif est effacé).
  final CancellationAuthor? cancelledBy;

  /// Étape à montrer.
  TrackingStage get stage => switch (status) {
    'DEMANDEE' || 'RECHERCHE' => TrackingStage.searching,
    'DISPATCH_OPERATEUR' => TrackingStage.operatorDispatch,
    'ACCEPTEE' => TrackingStage.accepted,
    'SUR_PLACE' => TrackingStage.arrived,
    'EN_COURSE' => TrackingStage.inProgress,
    'TERMINEE' => TrackingStage.completed,
    'PAYEE' => TrackingStage.paid,
    'ANNULEE' => TrackingStage.cancelled,
    _ => TrackingStage.unknown,
  };

  /// Vrai quand plus aucun changement n'est attendu : `PAYEE` ou `ANNULEE`.
  bool get isClosed => stage == TrackingStage.paid || stage == TrackingStage.cancelled;

  /// Vrai de `ACCEPTEE` à `EN_COURSE` : seuls statuts où le cœur publie la position du
  /// chauffeur au passager (`docs/api/websocket.md`, section 3.5).
  bool get hasDriverPosition =>
      stage == TrackingStage.accepted ||
      stage == TrackingStage.arrived ||
      stage == TrackingStage.inProgress;

  /// Repère de la carte : le départ jusqu'à la prise en charge, l'arrivée ensuite (maquette
  /// `p_suivi`) ; `null` s'il n'est pas servi.
  GeoPoint? get mapTargetPoint =>
      stage == TrackingStage.inProgress ? dropoffPoint : pickupPoint;

  /// Libellé du repère de la carte, quand il est servi.
  String? get mapTargetName => stage == TrackingStage.inProgress ? destinationName : pickupName;

  @override
  String toString() => 'TrackedRide($status)';
}

/// Pourquoi une relecture de la course (`getRide`) a échoué.
enum TrackingFailureKind {
  /// Aucun réseau : le dernier état connu reste affiché, la relecture continue.
  offline,

  /// Délai dépassé, panne du serveur ou réponse illisible : la relecture continue.
  failed,

  /// `429` : la relecture est espacée.
  rateLimited,

  /// `401` définitif : la session n'est plus valable (le renouvellement a échoué).
  sessionExpired,

  /// `403 ACCOUNT_DISABLED` : compte désactivé.
  accountDisabled,

  /// Autre `403` : la course n'est pas celle de ce compte. Définitif.
  forbidden,

  /// `404` : course introuvable (supprimée à l'échéance légale). Définitif.
  notFound,
}

/// Échec d'une relecture, classé pour le suivi. Ne reprend aucune donnée de la course.
class TrackingFailure implements Exception {
  /// Crée un échec.
  const TrackingFailure(this.kind);

  /// Cause.
  final TrackingFailureKind kind;

  /// Vrai quand relire ne sert plus à rien : la relecture s'arrête.
  bool get isFinal =>
      kind == TrackingFailureKind.sessionExpired ||
      kind == TrackingFailureKind.accountDisabled ||
      kind == TrackingFailureKind.forbidden ||
      kind == TrackingFailureKind.notFound;

  @override
  String toString() => 'TrackingFailure(${kind.name})';
}

/// Note du serveur écrite à la française : la valeur reçue, avec une virgule
/// (`4.8` donne `4,8`, `5.0` donne `5,0`). Aucun calcul ni arrondi : le cœur
/// envoie déjà une décimale (ADR 0033).
String formatRating(double rating) => rating.toString().replaceAll('.', ',');
