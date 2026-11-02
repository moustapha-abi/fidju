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

    KeycloakAdminException(String message, Integer httpStatus) {
        this(message, httpStatus, null, null);
    }

    KeycloakAdminException(String message, Throwable cause) {
        this(message, null, null, cause);
    }

    private KeycloakAdminException(String message, Integer httpStatus, Conflict conflict, Throwable cause) {
        super(message, cause);
        this.httpStatus = httpStatus;
        this.conflict = conflict;
    }

    static KeycloakAdminException conflict(Conflict conflict) {
        return new KeycloakAdminException(
                "Keycloak refuse la création : valeur déjà prise (" + conflict + ").", 409, conflict, null);
    }

    /** Statut HTTP de Keycloak, ou {@code null} sans réponse (réseau, délai, réponse inattendue). */
    Integer httpStatus() {
        return httpStatus;
    }

    /** Valeur déjà prise, ou {@code null} pour tout autre échec. */
    Conflict conflict() {
        return conflict;
    }
}
