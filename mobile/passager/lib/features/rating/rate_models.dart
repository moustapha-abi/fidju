/// Pourquoi la réponse du cœur n'est pas arrivée : la note est partie, le cœur a pu
/// l'enregistrer. L'écran dit « Note non confirmée » et propose de renvoyer la même note,
/// avec la MÊME clé d'idempotence.
enum RateDoubtCause {
  /// Aucune réponse (coupure, délai dépassé, réponse illisible, erreur interne).
  network,

  /// Panne passagère du cœur (5xx, trop de demandes).
  serverBusy,

  /// Le cœur traite déjà une requête de même clé (`409 IDEMPOTENCY_REQUEST_IN_PROGRESS`).
  inProgress,
}

/// Refus définitif du cœur : la clé de cet envoi est épuisée.
enum RateRefusal {
  /// `409 RATING_ALREADY_SUBMITTED` : une course ne se note qu'une fois, la première note
  /// est gardée. Vrai aussi quand le refus arrive au renvoi.
  alreadyRated,

  /// `409 RIDE_NOT_FINISHED` : la course n'est pas encore terminée.
  notFinished,

  /// `401` : la session a pris fin.
  sessionRequired,

  /// `403` : accès refusé ou compte désactivé.
  forbidden,

  /// `404` : course inconnue de ce compte (le cœur répond 404 aussi pour la course d'un
  /// autre compte).
  notFound,

  /// `400` et tout autre refus définitif (code inconnu de cette version compris).
  refused,
}
