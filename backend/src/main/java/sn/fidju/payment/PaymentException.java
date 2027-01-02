package sn.fidju.payment;

/**
 * Refus d'une opération du module, avec son code du contrat. Le message est un texte fixe en français destiné au champ
 * {@code detail} d'une réponse d'erreur ; il ne contient aucune donnée personnelle ni valeur reçue.
 */
class PaymentException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final PaymentErrorCode code;
    private final String field;

    PaymentException(PaymentErrorCode code, String detail) {
        this(code, null, detail);
    }

    PaymentException(PaymentErrorCode code, String field, String detail) {
        super(detail);
        this.code = code;
        this.field = field;
    }

    static PaymentException invalid(String field, String detail) {
        return new PaymentException(PaymentErrorCode.VALIDATION_ERROR, field, detail);
    }

    /** Course inconnue ou hors du périmètre du chauffeur appelant : même réponse, qui ne révèle pas son existence. */
    static PaymentException rideNotFound() {
        return new PaymentException(PaymentErrorCode.RESOURCE_NOT_FOUND, "Course inconnue.");
    }

    /** Paiement inconnu ou d'une course hors du périmètre de l'appelant : même réponse, qui ne révèle pas son existence. */
    static PaymentException paymentNotFound() {
        return new PaymentException(PaymentErrorCode.RESOURCE_NOT_FOUND, "Paiement inconnu.");
    }

    static PaymentException refundNotFound() {
        return new PaymentException(PaymentErrorCode.RESOURCE_NOT_FOUND, "Remboursement inconnu.");
    }

    PaymentErrorCode code() {
        return code;
    }

    /** Champ en cause pour {@link PaymentErrorCode#VALIDATION_ERROR}, sinon {@code null}. */
    String field() {
        return field;
    }
}
