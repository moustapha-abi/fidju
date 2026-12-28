/// Raison pour laquelle l'alerte n'est pas (ou pas sûrement) partie.
///
/// Les cinq premières sont des refus du cœur (4xx) : l'alerte n'a pas été créée et
/// l'essai est terminé. La dernière ne tranche pas : le cœur a pu enregistrer l'alerte
/// sans que la réponse arrive ou sans qu'elle soit lisible ([AlertFailure.canRetry]).
///
/// Une coupure, une panne passagère du cœur ou une requête déjà en cours ne sont plus des
/// échecs : l'alerte reste dans la file locale et repart seule (L1-SAF-01, partie chauffeur 2).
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

  /// Réponse illisible, erreur interne, ou alerte sortie de la file sans réponse du cœur :
  /// l'envoi n'est pas confirmé.
  unexpected;

  /// Vrai si le chauffeur peut refaire le geste. Une nouvelle alerte est alors créée (nouvelle
  /// clé d'idempotence) : l'ancienne n'est plus dans la file.
  bool get canRetry => this == unexpected;
}
