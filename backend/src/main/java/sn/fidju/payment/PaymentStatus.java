package sn.fidju.payment;

/**
 * Statut d'un paiement ({@code PaymentStatus} du contrat), distinct du statut de la course. Un encaissement en espèces
 * est {@code SUCCEEDED} dès sa création.
 */
enum PaymentStatus {
    PENDING,
    SUCCEEDED,
    FAILED,
    CANCELLED,
    EXPIRED
}
