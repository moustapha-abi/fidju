package sn.fidju.notification;

/**
 * Le SMS n'a pas pu être envoyé. Même exception, même message, que le fournisseur soit en erreur ou que la politique
 * d'envoi ({@link SmsSendPolicy}) refuse la demande : l'app ne doit pas apprendre si un numéro est dans la liste
 * fermée (ADR 0062, décision 4). Le message ne contient ni le numéro ni le code.
 */
public class SmsDeliveryException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /** Message unique, sans détail. */
    public static final String MESSAGE = "Envoi du SMS impossible.";

    public SmsDeliveryException() {
        super(MESSAGE);
    }

    /** Pour un échec du fournisseur : la cause ne doit contenir ni le code ni le numéro en clair. */
    public SmsDeliveryException(Throwable cause) {
        super(MESSAGE, cause);
    }
}
