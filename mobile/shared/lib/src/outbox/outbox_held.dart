/// Lecture des actions gardées par le téléphone pour des chauffeurs déconnectés
/// (ADR 0014, arbitrage 3 ; ADR 0092). Aucun corps de requête.
library;

/// Action encore gardée : à l'écart, ou libérée et sans réponse du cœur.
class HeldAction {
  const HeldAction({required this.userId, required this.method, required this.path, required this.createdAt});

  /// Compte de l'auteur.
  final String userId;
  final String method;

  /// Chemin concret de la requête.
  final String path;

  /// Heure de mise en file (UTC).
  final DateTime createdAt;
}

/// Total cumulé des actions gardées d'un auteur supprimées à l'âge maximal, pour une route.
class HeldExpiredCount {
  const HeldExpiredCount({
    required this.userId,
    required this.method,
    required this.route,
    required this.total,
    this.acknowledged = 0,
  });

  final String userId;
  final String method;

  /// Chemin sans identifiant (`/api/v1/rides/{id}/start`).
  final String route;

  /// Total depuis le départ des totaux, jamais remis à zéro.
  final int total;

  /// Total porté par le dernier signalement que le cœur a reçu.
  final int acknowledged;
}

/// Actions gardées et totaux des suppressions, lus au même instant.
class HeldSnapshot {
  const HeldSnapshot({required this.countersStartedAt, required this.actions, required this.expired});

  /// Départ des totaux (UTC) : identique tant que les données du téléphone sont gardées.
  final DateTime countersStartedAt;
  final List<HeldAction> actions;
  final List<HeldExpiredCount> expired;
}
