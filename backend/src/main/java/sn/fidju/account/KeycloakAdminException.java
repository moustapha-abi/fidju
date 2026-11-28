package sn.fidju.account;

/**
 * Échec d'un appel d'administration Keycloak. Le message est un texte fixe du module : jamais le corps d'une réponse de
 * Keycloak, ni un jeton, ni le secret du compte de service, ni une donnée personnelle.
 */
class KeycloakAdminException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /** Valeur déjà prise dans Keycloak, d'après sa réponse {@code 409}. */
    enum Conflict {
        USERNAME,
        EMAIL
    }

    private final Integer httpStatus;
    private final Conflict conflict;
    private final boolean outcomeUnknown;

    KeycloakAdminException(String message, Integer httpStatus) {
        this(message, httpStatus, null, false, null);
    }

    KeycloakAdminException(String message, Throwable cause) {
        this(message, null, null, false, cause);
    }

    private KeycloakAdminException(
            String message, Integer httpStatus, Conflict conflict, boolean outcomeUnknown, Throwable cause) {
        super(message, cause);
        this.httpStatus = httpStatus;
        this.conflict = conflict;
        this.outcomeUnknown = outcomeUnknown;
    }

    static KeycloakAdminException conflict(Conflict conflict) {
        return new KeycloakAdminException(
                "Keycloak refuse l'écriture du compte : valeur déjà prise (" + conflict + ").", 409, conflict, false,
                null);
    }

    /**
     * Création à l'issue inconnue : la requête a pu être traitée par Keycloak sans que sa réponse soit lue (délai de
     * lecture dépassé, connexion coupée, erreur serveur {@code 5xx}, réponse sans identifiant).
     */
    static KeycloakAdminException creationOutcomeUnknown(String message, Integer httpStatus, Throwable cause) {
        return new KeycloakAdminException(message, httpStatus, null, true, cause);
    }

    /** Statut HTTP de Keycloak, ou {@code null} sans réponse (réseau, délai, réponse inattendue). */
    Integer httpStatus() {
        return httpStatus;
    }

    /** Valeur déjà prise, ou {@code null} pour tout autre échec. */
    Conflict conflict() {
        return conflict;
    }

    /**
     * {@code true} si le compte a pu être créé malgré l'échec (voir {@link #creationOutcomeUnknown}) ; {@code false}
     * quand Keycloak a répondu par un refus ({@code 4xx}) ou que la requête n'a pas été envoyée (jeton).
     */
    boolean outcomeUnknown() {
        return outcomeUnknown;
    }
}
