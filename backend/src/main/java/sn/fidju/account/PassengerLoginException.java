package sn.fidju.account;

/**
 * Connexion refusée à un passager dont le code SMS est correct : aucun jeton n'est émis. Le message est un texte fixe
 * en français pour le champ {@code detail} d'une réponse d'erreur ; il ne contient aucune donnée personnelle.
 *
 * <p>Les deux refus sont des {@code 403} que le contrat déclare pour {@code verifyOtp} :
 *
 * <ul>
 *   <li>{@link Reason#ACCOUNT_DISABLED} : le compte du numéro est désactivé ({@code 403 ACCOUNT_DISABLED}) ;
 *   <li>{@link Reason#NOT_A_PASSENGER_ACCOUNT} : le compte du numéro porte un autre rôle que {@code PASSENGER}, seul ou
 *       avec lui (ADR 0010) : {@code 403 FORBIDDEN}. Le message ne nomme ni le rôle ni la raison.
 * </ul>
 *
 * <p>Contrôlé dans cet ordre : le rôle d'abord, pour qu'un compte du personnel désactivé ne reçoive pas un refus
 * différent d'un compte du personnel actif.
 */
class PassengerLoginException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /** Motif du refus, avec son code {@code ErrorCode} du contrat. */
    enum Reason {
        ACCOUNT_DISABLED("ACCOUNT_DISABLED", "Ce compte est désactivé."),
        NOT_A_PASSENGER_ACCOUNT("FORBIDDEN", "Connexion refusée pour ce numéro.");

        private final String code;
        private final String detail;

        Reason(String code, String detail) {
            this.code = code;
            this.detail = detail;
        }
    }

    private final Reason reason;

    PassengerLoginException(Reason reason) {
        super(reason.detail);
        this.reason = reason;
    }

    Reason reason() {
        return reason;
    }

    /** Code {@code ErrorCode} du contrat. */
    String code() {
        return reason.code;
    }

    /** Toujours {@code 403}. */
    int httpStatus() {
        return 403;
    }
}
