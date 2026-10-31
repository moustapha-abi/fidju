package sn.fidju.ride;

/**
 * Mode de paiement prévu d'une course ({@code PaymentMethod} du contrat) : une intention, rien n'est débité à la
 * commande (ADR 0009). {@code ORANGE_MONEY} relève du lot 2.
 */
enum PaymentMethod {
    CASH,
    WAVE,
    ORANGE_MONEY
}
