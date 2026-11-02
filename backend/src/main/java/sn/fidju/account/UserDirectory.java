package sn.fidju.account;

import java.util.Optional;
import java.util.UUID;

/**
 * Annuaire des comptes, API publique du module ({@code docs/conception/evenements-modules.md}, section 3.1) : un
 * utilisateur par son identifiant (identifiant Keycloak, {@code sub} du jeton). Lu dans la table locale du module, sans
 * appel à Keycloak.
 *
 * <p>Ni le numéro de permis ni aucun secret ne sortent par cette interface.
 */
public interface UserDirectory {

    /** Utilisateur de cet identifiant, ou vide s'il est inconnu du cœur. */
    Optional<DirectoryUser> findById(UUID userId);
}
