import '../price/price_providers.dart';

/// Pourquoi une commande n'a pas abouti.
enum OrderFailureKind {
  /// Aucun réseau : la commande n'est pas partie. Renvoi avec la même clé.
  offline,

  /// Délai dépassé, panne du serveur ou réponse illisible : le cœur a peut-être
  /// reçu la commande. Renvoi avec la même clé, qui rend la course déjà créée
  /// au lieu d'en créer une seconde.
  failed,

  /// Trop de demandes ou commande identique encore en traitement
  /// (`429`, `409 IDEMPOTENCY_REQUEST_IN_PROGRESS`). Renvoi avec la même clé.
  busy,

  /// `409 PASSENGER_RIDE_ALREADY_OPEN` : une course est déjà ouverte (ADR 0069).
  /// Définitif : une nouvelle commande part avec une nouvelle clé.
  rideAlreadyOpen,

  /// `422 OUTSIDE_SERVICE_AREA` : l'arrivée est hors de la zone de service.
  outsideZone,

  /// `422 ESTIMATE_EXPIRED` (ou estimation introuvable) : le prix doit être recalculé.
  estimateExpired,

  /// Le prix redemandé au moment de commander n'est plus celui affiché : rien
  /// n'est envoyé, le passager revoit le prix.
  priceChanged,

  /// `422 PAYMENT_PROVIDER_NOT_AVAILABLE` : mode de paiement indisponible.
  paymentUnavailable,

  /// `401` : session absente ou refusée, reconnexion nécessaire.
  sessionExpired,

  /// `403 ACCOUNT_DISABLED` : compte désactivé, la session est déjà fermée.
  accountDisabled,

  /// Code promotionnel refusé au moment de commander (`422 PROMO_CODE_*`) :
  /// aucune course n'est créée, la réduction est retirée.
  promoRefused,

  /// Trop de codes refusés : le code appliqué ne peut pas être revérifié au moment
  /// de commander (`429 RATE_LIMITED`). Aucune course n'est créée, la réduction est
  /// retirée.
  promoTooManyAttempts,

  /// Toute autre réponse refusée par le cœur (`400`, `403`, autre `422`), ou
  /// course impayée que l'app ne sait pas lire.
  rejected,
}

/// Échec d'une commande, classé pour l'écran. Ne reprend ni coordonnée ni jeton.
class OrderFailure implements Exception {
  /// Crée un échec.
  const OrderFailure(this.kind);

  /// Cause.
  final OrderFailureKind kind;

  /// Vrai si la même commande peut être renvoyée avec la même `Idempotency-Key` :
  /// aucune réponse définitive n'a été reçue.
  bool get keepsKey =>
      kind == OrderFailureKind.offline ||
      kind == OrderFailureKind.failed ||
      kind == OrderFailureKind.busy;

  @override
  String toString() => 'OrderFailure(${kind.name})';
}

/// Course créée ou retrouvée (schéma `Ride`), réduite à ce que le premier état du
/// suivi affiche. Les montants sont des francs CFA entiers (XOF).
class PlacedRide {
  /// Crée une course.
  const PlacedRide({
    required this.id,
    required this.status,
    required this.amountDueXof,
    required this.paymentMethod,
    this.destinationName,
  });

  /// Lit la réponse `201` de `createPassengerRide`. Lève une [FormatException] si
  /// un champ requis manque ou n'a pas le bon type.
  ///
  /// Sans [destinationName] (course relue par `listRides`), le nom de l'arrivée
  /// est le libellé de `dropoff` ; absent ou vide (course hélée, anonymisée), il
  /// reste `null`.
  factory PlacedRide.fromJson(Object? json, {String? destinationName}) {
    if (json is! Map<String, Object?>) throw const FormatException('course invalide');
    final Object? id = json['id'];
    final Object? status = json['status'];
    final Object? due = json['amountDueXof'];
    if (id is! String || id.isEmpty) throw const FormatException('identifiant absent');
    if (status is! String || status.isEmpty) throw const FormatException('statut absent');
    if (due is! int || due < 0) throw const FormatException('montant invalide');
    final PassengerPaymentMethod? payment = PassengerPaymentMethod.fromApi(json['paymentMethod']);
    if (payment == null) throw const FormatException('mode de paiement inattendu');
    return PlacedRide(
      id: id,
      status: status,
      amountDueXof: due,
      paymentMethod: payment,
      destinationName: destinationName ?? _dropoffLabel(json['dropoff']),
    );
  }

  static String? _dropoffLabel(Object? dropoff) {
    if (dropoff is! Map<String, Object?>) return null;
    final Object? label = dropoff['label'];
    return label is String && label.isNotEmpty ? label : null;
  }

  /// Identifiant de la course.
  final String id;

  /// Statut (`RECHERCHE` juste après la commande).
  final String status;

  /// Montant dû, en francs CFA entiers.
  final int amountDueXof;

  /// Mode de paiement annoncé (une intention : rien n'est débité).
  final PassengerPaymentMethod paymentMethod;

  /// Nom de l'arrivée choisie, pour le rappel à l'écran ; `null` quand le cœur
  /// n'en rend pas (course relue sans libellé d'arrivée).
  final String? destinationName;

  @override
  String toString() => 'PlacedRide($status)';
}
