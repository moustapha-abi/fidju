import '../offer/offer_models.dart' show OfferPaymentMethod;

/// Statut d'une course (`RideStatus` du contrat). Un statut inconnu de cette
/// version n'est pas deviné : la course est alors illisible.
enum RideStatus {
  requested('DEMANDEE'),
  searching('RECHERCHE'),
  operatorDispatch('DISPATCH_OPERATEUR'),
  accepted('ACCEPTEE'),
  onSite('SUR_PLACE'),
  inProgress('EN_COURSE'),
  completed('TERMINEE'),
  paid('PAYEE'),
  cancelled('ANNULEE');

  const RideStatus(this.wire);

  /// Valeur du contrat.
  final String wire;

  static RideStatus? fromWire(Object? value) {
    for (final RideStatus status in RideStatus.values) {
      if (status.wire == value) return status;
    }
    return null;
  }
}

/// Transition de la course que ces écrans peuvent demander au cœur.
enum RideAction {
  /// « Je suis arrivé » : `ACCEPTEE` vers `SUR_PLACE` (`markRideArrived`).
  arrive,

  /// « Démarrer la course » : `SUR_PLACE` vers `EN_COURSE` (`startRide`).
  start,

  /// « Terminer la course » : `EN_COURSE` vers `TERMINEE` (`completeRide`).
  complete,
}

/// Course vue par le chauffeur (`Ride` du contrat, vue `DRIVER`). Ne garde que ce
/// que les écrans « Vers le passager », « Sur place », « En course » et « Course
/// terminée » montrent : le contrat n'y sert pas l'identifiant du compte passager
/// (ADR 0069), et l'app ne le cherche pas.
class DriverRide {
  const DriverRide({
    required this.id,
    required this.status,
    this.passengerName,
    this.pickupLabel,
    this.pickupEtaSeconds,
    this.dropoffLabel,
    this.amountDueXof,
    this.paymentMethod,
    this.revision,
  });

  final String id;
  final RideStatus status;

  /// Nom du client tel que servi (`passenger.displayName`) ; `null` s'il n'est pas
  /// renseigné (course hélée, course de l'opérateur sans nom, course anonymisée).
  final String? passengerName;

  /// Libellé du lieu de prise en charge (`pickup.label`) ; `null` s'il manque
  /// (course anonymisée, lieu sans libellé).
  final String? pickupLabel;

  /// Temps d'arrivée estimé au départ, en secondes, calculé par le cœur
  /// (`pickupEtaSeconds`, de `ACCEPTEE` à `SUR_PLACE`).
  final int? pickupEtaSeconds;

  /// Libellé du lieu d'arrivée (`dropoff.label`) ; `null` si la destination n'est
  /// pas saisie (course hélée) ou sans libellé.
  final String? dropoffLabel;

  /// Montant dû en francs CFA entiers, tel que servi par le cœur (`amountDueXof`) ;
  /// jamais calculé par l'app.
  final int? amountDueXof;

  /// Mode de paiement prévu (`paymentMethod`) ; `null` s'il est inconnu de cette
  /// version.
  final OfferPaymentMethod? paymentMethod;

  /// Jeton d'ordre de la course (`revision`).
  final int? revision;

  /// Lit une `Ride` ; `null` si la valeur n'en est pas une (identifiant ou statut
  /// absent, mal typé ou inconnu).
  static DriverRide? tryParse(Object? json) {
    if (json is! Map<String, Object?>) return null;
    final Object? id = json['id'];
    final RideStatus? status = RideStatus.fromWire(json['status']);
    if (id is! String || id.isEmpty || status == null) return null;
    return DriverRide(
      id: id,
      status: status,
      passengerName: _text(_map(json['passenger'])?['displayName']),
      pickupLabel: _text(_map(json['pickup'])?['label']),
      pickupEtaSeconds: _seconds(json['pickupEtaSeconds']),
      dropoffLabel: _text(_map(json['dropoff'])?['label']),
      amountDueXof: _amount(json['amountDueXof']),
      paymentMethod: _method(json['paymentMethod']),
      revision: json['revision'] is int ? json['revision'] as int : null,
    );
  }

  static Map<String, Object?>? _map(Object? value) => value is Map<String, Object?> ? value : null;

  static String? _text(Object? value) {
    if (value is! String) return null;
    final String trimmed = value.trim();
    return trimmed.isEmpty ? null : trimmed;
  }

  static int? _amount(Object? value) => value is int && value >= 0 ? value : null;

  static OfferPaymentMethod? _method(Object? value) => switch (value) {
    'CASH' => OfferPaymentMethod.cash,
    'WAVE' => OfferPaymentMethod.wave,
    'ORANGE_MONEY' => OfferPaymentMethod.orangeMoney,
    _ => null,
  };

  static int? _seconds(Object? value) => value is int && value >= 0 ? value : null;
}

/// Raison d'un refus ou d'un échec, rangée pour l'interface : le texte vient du
/// fichier de traduction.
enum RideFailure {
  /// Aucune réponse du cœur à la lecture (coupure, délai dépassé).
  network,

  /// `404 RESOURCE_NOT_FOUND` : course inconnue ou qui n'est pas celle du chauffeur.
  notFound,

  /// `403` (rôle, compte désactivé, téléphone révoqué).
  forbidden,

  /// `401` ou aucune session ouverte : reconnexion nécessaire.
  sessionRequired,

  /// `409 INVALID_RIDE_TRANSITION` : la course n'est plus au statut attendu
  /// (annulée entre-temps, déjà passée à l'étape suivante).
  invalidTransition,

  /// `409 RIDE_NOT_ACTIVE` : course close ou pas encore attribuée.
  notActive,

  /// `422 DROPOFF_REQUIRED` : course hélée sans destination, que le cœur refuse de
  /// terminer.
  dropoffRequired,

  /// Autre refus du cœur (code inconnu de cette version, validation).
  refused,

  /// Réponse inattendue ou erreur interne : rien n'est affirmé.
  unexpected,
}
