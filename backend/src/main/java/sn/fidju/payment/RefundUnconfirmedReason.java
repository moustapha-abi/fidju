package sn.fidju.payment;

/** {@code RefundUnconfirmedReason} du contrat : issue technique d'un appel dont le résultat est inconnu. */
enum RefundUnconfirmedReason {
    PROVIDER_TIMEOUT,
    CONNECTION_LOST,
    PROVIDER_SERVER_ERROR,
    UNREADABLE_RESPONSE,
    CALL_INTERRUPTED
}
