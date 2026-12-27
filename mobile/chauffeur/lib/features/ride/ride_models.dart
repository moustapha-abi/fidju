import 'package:flutter/foundation.dart' show immutable;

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

/// Statut du dernier paiement de la course (`PaymentStatus` du contrat, champ
/// `Ride.paymentStatus`). Une valeur inconnue de cette version n'est pas devinée : le
/// statut est alors lu comme absent.
enum RidePaymentStatus {
  pending('PENDING'),
  succeeded('SUCCEEDED'),
  failed('FAILED'),
  cancelled('CANCELLED'),
  expired('EXPIRED');

  const RidePaymentStatus(this.wire);

  /// Valeur du contrat.
  final String wire;

  static RidePaymentStatus? fromWire(Object? value) {
    for (final RidePaymentStatus status in RidePaymentStatus.values) {
      if (status.wire == value) return status;
    }
    return null;
  }
}

/// Étape du paiement Wave d'une course `TERMINEE` dont le mode prévu est Wave
/// (L1-PAY-02).
enum RideWaveStage {
  /// « Paiement Wave en attente » : aucun paiement refusé ni abandonné, et le délai
  /// d'attente du cœur n'est pas écoulé (ou le cœur n'en a fixé aucun).
  waiting,

  /// Le cœur dit le paiement refusé (`FAILED`) : le chauffeur encaisse en espèces.
  refused,

  /// Le cœur dit le paiement abandonné (`CANCELLED`) ou sa session expirée
  /// (`EXPIRED`) : le chauffeur encaisse en espèces.
  abandoned,

  /// L'échéance du cœur est atteinte sans paiement confirmé : le cœur n'a rien refusé,
  /// le paiement n'est simplement pas reçu. Le chauffeur encaisse en espèces.
  notReceived,
}

