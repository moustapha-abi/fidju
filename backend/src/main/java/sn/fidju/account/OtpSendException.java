package sn.fidju.account;

/**
 * Le code de connexion n'a pas pu être envoyé. Même exception, même message, que le fournisseur soit en erreur ou que la
 * politique d'envoi des SMS réels refuse la demande (ADR 0062, décision 4). Le message ne contient ni le numéro ni le
 * code.
 *
 * <p>Non contrôlée : levée par une implémentation de {@link OtpSender} dans l'exécuteur d'envoi, hors du fil de la
 * requête ; elle est journalisée et comptée, jamais rendue à l'appelant de {@code requestOtp} (ADR 0076, décision 1).
 */
public class OtpSendException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /** Message unique, sans détail. */
    public static final String MESSAGE = "Envoi du SMS impossible.";

    public OtpSendException() {
        super(MESSAGE);
    }

    /** Pour un échec du fournisseur : la cause ne doit contenir ni le code ni le numéro en clair. */
    public OtpSendException(Throwable cause) {
        super(MESSAGE, cause);
    }
}
