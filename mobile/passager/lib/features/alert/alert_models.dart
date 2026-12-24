/// Raison pour laquelle l'alerte n'est pas (ou pas sûrement) partie.
///
/// Les cinq premières sont des refus du cœur (4xx) : l'alerte n'a pas été créée et
/// l'essai est terminé. [expired] est une alerte gardée sur le téléphone, purgée sans être
/// envoyée. Les quatre suivantes ne tranchent pas : le cœur a pu
/// enregistrer l'alerte sans que la réponse arrive, l'envoi peut être refait avec
/// la même clé d'idempotence ([AlertFailure.canRetry]).
enum AlertFailure {
  /// `409 RIDE_NOT_ACTIVE` : la course n'est plus `ACCEPTEE`, `SUR_PLACE` ou `EN_COURSE`.
  notActive,

  /// `403` (accès refusé, compte désactivé).
  forbidden,

  /// `401` : la session a pris fin.
  sessionRequired,

  /// `404` : course inconnue de ce compte.
  notFound,

  /// Tout autre refus définitif du cœur (code inconnu de cette version compris).
  refused,

  /// Compte désactivé (`403 ACCOUNT_DISABLED`) alors qu'une alerte attendait ou partait : la
  /// session se ferme et l'alerte n'est pas partie.
  accountDisabled,

  /// Alerte gardée sur le téléphone au-delà de l'âge maximal de la file (72 heures, ADR 0014) :
  /// purgée sans être envoyée. Une alerte plus ancienne ne doit pas laisser croire qu'elle part.
  expired,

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
