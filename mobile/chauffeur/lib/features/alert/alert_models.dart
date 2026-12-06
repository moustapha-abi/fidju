/// Raison pour laquelle l'alerte n'est pas (ou pas sûrement) partie.
///
/// Les cinq premières sont des refus du cœur (4xx) : l'alerte n'a pas été créée et
/// l'essai est terminé. Les quatre suivantes ne tranchent pas : le cœur a pu
/// enregistrer l'alerte sans que la réponse arrive, l'envoi peut être refait avec
/// la même clé d'idempotence ([AlertFailure.canRetry]).
enum AlertFailure {
  /// `409 RIDE_NOT_ACTIVE` : la course n'est plus `ACCEPTEE`, `SUR_PLACE` ou `EN_COURSE`.
  notActive,

  /// `403` (accès refusé, compte désactivé, téléphone révoqué).
  forbidden,

  /// `401` : la session a pris fin.
  sessionRequired,

  /// `404` : course inconnue de ce chauffeur.
  notFound,

  /// Tout autre refus définitif du cœur (code inconnu de cette version compris).
  refused,

  /// Aucune réponse du cœur (coupure, délai dépassé).
  network,

  /// Panne passagère du cœur (5xx, trop de demandes).
  serverBusy,

  /// Le cœur traite déjà une requête de même clé.
  inProgress,

  /// Réponse illisible ou erreur interne : l'envoi n'est pas confirmé.
  unexpected;

  /// Vrai si le même envoi peut être refait avec la même clé d'idempotence.
  bool get canRetry => switch (this) {
    network || serverBusy || inProgress || unexpected => true,
    _ => false,
  };
}
