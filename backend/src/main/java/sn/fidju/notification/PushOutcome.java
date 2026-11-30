package sn.fidju.notification;

/** Résultat d'un envoi push, sans exception : un envoi qui échoue ne remonte jamais au producteur de l'événement. */
enum PushOutcome {
    /** Accepté par le fournisseur. */
    SENT,
    /** Jeton déclaré invalide par le fournisseur : l'installation correspondante est supprimée. */
    INVALID_TOKEN,
    /** Échec ou refus sans rapport avec le jeton (réseau, authentification, quota, panne) : rien n'est supprimé. */
    FAILED,
    /** Aucun fournisseur configuré : rien n'est parti. */
    DISABLED
}
