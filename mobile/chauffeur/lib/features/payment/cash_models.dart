import '../offer/offer_models.dart' show OfferPaymentMethod;

/// Paiement rendu par `recordCashPayment` (`Payment` du contrat). Ne garde que ce que
/// l'écran « Course payée » montre : le mode et le montant encaissé. Aucune donnée
/// de paiement n'est lue ni gardée sur le téléphone (la référence de transaction
/// n'est jamais utilisée ici).
class CashPayment {
  const CashPayment({
    required this.id,
    required this.rideId,
    required this.method,
    required this.amountXof,
  });

  final String id;
  final String rideId;

  /// Mode du paiement (`method`) ; `null` s'il est inconnu de cette version.
  final OfferPaymentMethod? method;

  /// Montant encaissé, en francs CFA entiers, tel que le cœur l'a enregistré.
  final int amountXof;

  /// Lit un `Payment` réussi (`status` = `SUCCEEDED`) de la course [rideId] ; `null`
  /// sinon (valeur mal formée, statut autre que réussi, autre course : l'app
  /// n'affirme alors rien).
  static CashPayment? tryParse(Object? json, {required String rideId}) {
    if (json is! Map<String, Object?>) return null;
    final Object? id = json['id'];
    final Object? paymentRideId = json['rideId'];
    final Object? amount = json['amountXof'];
    if (id is! String || id.isEmpty || paymentRideId != rideId) return null;
    if (amount is! int || amount < 0) return null;
    if (json['status'] != 'SUCCEEDED') return null;
    return CashPayment(
      id: id,
      rideId: paymentRideId as String,
      method: switch (json['method']) {
        'CASH' => OfferPaymentMethod.cash,
        'WAVE' => OfferPaymentMethod.wave,
        'ORANGE_MONEY' => OfferPaymentMethod.orangeMoney,
        _ => null,
      },
      amountXof: amount,
    );
  }
}

/// Raison d'un refus ou d'un échec de l'encaissement, rangée pour l'interface : le
/// texte vient du fichier de traduction.
enum CashFailure {
  /// `409 PAYMENT_ALREADY_COMPLETED` : la course est déjà payée. Ce n'est pas une
  /// erreur bloquante : l'écran montre l'état payé.
  alreadyCompleted,

  /// `409 CASH_HANDOVER_ALREADY_VALIDATED` : la remise de caisse du service est déjà
  /// validée, l'encaissement n'est plus enregistré (la course reste non payée).
  handoverValidated,

  /// `422 CASH_DISCREPANCY_REASON_REQUIRED` : le montant dû a changé depuis la
  /// lecture de la course (le montant envoyé est celui lu).
  amountChanged,

  /// `404` : course inconnue ou qui n'est pas celle du chauffeur.
  notFound,

  /// `403` (rôle, compte désactivé, téléphone révoqué).
  forbidden,

  /// `401` ou aucune session ouverte : reconnexion nécessaire.
  sessionRequired,

  /// Autre refus du cœur (code inconnu de cette version, statut de la course).
  refused,

  /// Aucune réponse du cœur à la lecture de la course (coupure, délai dépassé).
  network,

  /// Réponse inattendue ou erreur interne : rien n'est affirmé.
  unexpected,
}
