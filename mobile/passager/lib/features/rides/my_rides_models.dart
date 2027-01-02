import '../ride/order/order_models.dart';
import '../ride/order/ride_api.dart';

/// Ce que la carte d'une course annonce (proposition 79 du design).
enum MyRideStatus {
  /// `DEMANDEE`, `RECHERCHE`, `DISPATCH_OPERATEUR`.
  searching,

  /// `ACCEPTEE`.
  accepted,

  /// `SUR_PLACE`.
  arrived,

  /// `EN_COURSE`.
  inProgress,

  /// `TERMINEE` : terminée et pas encore payée.
  unpaid,

  /// `PAYEE`.
  paid,

  /// `PAYEE`, tout le montant payé remboursé.
  refunded,

  /// `ANNULEE`.
  cancelled,

  /// Statut que l'app ne connaît pas.
  unknown,
}

/// Auteur d'une annulation que la carte nomme ; les autres rôles n'ont pas de ligne.
enum MyRideCanceller { passenger, driver, operator }

/// Départ ou arrivée. [label] est `null` pour un point sans libellé.
typedef MyRidePlace = ({String? label});

/// Course du schéma `Ride`, réduite à ce que la liste affiche (`listRides`, vue du passager).
/// Ni position, ni motif d'annulation, ni chauffeur ne sont gardés.
class MyRide {
  const MyRide({
    required this.id,
    required this.status,
    required this.createdAt,
    this.anonymized = false,
    this.pickup,
    this.dropoff,
    this.paidPriceXof,
    this.cancelledBy,
    this.openRide,
  });

  /// Lève une [FormatException] si l'identifiant, le statut ou la date manque.
  factory MyRide.fromJson(Object? json) {
    if (json is! Map<String, Object?>) throw const FormatException('course invalide');
    final Object? id = json['id'];
    final Object? apiStatus = json['status'];
    final Object? created = json['createdAt'];
    if (id is! String || id.isEmpty) throw const FormatException('identifiant absent');
    if (apiStatus is! String || apiStatus.isEmpty) throw const FormatException('statut absent');
    final DateTime? createdAt = created is String ? DateTime.tryParse(created) : null;
    if (createdAt == null) throw const FormatException('date absente');

    final Object? finalPrice = json['finalPriceXof'];
    final int? price = finalPrice is int && finalPrice >= 0 ? finalPrice : null;
    final Object? refundedAmount = json['refundedAmountXof'];
    final MyRideStatus status = switch (apiStatus) {
      'DEMANDEE' || 'RECHERCHE' || 'DISPATCH_OPERATEUR' => MyRideStatus.searching,
      'ACCEPTEE' => MyRideStatus.accepted,
      'SUR_PLACE' => MyRideStatus.arrived,
      'EN_COURSE' => MyRideStatus.inProgress,
      'TERMINEE' => MyRideStatus.unpaid,
      // Une part seulement remboursée : la course reste « Payée », le reçu détaille.
      'PAYEE' =>
        refundedAmount is int && refundedAmount > 0 && refundedAmount == price
            ? MyRideStatus.refunded
            : MyRideStatus.paid,
      'ANNULEE' => MyRideStatus.cancelled,
      _ => MyRideStatus.unknown,
    };
    final bool anonymized = json['anonymizedAt'] != null;

    // Une course en cours ou non payée ouvre l'écran existant, s'il sait la lire.
    PlacedRide? openRide;
    if (!anonymized && RideApi.resumableStatuses.contains(apiStatus)) {
      try {
        openRide = PlacedRide.fromJson(json);
      } on FormatException {
        openRide = null;
      }
    }

    return MyRide(
      id: id,
      status: status,
      createdAt: createdAt.toUtc(),
      anonymized: anonymized,
      pickup: anonymized ? null : _place(json['pickup']),
      dropoff: anonymized ? null : _place(json['dropoff']),
      paidPriceXof: status == MyRideStatus.paid || status == MyRideStatus.refunded ? price : null,
      cancelledBy: status == MyRideStatus.cancelled ? _canceller(json['cancellation']) : null,
      openRide: openRide,
    );
  }

  static MyRidePlace? _place(Object? json) {
    if (json is! Map<String, Object?>) return null;
    final Object? label = json['label'];
    return (label: label is String && label.isNotEmpty ? label : null);
  }

  static MyRideCanceller? _canceller(Object? cancellation) {
    if (cancellation is! Map<String, Object?>) return null;
    final Object? by = cancellation['cancelledBy'];
    if (by is! Map<String, Object?>) return null;
    return switch (by['role']) {
      'PASSENGER' => MyRideCanceller.passenger,
      'DRIVER' => MyRideCanceller.driver,
      'OPERATOR' => MyRideCanceller.operator,
      _ => null,
    };
  }

  final String id;
  final MyRideStatus status;

  /// Création de la course, en UTC.
  final DateTime createdAt;

  /// Course anonymisée (ADR 0063) : départ et arrivée effacés.
  final bool anonymized;

  final MyRidePlace? pickup;
  final MyRidePlace? dropoff;

  /// Montant payé, en francs CFA entiers, d'une course payée ou remboursée seulement.
  final int? paidPriceXof;

  final MyRideCanceller? cancelledBy;

  /// Course à ouvrir sur le suivi ou le paiement ; `null` quand la carte n'a pas cette action.
  final PlacedRide? openRide;

  /// La course a un reçu.
  bool get hasReceipt => status == MyRideStatus.paid || status == MyRideStatus.refunded;

  @override
  String toString() => 'MyRide(${status.name})';
}
