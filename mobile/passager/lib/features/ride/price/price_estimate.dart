import '../destination/landmark.dart';

/// Ce que l'écran du prix demande au cœur : le départ et l'arrivée, rien d'autre.
///
/// Les points ne sont jamais écrits dans un texte (journal, rapport de
/// plantage) : [toString] ne les reprend pas (ADR 0068, point 6).
class PriceRequest {
  /// Crée une demande.
  const PriceRequest({required this.pickup, required this.dropoff});

  /// Départ du passager.
  final GeoPoint pickup;

  /// Arrivée choisie.
  final GeoPoint dropoff;

  /// Corps de `createPriceEstimate` : `pickup` et `dropoff` seulement, comme le
  /// contrat l'exige pour un appel sans compte.
  Map<String, Object?> toJson() => <String, Object?>{
    'pickup': pickup.toJson(),
    'dropoff': dropoff.toJson(),
  };

  @override
  bool operator ==(Object other) =>
      other is PriceRequest && other.pickup == pickup && other.dropoff == dropoff;

  @override
  int get hashCode => Object.hash(pickup, dropoff);

  @override
  String toString() => 'PriceRequest()';
}

/// Estimation du prix d'une course (schéma `PriceEstimate` du contrat), réduite
/// à ce que l'écran affiche. Les montants sont des francs CFA entiers (XOF).
class PriceEstimate {
  /// Crée une estimation.
  const PriceEstimate({
    this.id,
    required this.priceXof,
    required this.discountXof,
    required this.amountDueXof,
  });

  /// Lit la réponse de `createPriceEstimate`. Lève une [FormatException] si un
  /// champ requis manque, n'est pas un entier ou sort des bornes du contrat
  /// (jamais de nombre à virgule pour un montant).
  factory PriceEstimate.fromJson(Object? json) {
    if (json is! Map<String, Object?>) throw const FormatException('estimation invalide');
    if (json['currency'] != 'XOF') throw const FormatException('devise inattendue');
    final int price = _amount(json['priceXof'], minimum: 1);
    final int discount = _amount(json['discountXof'], minimum: 0);
    final int due = _amount(json['amountDueXof'], minimum: 0);
    if (discount > price || due != price - discount) {
      throw const FormatException('montants incohérents');
    }
    final Object? id = json['id'];
    return PriceEstimate(
      id: id is String && id.isNotEmpty ? id : null,
      priceXof: price,
      discountXof: discount,
      amountDueXof: due,
    );
  }

  static int _amount(Object? value, {required int minimum}) {
    if (value is! int || value < minimum) throw const FormatException('montant invalide');
    return value;
  }

  /// Identifiant à reprendre à la création de la course. Pour une estimation
  /// anonyme, il n'est pas enregistré par le cœur et sera refusé (`404`).
  final String? id;

  /// Tarif unique en vigueur (ADR 0007).
  final int priceXof;

  /// Réduction d'un code promotionnel : toujours 0 sans compte.
  final int discountXof;

  /// Montant dû, `priceXof - discountXof` : le montant affiché.
  final int amountDueXof;

  @override
  bool operator ==(Object other) =>
      other is PriceEstimate &&
      other.priceXof == priceXof &&
      other.discountXof == discountXof &&
      other.amountDueXof == amountDueXof;

  @override
  int get hashCode => Object.hash(priceXof, discountXof, amountDueXof);
}

/// Pourquoi le prix n'a pas pu être donné.
enum PriceFailureKind {
  /// Aucun réseau : l'appareil n'atteint pas le cœur.
  offline,

  /// Le départ ou l'arrivée est hors de la zone de service (`422 OUTSIDE_SERVICE_AREA`).
  outsideZone,

  /// Limite de débit des appels sans compte dépassée (`429 RATE_LIMITED`).
  rateLimited,

  /// Estimation demandée avec le jeton, refusée (`401`) : la session n'est plus valable.
  unauthorized,

  /// Estimation demandée avec le jeton, compte désactivé (`403 ACCOUNT_DISABLED`).
  accountDisabled,

  /// Toute autre cause : délai dépassé, erreur du serveur, réponse hors contrat.
  failed,
}

/// Échec de l'estimation, classé pour l'écran. Ne reprend ni le corps de la
/// requête ni aucune coordonnée.
class PriceFailure implements Exception {
  /// Crée un échec.
  const PriceFailure(this.kind, {this.retryAfter});

  /// Cause.
  final PriceFailureKind kind;

  /// Délai demandé par le cœur avant de réessayer (`Retry-After`), s'il est connu.
  final Duration? retryAfter;

  @override
  String toString() => 'PriceFailure(${kind.name})';
}
