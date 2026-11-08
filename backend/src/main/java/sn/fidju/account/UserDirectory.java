package sn.fidju.account;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Annuaire des comptes, API publique du module ({@code docs/conception/evenements-modules.md}, section 3.1) : un ou
 * plusieurs utilisateurs par leur identifiant (identifiant Keycloak, {@code sub} du jeton). Lu dans la table locale du
 * module, sans appel à Keycloak.
 *
 * <p>Ni le numéro de permis ni aucun secret ne sortent par cette interface.
 */
public interface UserDirectory {

    /** Utilisateur de cet identifiant, ou vide s'il est inconnu du cœur. */
    Optional<DirectoryUser> findById(UUID userId);

    /**
     * Utilisateurs de ces identifiants, lus en une seule requête, dans un ordre quelconque ; un identifiant inconnu du
     * cœur est absent du résultat. Sert aux listes paginées, pour ne pas lire l'annuaire ligne par ligne.
     */
    List<DirectoryUser> findAllById(Collection<UUID> userIds);

    /**
     * Comptes chauffeurs (rôle {@code DRIVER}, avec leur profil chauffeur), actifs ou désactivés, triés par nom, puis
     * prénom (sans tenir compte de la casse), puis identifiant, pour un ordre stable. Pagination par clé : la page
     * commence après le compte {@code after}, qui doit être un compte chauffeur ({@link #isDriverAccount}) : seule la
     * clé de tri d'un compte chauffeur est relue. Un {@code after} qui n'est pas un compte chauffeur (inconnu,
     * passager, compte back-office sans rôle {@code DRIVER}, chauffeur sans profil) donne une page vide, sans lire le
     * nom de ce compte ; l'appelant le refuse avant, par {@link #isDriverAccount}. Lu dans la table locale, sans appel
     * à Keycloak.
     *
     * @param selection comptes retenus (tous, seulement ou sauf certains identifiants)
     * @param after identifiant du dernier compte chauffeur de la page précédente, {@code null} pour la première page
     * @param limit nombre maximal de comptes, au moins 1
     */
    List<DirectoryUser> findDriversByName(DriverSelection selection, UUID after, int limit);

    /**
     * Vrai si l'identifiant est celui d'un compte chauffeur listé par {@link #findDriversByName} : rôle {@code DRIVER}
     * et profil chauffeur, actif ou désactivé. Sert à valider le curseur de {@code listDrivers}.
     */
    boolean isDriverAccount(UUID userId);
}
