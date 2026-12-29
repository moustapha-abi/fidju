package sn.fidju.payment;

/** {@code RefundStatus} du contrat. */
enum RefundStatus {
    /** En attente du fournisseur, montant réservé. */
    PENDING,
    SUCCEEDED,
    /** Refus du fournisseur, ou demande certainement pas partie : réservation libérée. */
    FAILED,
    /** Demande partie sans réponse qui établisse le résultat : « à vérifier », montant toujours réservé. */
    UNCONFIRMED
}