/// Étape du paiement Wave de [ride] à l'instant [now] ; `null` hors du paiement Wave
/// d'une course `TERMINEE` (course payée, mode espèces ou Orange Money, paiement déjà
/// réussi sans que la course soit `PAYEE`).
///
/// Tout vient du cœur : `paymentStatus` (dernier paiement) et
/// `mobilePaymentDeadlineAt` (échéance fixée par le cœur à la fin de la course). Aucune
/// durée n'est connue de l'app. Une échéance absente veut dire « sans échéance » (le
/// délai n'avait jamais été saisi), jamais « dépassée » : l'attente dure alors tant
/// que le cœur ne dit pas refusé ou abandonné.
RideWaveStage? waveStageOf(DriverRide ride, DateTime now) {
  if (ride.status != RideStatus.completed || ride.paymentMethod != OfferPaymentMethod.wave) {
    return null;
  }
  switch (ride.paymentStatus) {
    case RidePaymentStatus.failed:
      return RideWaveStage.refused;
    case RidePaymentStatus.cancelled:
    case RidePaymentStatus.expired:
      return RideWaveStage.abandoned;
    case RidePaymentStatus.succeeded:
      return null;
    case RidePaymentStatus.pending:
    case null:
      final DateTime? deadline = ride.mobilePaymentDeadlineAt;
      if (deadline != null && !now.isBefore(deadline)) return RideWaveStage.notReceived;
      return RideWaveStage.waiting;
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

/// Origine de la course (`Ride.origin`) : qui l'a créée.
enum RideOrigin {
  /// `APP` : commandée par le passager dans l'app.
  app,

  /// `OPERATEUR` : créée par l'opérateur au back-office.
  dispatcher,

  /// `HELEE` : prise au bord de la route par le chauffeur, sans passager de l'app.
  hailed;

  /// Lit l'origine du contrat ; `null` si elle est absente ou inconnue de cette version.
  static RideOrigin? fromWire(Object? value) => switch (value) {
    'APP' => RideOrigin.app,
    'OPERATEUR' => RideOrigin.dispatcher,
    'HELEE' => RideOrigin.hailed,
    _ => null,
  };
}

/// Règle unique : la course est-elle hélée ? Une origine connue du cœur ([origin]) prime sur le
/// drapeau [flag] posé par l'écran « Course hélée ». Sans origine (absente, inconnue de cette
/// version, course pas encore lue), le drapeau décide, et sans drapeau la course n'est pas
/// tenue pour hélée (comportement d'avant `Ride.origin`).
bool isHailedOrigin(RideOrigin? origin, {bool flag = false}) =>
    origin == null ? flag : origin == RideOrigin.hailed;

/// Qui a annulé la course, quand c'est le passager ou un opérateur (L1-RID-04, proposition 60
/// du design, choix 2). Tout autre rôle (chauffeur, gestionnaire de flotte, support,
/// administrateur, système), un rôle inconnu de cette version ou une donnée absente ou
/// illisible ne donnent aucune valeur : l'écran garde alors sa phrase générale.
enum RideCancelAuthor {
  /// `cancellation.cancelledBy.role` vaut `PASSENGER`.
  passenger,

  /// `cancellation.cancelledBy.role` vaut `OPERATOR`.
  operator;

  /// Lit le seul rôle de l'auteur dans `Ride.cancellation`. Le motif (`reason`), l'heure, le
  /// statut de départ et l'identifiant de l'auteur ne sont jamais lus : aucune donnée
  /// personnelle n'est gardée (conformité, ADR 0084).
  static RideCancelAuthor? fromCancellation(Object? cancellation) {
    if (cancellation is! Map<String, Object?>) return null;
    final Object? actor = cancellation['cancelledBy'];
    if (actor is! Map<String, Object?>) return null;
    return switch (actor['role']) {
      'PASSENGER' => RideCancelAuthor.passenger,
      'OPERATOR' => RideCancelAuthor.operator,
      _ => null,
    };
  }
}

/// Point WGS84 d'un lieu de la course (`Point` du contrat). Gardé en mémoire seulement ;
/// [toString] ne donne aucune coordonnée (journaux, rapports d'erreur).
@immutable
class RidePoint {
  const RidePoint({required this.lat, required this.lng});

  final double lat;
  final double lng;

  /// Lit `{lat, lng}` ; `null` si la valeur est absente, mal typée, non finie ou hors des
  /// bornes du contrat. Rien n'est deviné ni ramené dans les bornes.
  static RidePoint? tryParse(Object? json) {
    if (json is! Map<String, Object?>) return null;
    final Object? lat = json['lat'];
    final Object? lng = json['lng'];
    if (lat is! num || lng is! num || !lat.isFinite || !lng.isFinite) return null;
    if (lat.abs() > 90 || lng.abs() > 180) return null;
    return RidePoint(lat: lat.toDouble(), lng: lng.toDouble());
  }

  @override
  bool operator ==(Object other) => other is RidePoint && other.lat == lat && other.lng == lng;

  @override
  int get hashCode => Object.hash(lat, lng);

  @override
  String toString() => 'RidePoint(coordonnées masquées)';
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
    RidePoint? pickupPoint,
    this.pickupEtaSeconds,
    this.dropoffLabel,
    this.amountDueXof,
    this.paymentMethod,
    this.paymentStatus,
    this.mobilePaymentDeadlineAt,
    this.revision,
    this.origin,
    this.cancelledBy,
    this.completedAt,
  }) : pickupPoint = status == RideStatus.accepted ? pickupPoint : null;

  final String id;
  final RideStatus status;

  /// Nom du client tel que servi (`passenger.displayName`) ; `null` s'il n'est pas
  /// renseigné (course hélée, course de l'opérateur sans nom, course anonymisée).
  final String? passengerName;

  /// Libellé du lieu de prise en charge (`pickup.label`) ; `null` s'il manque
  /// (course anonymisée, lieu sans libellé).
  final String? pickupLabel;

  /// Point de prise en charge (`pickup.point`), pour la carte de « Vers le passager » ;
  /// `null` s'il est absent ou illisible (course anonymisée) : aucune carte. Gardé au seul
  /// statut `ACCEPTEE` : à tout autre statut le constructeur l'écarte, copies comprises.
  final RidePoint? pickupPoint;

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

  /// Statut du dernier paiement (`paymentStatus`) ; `null` si aucun paiement n'a été
  /// lancé (ou valeur inconnue de cette version).
  final RidePaymentStatus? paymentStatus;

  /// Échéance du délai d'attente du paiement mobile (`mobilePaymentDeadlineAt`), en
  /// UTC, fixée par le cœur à la fin de la course ; `null` sans échéance.
  final DateTime? mobilePaymentDeadlineAt;

  /// Jeton d'ordre de la course (`revision`).
  final int? revision;

  /// Origine de la course (`origin`) ; `null` si elle est absente ou inconnue de cette
  /// version.
  final RideOrigin? origin;

  /// Auteur de l'annulation quand c'est le passager ou un opérateur ; `null` sinon (autre
  /// rôle, rôle inconnu, course non annulée, donnée absente ou illisible).
  final RideCancelAuthor? cancelledBy;

  /// Heure de fin de la course (`completedAt`), en UTC ; `null` si le cœur ne la sert pas
  /// (course pas terminée, donnée absente ou illisible).
  final DateTime? completedAt;

  /// Le chauffeur peut signaler le passager de cette course (L1-SAF-02) : seulement si son
  /// origine est connue et n'est pas `HELEE`. Origine absente ou inconnue : non.
  bool get passengerReportable => origin == RideOrigin.app || origin == RideOrigin.dispatcher;

  /// Cette course, avec l'origine de [known] si elle n'en porte pas : un message direct peut
  /// arriver sans `origin`, la course déjà connue (même `id`) la garde alors. Même règle pour
  /// l'auteur de l'annulation, entre deux états `ANNULEE` de la même course.
  DriverRide keepingOriginOf(DriverRide? known) {
    if (known == null || known.id != id) return this;
    final RideOrigin? keptOrigin = origin == null ? known.origin : null;
    final RideCancelAuthor? keptAuthor =
        cancelledBy == null &&
            status == RideStatus.cancelled &&
            known.status == RideStatus.cancelled
        ? known.cancelledBy
        : null;
    if (keptOrigin == null && keptAuthor == null) return this;
    return DriverRide(
      id: id,
      status: status,
      passengerName: passengerName,
      pickupLabel: pickupLabel,
      pickupPoint: pickupPoint,
      pickupEtaSeconds: pickupEtaSeconds,
      dropoffLabel: dropoffLabel,
      amountDueXof: amountDueXof,
      paymentMethod: paymentMethod,
      paymentStatus: paymentStatus,
      mobilePaymentDeadlineAt: mobilePaymentDeadlineAt,
      revision: revision,
      origin: origin ?? keptOrigin,
      cancelledBy: cancelledBy ?? keptAuthor,
      completedAt: completedAt,
    );
  }

  /// La même course au statut `PAYEE` : un paiement vient d'être enregistré par le cœur.
  /// Le jeton d'ordre est gardé : la prochaine lecture du cœur, plus récente, la remplace.
  DriverRide asPaid() => DriverRide(
    id: id,
    status: RideStatus.paid,
    passengerName: passengerName,
    pickupLabel: pickupLabel,
    pickupPoint: pickupPoint,
    pickupEtaSeconds: pickupEtaSeconds,
    dropoffLabel: dropoffLabel,
    amountDueXof: amountDueXof,
    paymentMethod: paymentMethod,
    paymentStatus: paymentStatus,
    mobilePaymentDeadlineAt: mobilePaymentDeadlineAt,
    revision: revision,
    origin: origin,
    cancelledBy: cancelledBy,
    completedAt: completedAt,
  );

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
      pickupPoint: RidePoint.tryParse(_map(json['pickup'])?['point']),
      pickupEtaSeconds: _seconds(json['pickupEtaSeconds']),
      dropoffLabel: _text(_map(json['dropoff'])?['label']),
      amountDueXof: _amount(json['amountDueXof']),
      paymentMethod: _method(json['paymentMethod']),
      paymentStatus: RidePaymentStatus.fromWire(json['paymentStatus']),
      mobilePaymentDeadlineAt: _instant(json['mobilePaymentDeadlineAt']),
      revision: json['revision'] is int ? json['revision'] as int : null,
      origin: RideOrigin.fromWire(json['origin']),
      cancelledBy: RideCancelAuthor.fromCancellation(json['cancellation']),
      completedAt: _instant(json['completedAt']),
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

  static DateTime? _instant(Object? value) =>
      value is String ? DateTime.tryParse(value)?.toUtc() : null;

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
