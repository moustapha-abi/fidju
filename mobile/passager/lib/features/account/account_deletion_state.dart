/// Étape de la suppression du compte.
enum DeletionPhase {
  /// Confirmation, avec ou sans message ([DeletionState.failed], [DeletionState.doubt]).
  confirming,

  /// Envoi en cours : les deux boutons sont inactifs.
  sending,

  /// Le compte est fermé ou la session a pris fin : les données locales sont en cours
  /// d'effacement.
  wiping,

  /// `202` reçu et données effacées : « Compte supprimé ».
  done,

  /// Refus `ACCOUNT_DELETION_RIDE_IN_PROGRESS`.
  rideInProgress,

  /// Refus `ACCOUNT_DELETION_RIDE_UNPAID`.
  rideUnpaid,

  /// Retour à la connexion sans confirmation : jamais « Compte supprimé ».
  closed,
}

/// État de la suppression du compte. Ne porte aucune donnée personnelle.
class DeletionState {
  const DeletionState({
    this.phase = DeletionPhase.confirming,
    this.failed = false,
    this.doubt = false,
    this.delayDays,
    this.accountDisabled = false,
  });

  final DeletionPhase phase;

  /// Le dernier envoi a reçu une erreur du serveur.
  final bool failed;

  /// Un envoi est resté sans réponse : l'app n'affirme plus que le compte est actif. Seule une
  /// acceptation ou un refus motivé (course) le lève.
  final bool doubt;

  /// Délai d'effacement rendu avec l'acceptation ; `null` : non réglé.
  final int? delayDays;

  /// La session a pris fin parce que le compte est désactivé (`403 ACCOUNT_DISABLED`).
  /// L'effacement ferme ensuite la session, ce qui oublie ce motif : il est gardé ici pour que
  /// l'écran du numéro le dise, jusqu'à la prochaine connexion.
  final bool accountDisabled;

  @override
  String toString() => 'DeletionState(phase: ${phase.name}, failed: $failed, doubt: $doubt)';
}
