package sn.fidju.account;

/**
 * Opération inachevée dont les écritures locales déjà faites doivent rester : la transaction est validée (les méthodes
 * qui la lèvent la déclarent dans {@code noRollbackFor}), mais la requête échoue en erreur serveur et sa réponse n'est
 * jamais mémorisée par la clé d'idempotence ({@link AccountIdempotency}) ; un renvoi, même avec la même clé, est traité
 * de nouveau et reprend l'opération.
 *
 * <p>Seul cas au lot 1 : une désactivation dont l'appel à Keycloak a échoué ({@link StaffUserService#deactivate}) ; le
 * compte reste inactif dans la table locale, donc refusé par le cœur, quel que soit l'état laissé dans Keycloak. La
 * cause est l'échec d'origine, conservé tel quel : {@link KeycloakAdminException} le plus souvent, ou toute autre
 * {@link RuntimeException} levée pendant les appels à Keycloak ; le message est un texte fixe du module.
 */
class IncompleteOperationException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    IncompleteOperationException(String message, RuntimeException cause) {
        super(message, cause);
    }
}
