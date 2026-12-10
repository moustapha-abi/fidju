/// Statut d'une proposition (`DispatchOfferStatus` du contrat).
enum OfferStatus { pending, accepted, declined, expired, withdrawn }

/// Mode de paiement annoncé (`PaymentMethod` du contrat).
enum OfferPaymentMethod { cash, wave, orangeMoney }

/// Lieu de départ ou d'arrivée (`Place` du contrat). Seul le libellé lisible
/// sert à l'écran : aucune carte n'est dessinée dans cette partie.
class OfferPlace {
  const OfferPlace({this.label});

  /// Libellé lisible (quartier, repère, adresse) ; `null` s'il n'est pas servi.
  final String? label;

  /// Lit un `Place` ; `null` si la valeur n'en est pas un (le point est obligatoire).
  static OfferPlace? tryParse(Object? json) {
    if (json is! Map<String, Object?>) return null;
    if (json['point'] is! Map<String, Object?>) return null;
    final Object? label = json['label'];
    return OfferPlace(label: label is String && label.trim().isNotEmpty ? label.trim() : null);
  }
}

/// Proposition de course faite au chauffeur (`DispatchOffer` du contrat).
///
/// Le modèle ne garde que ce que l'écran montre : la proposition ne porte ni le
/// numéro ni l'identifiant du passager (ADR 0019, ADR 0069) et ce modèle n'en
/// lit aucun, même si le serveur en envoyait un.
class DispatchOffer {
  const DispatchOffer({
    required this.id,
    required this.rideId,
    required this.status,
    required this.attempt,
    required this.pickup,
    this.dropoff,
    this.announcedPriceXof,
    this.amountDueXof,
    this.paymentMethod,
    this.pickupEtaSeconds,
    this.pickupDistanceMeters,
    required this.offeredAt,
    required this.expiresAt,
  });

  final String id;
  final String rideId;
  final OfferStatus status;

  /// Rang de la proposition pour cette course.
  final int attempt;
  final OfferPlace pickup;
  final OfferPlace? dropoff;
  final int? announcedPriceXof;

  /// Montant dû après réduction promotionnelle.
  final int? amountDueXof;
  final OfferPaymentMethod? paymentMethod;

  /// Temps d'arrivée estimé du chauffeur au départ.
  final int? pickupEtaSeconds;
  final int? pickupDistanceMeters;

  /// Heures du contrat, en UTC.
  final DateTime offeredAt;

  /// Fin du délai de réponse : la barre de temps restant se calcule dessus.
  final DateTime expiresAt;

  /// Montant montré au chauffeur : le montant dû s'il est servi, sinon le prix annoncé.
  int? get priceXof => amountDueXof ?? announcedPriceXof;

  /// Durée totale du délai de réponse, d'après le contrat (jamais un chiffre écrit ici).
  Duration get window => expiresAt.difference(offeredAt);

  /// Lit un `DispatchOffer` ; `null` si la valeur n'en est pas un (champ obligatoire
  /// absent ou mal typé).
  static DispatchOffer? tryParse(Object? json) {
    if (json is! Map<String, Object?>) return null;
    final Object? id = json['id'];
    final Object? rideId = json['rideId'];
    final OfferStatus? status = _status(json['status']);
    final Object? attempt = json['attempt'];
    final OfferPlace? pickup = OfferPlace.tryParse(json['pickup']);
    final Object? offeredAt = json['offeredAt'];
    final Object? expiresAt = json['expiresAt'];
    if (id is! String || id.isEmpty || rideId is! String || rideId.isEmpty) return null;
    if (status == null || attempt is! int || pickup == null) return null;
    if (offeredAt is! String || expiresAt is! String) return null;
    final DateTime? offered = DateTime.tryParse(offeredAt);
    final DateTime? expires = DateTime.tryParse(expiresAt);
    if (offered == null || expires == null) return null;
    return DispatchOffer(
      id: id,
      rideId: rideId,
      status: status,
      attempt: attempt,
      pickup: pickup,
      dropoff: OfferPlace.tryParse(json['dropoff']),
      announcedPriceXof: _nonNegative(json['announcedPriceXof']),
      amountDueXof: _nonNegative(json['amountDueXof']),
      paymentMethod: _method(json['paymentMethod']),
      pickupEtaSeconds: _nonNegative(json['pickupEtaSeconds']),
      pickupDistanceMeters: _nonNegative(json['pickupDistanceMeters']),
      offeredAt: offered.toUtc(),
      expiresAt: expires.toUtc(),
    );
  }

  static int? _nonNegative(Object? value) => value is int && value >= 0 ? value : null;

  static OfferStatus? _status(Object? value) => switch (value) {
    'PENDING' => OfferStatus.pending,
    'ACCEPTED' => OfferStatus.accepted,
    'DECLINED' => OfferStatus.declined,
    'EXPIRED' => OfferStatus.expired,
    'WITHDRAWN' => OfferStatus.withdrawn,
    _ => null,
  };

  static OfferPaymentMethod? _method(Object? value) => switch (value) {
    'CASH' => OfferPaymentMethod.cash,
    'WAVE' => OfferPaymentMethod.wave,
    'ORANGE_MONEY' => OfferPaymentMethod.orangeMoney,
    _ => null,
  };
}

/// Proposition lue par `getCurrentDispatchOffer`, avec l'heure du serveur à la
/// réponse (en-tête `Date`) quand elle est lisible : le temps restant se calcule
/// d'après elle, pas d'après l'horloge du téléphone seule.
class CurrentOffer {
  const CurrentOffer({required this.offer, this.serverTime});

  final DispatchOffer offer;

  /// Heure du serveur à la réponse, en UTC ; `null` si l'en-tête manque.
  final DateTime? serverTime;
}

/// Geste du chauffeur sur la proposition.
enum OfferGesture { accept, decline }

/// Pourquoi une réponse n'est pas prise en compte, d'après les codes du contrat.
enum OfferFailure {
  /// `409 OFFER_EXPIRED` : l'échéance est atteinte.
  expired,

  /// `409 OFFER_ALREADY_ANSWERED` : déjà acceptée, refusée ou retirée.
  alreadyAnswered,

  /// `409 DRIVER_NOT_AVAILABLE` : la proposition reste en attente jusqu'à son échéance.
  driverNotAvailable,

  /// `404 RESOURCE_NOT_FOUND` : proposition inconnue de ce chauffeur et de ce téléphone.
  notFound,

  /// `401` : session absente ou expirée.
  sessionRequired,

  /// `403` : ce téléphone ou ce compte n'a pas le droit de répondre.
  forbidden,

  /// Le cœur est en panne passagère ou occupé : renvoyer avec la même clé.
  serverBusy,

  /// `409 IDEMPOTENCY_REQUEST_IN_PROGRESS` : une requête de même clé est en cours de
  /// traitement ; la réponse n'est pas perdue, le cœur la traite.
  inProgress,

  /// Autre refus du cœur, ou code inconnu de cette version.
  refused,

  /// Erreur interne ou réponse hors du contrat.
  unexpected,
}

/// Fin d'une proposition, transmise à l'écran Disponible qui écrit le message.
enum OfferOutcome {
  /// Aucune proposition en attente.
  none,

  /// Le chauffeur a refusé.
  declined,

  /// Le délai de réponse est écoulé.
  expired,

  /// Déjà traitée, retirée ou inconnue : plus disponible.
  unavailable,

  /// Le chauffeur vient d'annuler la course que le cœur lui avait attribuée
  /// (L1-RID-04) : message de retour à Disponible.
  rideCancelled,
}
