/// Mode de paiement d'un reçu (`PaymentMethod` du contrat).
enum ReceiptPaymentMethod { cash, wave, orangeMoney }

/// Remboursement réussi porté par le reçu : montant et date seulement (`ReceiptRefund`).
class ReceiptRefund {
  const ReceiptRefund({required this.amountXof, required this.refundedAt});

  final int amountXof;

  /// Instant du remboursement, en UTC.
  final DateTime refundedAt;
}

/// Reçu d'une course `PAYEE` (schéma `Receipt` du contrat, L1-PAY-04).
///
/// Seuls les champs affichés sont lus : le véhicule et le prénom du chauffeur, que le schéma
/// porte aussi, ne sont ni lus ni gardés. Aucune donnée de compte Wave n'existe au schéma :
/// seule la référence de transaction est lue. Aucun `toString` ne reprend de donnée.
class Receipt {
  const Receipt({
    required this.receiptNumber,
    required this.rideId,
    required this.paidAt,
    required this.announcedPriceXof,
    required this.discountXof,
    required this.amountPaidXof,
    required this.paymentMethod,
    this.pickupLabel,
    this.dropoffLabel,
    this.promoCode,
    this.providerReference,
    this.refunds = const <ReceiptRefund>[],
  });

  /// Lit la réponse de `getRideReceipt`. Lève une [FormatException] sans reprendre aucune
  /// valeur reçue si un champ requis manque ou a un autre type que celui du contrat.
  factory Receipt.fromJson(Object? json) {
    if (json is! Map<String, Object?>) throw const FormatException('receipt');
    if (json['currency'] != 'XOF') throw const FormatException('currency');
    final Object? refunds = json['refunds'];
    if (refunds is! List<Object?>) throw const FormatException('refunds');
    return Receipt(
      receiptNumber: _text(json, 'receiptNumber'),
      rideId: _text(json, 'rideId'),
      paidAt: _instant(json, 'paidAt'),
      announcedPriceXof: _amount(json, 'announcedPriceXof'),
      discountXof: _amount(json, 'discountXof'),
      amountPaidXof: _amount(json, 'amountPaidXof'),
      paymentMethod: switch (json['paymentMethod']) {
        'CASH' => ReceiptPaymentMethod.cash,
        'WAVE' => ReceiptPaymentMethod.wave,
        'ORANGE_MONEY' => ReceiptPaymentMethod.orangeMoney,
        _ => throw const FormatException('paymentMethod'),
      },
      pickupLabel: _optionalText(json, 'pickupLabel'),
      dropoffLabel: _optionalText(json, 'dropoffLabel'),
      promoCode: _optionalText(json, 'promoCode'),
      providerReference: _optionalText(json, 'providerReference'),
      refunds: <ReceiptRefund>[
        for (final Object? item in refunds)
          if (item is Map<String, Object?>)
            ReceiptRefund(
              amountXof: _amount(item, 'amountXof'),
              refundedAt: _instant(item, 'refundedAt'),
            )
          else
            throw const FormatException('refunds'),
      ],
    );
  }

  final String receiptNumber;
  final String rideId;

  /// Instant du paiement, en UTC.
  final DateTime paidAt;

  final int announcedPriceXof;
  final int discountXof;
  final int amountPaidXof;
  final ReceiptPaymentMethod paymentMethod;

  /// `null` pour une course anonymisée (ADR 0063, décision 12).
  final String? pickupLabel;
  final String? dropoffLabel;

  final String? promoCode;

  /// Référence de transaction d'un paiement mobile ; `null` pour les espèces et pour une
  /// déclaration Wave par le QR fixe du marchand.
  final String? providerReference;

  final List<ReceiptRefund> refunds;

  /// Montant dû : prix annoncé moins la réduction (contrat, `Ride.amountDueXof`).
  int get amountDueXof =>
      discountXof >= announcedPriceXof ? 0 : announcedPriceXof - discountXof;

  /// Ligne « Montant dû » : seulement pour des espèces dont le montant payé diffère du montant
  /// dû (ADR 0023, L1-PAY-04).
  bool get showsAmountDue =>
      paymentMethod == ReceiptPaymentMethod.cash && amountPaidXof != amountDueXof;

  static String _text(Map<String, Object?> json, String key) {
    final Object? value = json[key];
    if (value is String && value.isNotEmpty) return value;
    throw FormatException(key);
  }

  static String? _optionalText(Map<String, Object?> json, String key) {
    final Object? value = json[key];
    if (value == null) return null;
    if (value is! String) throw FormatException(key);
    return value.trim().isEmpty ? null : value;
  }

  static int _amount(Map<String, Object?> json, String key) {
    final Object? value = json[key];
    if (value is int && value >= 0) return value;
    throw FormatException(key);
  }

  static DateTime _instant(Map<String, Object?> json, String key) {
    final Object? value = json[key];
    final DateTime? instant = value is String ? DateTime.tryParse(value) : null;
    if (instant == null || !instant.isUtc) throw FormatException(key);
    return instant;
  }
}

/// Pourquoi le reçu n'a pas pu être lu.
enum ReceiptFailure {
  /// Le cœur est injoignable.
  offline,

  /// Panne passagère, délai dépassé ou réponse illisible.
  unavailable,

  /// `401` ou session changée.
  session,

  /// `403`.
  forbidden,

  /// `404`.
  notFound,

  /// `409 RIDE_NOT_PAID`.
  notPaid;

  /// Vrai quand un reçu déjà chargé reste affiché : le cœur n'a rien refusé.
  bool get keepsLoadedReceipt => this == offline || this == unavailable;
}
