package sn.fidju.payment;

/**
 * Le fournisseur de paiement a refusé ou n'a pas répondu : {@code 502 PAYMENT_PROVIDER_ERROR}. Distincte de
 * {@link PaymentException} : une réponse 5xx annule la transaction et n'est pas mémorisée avec la clé d'idempotence, un
 * renvoi est traité de nouveau. Le message est un texte fixe, sans adresse, clé ni corps de réponse.
 */
class PaymentProviderException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    PaymentProviderException(String reason) {
        super(reason);
    }
}
