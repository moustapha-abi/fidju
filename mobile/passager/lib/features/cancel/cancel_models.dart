/// Raison de l'annulation, choisie par un toucher : aucune saisie (ADR 0084,
/// décision 1). Le libellé français de la raison choisie est le motif envoyé au cœur
/// (`RideCancellation.reason`).
enum CancelReason {
  /// « J'ai changé d'avis ».
  changedMind,

  /// « L'attente est trop longue ».
  waitTooLong,

  /// « Le trajet n'est pas le bon ».
  wrongRoute,

  /// « J'ai trouvé un autre moyen de transport ».
  otherTransport,

  /// « Autre raison ».
  other,
}

/// Pourquoi la réponse du cœur n'est pas arrivée : la demande est partie, le cœur a pu
/// l'enregistrer. L'écran dit « Annulation non confirmée » et propose de renvoyer la
/// même demande, avec la MÊME clé d'idempotence.
enum CancelDoubtCause {
  /// Aucune réponse (coupure, délai dépassé, réponse illisible, erreur interne).
  network,

  /// Panne passagère du cœur (5xx, trop de demandes).
  serverBusy,

  /// Le cœur traite déjà une requête de même clé.
  inProgress,
}

/// Refus définitif du cœur (4xx autre que `409 RIDE_NOT_CANCELLABLE`) : la clé de cet
/// envoi est épuisée.
enum CancelRefusal {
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
