/// Statut d'un paiement (`PaymentStatus` du contrat). Une valeur inconnue de cette
/// version de l'app donne [unknown] : aucun état n'est deviné.
enum RidePaymentStatus { pending, succeeded, failed, cancelled, expired, unknown }

/// Canal d'un paiement (`PaymentChannel`).
enum RidePaymentChannel { cash, onlineCheckout, merchantQr, unknown }

/// Paiement d'une course (schéma `Payment`), réduit à ce que l'app lit. Aucune donnée de
/// compte Wave n'est lue ; l'adresse de paiement reste en mémoire et n'est jamais écrite.
class RidePayment {
  const RidePayment({
    required this.id,
    required this.rideId,
    required this.method,
    required this.channel,
    required this.status,
    required this.amountXof,
    this.checkoutUrl,
    this.expiresAt,
  });

  /// Lève une [FormatException] si un champ requis manque ou n'a pas le bon type.
  factory RidePayment.fromJson(Object? json) {
    if (json is! Map<String, Object?>) throw const FormatException('paiement invalide');
    final Object? id = json['id'];
    final Object? rideId = json['rideId'];
    final Object? method = json['method'];
    final Object? status = json['status'];
    final Object? amount = json['amountXof'];
    if (id is! String || rideId is! String || method is! String || status is! String) {
      throw const FormatException('paiement incomplet');
    }
    if (amount is! int || amount < 0) throw const FormatException('montant invalide');
    final Object? url = json['checkoutUrl'];
    final Object? expiresAt = json['expiresAt'];
    return RidePayment(
      id: id,
      rideId: rideId,
      method: method,
      channel: switch (json['channel']) {
        'CASH_COLLECTION' => RidePaymentChannel.cash,
        'ONLINE_CHECKOUT' => RidePaymentChannel.onlineCheckout,
        'MERCHANT_QR_DECLARATION' => RidePaymentChannel.merchantQr,
        // Canal absent : réponse mémorisée avant 3.21.0 (contrat, `Payment.channel`).
        null => method == 'CASH' ? RidePaymentChannel.cash : RidePaymentChannel.onlineCheckout,
        _ => RidePaymentChannel.unknown,
      },
      status: switch (status) {
        'PENDING' => RidePaymentStatus.pending,
        'SUCCEEDED' => RidePaymentStatus.succeeded,
        'FAILED' => RidePaymentStatus.failed,
        'CANCELLED' => RidePaymentStatus.cancelled,
        'EXPIRED' => RidePaymentStatus.expired,
        _ => RidePaymentStatus.unknown,
      },
      amountXof: amount,
      checkoutUrl: url is String ? Uri.tryParse(url) : null,
      // Absente ou illisible : aucune échéance n'est devinée.
      expiresAt: expiresAt is String ? DateTime.tryParse(expiresAt) : null,
    );
  }

  final String id;
  final String rideId;
  final String method;
  final RidePaymentChannel channel;
  final RidePaymentStatus status;
  final int amountXof;

  /// Adresse à ouvrir, fournie tant que le paiement est `PENDING`.
  final Uri? checkoutUrl;

  /// Expiration de la session du fournisseur, `null` sans session.
  final DateTime? expiresAt;

  /// Vrai pour un paiement Wave en ligne.
  bool get isOnlineWave => method == 'WAVE' && channel == RidePaymentChannel.onlineCheckout;

  /// Jamais l'adresse de paiement (journaux, rapports d'erreur).
  @override
  String toString() => 'RidePayment(${status.name}, ${channel.name})';
}
