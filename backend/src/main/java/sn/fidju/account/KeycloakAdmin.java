package sn.fidju.account;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Administration des comptes dans Keycloak, interne au module ({@code docs/conception/evenements-modules.md}, règle
 * 10). Deux implémentations : {@link FakeKeycloakAdmin} (faux fournisseur en mémoire, par défaut en développement et en
 * recette) et {@link KeycloakHttpAdmin} (API d'administration de Keycloak, compte de service {@code fidju-backend}).
 * Choix par {@code fidju.account.keycloak-admin.provider} ({@link KeycloakAdminConfiguration}).
 *
 * <p>Le module n'appelle jamais ces méthodes directement : il passe par {@link KeycloakAdminJournal}, qui inscrit chaque
 * appel au journal d'audit (C22, issue #52).
 *
 * <p>Aucune méthode ne reçoit ni ne définit de mot de passe : le mot de passe initial ne transite pas par le cœur
 * (contrat, {@code createUser} ; ADR 0010). Sa remise reste une question ouverte (question 23 de
 * {@code docs/api/README.md}).
 */
interface KeycloakAdmin {

    /**
     * Compte à créer. Ni mot de passe ni attribut : le numéro de téléphone, la langue et le profil chauffeur restent
     * dans la table locale du module.
     *
     * @param username nom d'utilisateur (identifiant de connexion)
     * @param email courriel, ou {@code null}
     */
    record NewKeycloakUser(String username, String firstName, String lastName, String email) {

        public NewKeycloakUser {
            Objects.requireNonNull(username, "username");
            Objects.requireNonNull(firstName, "firstName");
            Objects.requireNonNull(lastName, "lastName");
        }

        /** Sans le nom d'utilisateur, le nom ni le courriel. */
        @Override
        public String toString() {
            return "NewKeycloakUser[email=" + (email == null ? "absent" : "présent") + "]";
        }
    }

    /**
     * Compte trouvé par son nom d'utilisateur.
     *
     * @param createdAt heure de création selon Keycloak, ou {@code null} si elle n'est pas donnée
     * @param email courriel, ou {@code null}
     * @param realmRoles rôles de royaume du contrat portés par le compte (rôles effectifs) ; les autres rôles du royaume
     *     ({@code default-roles-fidju}…) sont ignorés
     */
    record ExistingKeycloakUser(
            UUID id, Instant createdAt, String firstName, String lastName, String email, Set<Role> realmRoles) {

        public ExistingKeycloakUser {
            Objects.requireNonNull(id, "id");
            realmRoles = Set.copyOf(realmRoles);
        }

        /** Sans le nom ni le courriel. */
        @Override
        public String toString() {
            return "ExistingKeycloakUser[id=" + id + ", createdAt=" + createdAt + ", realmRoles=" + realmRoles + "]";
        }
    }

    /**
     * Crée le compte, actif, sans rôle du contrat ni mot de passe.
     *
     * @return identifiant attribué par Keycloak
     * @throws KeycloakAdminException nom d'utilisateur ou courriel déjà pris ({@link KeycloakAdminException#conflict()}),
     *     ou échec de Keycloak ; {@link KeycloakAdminException#outcomeUnknown()} quand le compte a pu être créé malgré
     *     l'échec (réponse perdue)
     */
    UUID createUser(NewKeycloakUser user);

    /**
     * Cherche le compte de ce nom d'utilisateur exact (sans tenir compte de la casse, comme Keycloak) : sert à
     * réconcilier une création à l'issue inconnue.
     *
     * @return le compte et ses rôles du contrat, ou vide s'il n'existe pas
     * @throws KeycloakAdminException échec de Keycloak
     */
    Optional<ExistingKeycloakUser> findUserByUsername(String username);

    /**
     * Attribue au compte ces rôles de royaume.
     *
     * @throws KeycloakAdminException rôle introuvable dans le royaume, ou échec de Keycloak
     */
    void assignRealmRoles(UUID userId, Set<Role> roles);

    /**
     * Active ou désactive le compte ({@code enabled} de Keycloak). Un compte désactivé ne peut plus se connecter ni
     * renouveler ses jetons ; ses jetons d'accès déjà émis restent valables jusqu'à leur expiration, d'où le refus
     * {@code 403 ACCOUNT_DISABLED} du cœur. Ne touche à aucun autre champ du compte. Sans effet si le compte est déjà
     * dans l'état demandé.
     *
     * @throws KeycloakAdminException compte inconnu de Keycloak ({@code 404}), ou échec de Keycloak
     */
    void setEnabled(UUID userId, boolean enabled);

    /**
     * Révoque toutes les sessions du compte dans Keycloak (déconnexion) : ses jetons de renouvellement ne servent plus.
     *
     * @throws KeycloakAdminException compte inconnu de Keycloak ({@code 404}), ou échec de Keycloak
     */
    void logout(UUID userId);

    /**
     * Supprime le compte ; un compte déjà absent n'est pas une erreur.
     *
     * @throws KeycloakAdminException échec de Keycloak
     */
    void deleteUser(UUID userId);
}
