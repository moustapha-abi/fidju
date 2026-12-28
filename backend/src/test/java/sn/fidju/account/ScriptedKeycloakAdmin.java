package sn.fidju.account;

import java.time.Clock;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Faux Keycloak des tests : celui du cœur ({@link FakeKeycloakAdmin}), avec des échecs à la demande pour éprouver la
 * compensation et la réconciliation d'une création à l'issue inconnue.
 */
class ScriptedKeycloakAdmin extends FakeKeycloakAdmin {

    /** Réponse de création perdue. */
    enum LostCreation {
        /** Aucune perte. */
        NONE,
        /** Requête perdue avant Keycloak : rien n'est créé. */
        BEFORE_KEYCLOAK,
        /** Réponse perdue après le traitement par Keycloak : le compte est créé (ou le refus 409 est perdu). */
        AFTER_KEYCLOAK
    }

    private volatile boolean failRoleAssignment;
    private volatile boolean failAfterRoleAssignment;
    private volatile boolean realmWithoutOfflineAccess;
    private volatile boolean failDeletion;
    private volatile boolean failSearch;
    private volatile boolean failEnabledChange;
    private volatile boolean failLogout;
    private volatile RuntimeException unexpectedLogoutFailure;
    private volatile int logoutFailureFromCall;
    private final AtomicInteger logoutCalls = new AtomicInteger();
    private volatile boolean failUpdate;
    private volatile boolean failRoleRemoval;
    private volatile LostCreation lostCreation = LostCreation.NONE;
    private volatile Set<Role> concurrentCreationRoles;
    private volatile Set<TechnicalRole> concurrentCreationTechnicalRoles = Set.of();
    private volatile Runnable onSearch;
    private volatile Runnable onCreate;
    private volatile Runnable onUpdate;

    ScriptedKeycloakAdmin(Clock clock) {
        super(clock);
    }

    /** Modification du compte (identité) en échec ({@code 503}) : rien n'est changé. */
    void failUpdate(boolean fail) {
        failUpdate = fail;
    }

    /** Retrait des rôles en échec ({@code 503}) : aucun rôle n'est retiré. */
    void failRoleRemoval(boolean fail) {
        failRoleRemoval = fail;
    }

    void failRoleAssignment(boolean fail) {
        failRoleAssignment = fail;
    }

    /**
     * L'attribution des rôles est appliquée par Keycloak, mais sa réponse est perdue ({@code 503}) : le compte porte ses
     * rôles, l'appelant ne le sait pas et son échec annule sa transaction (aucune ligne locale).
     */
    void failAfterRoleAssignment(boolean fail) {
        failAfterRoleAssignment = fail;
    }

    /**
     * Le royaume n'a pas le rôle {@code offline_access} : l'attribution qui le demande est refusée <b>en bloc</b>, avant
     * toute écriture, comme le fait {@link KeycloakHttpAdmin} (aucun des autres rôles demandés n'est attribué non plus).
     */
    void realmWithoutOfflineAccess(boolean without) {
        realmWithoutOfflineAccess = without;
    }

    void failDeletion(boolean fail) {
        failDeletion = fail;
    }

    void failSearch(boolean fail) {
        failSearch = fail;
    }

    void failEnabledChange(boolean fail) {
        failEnabledChange = fail;
    }

    /** Révocation des sessions en échec ({@code 503}) : aucune déconnexion n'est comptée. */
    void failLogout(boolean fail) {
        failLogout = fail;
    }

    /**
     * Révocation des sessions en échec ({@code 503}) à partir du {@code call}-ième appel compté depuis cet appel
     * ({@code 2} : la première révocation réussit, la seconde échoue) ; {@code 0} pour l'arrêter.
     */
    void failLogoutFromCall(int call) {
        logoutCalls.set(0);
        logoutFailureFromCall = call;
    }

    /**
     * Révocation des sessions en échec par une exception qui n'est pas une {@link KeycloakAdminException} (erreur
     * inattendue du client, par exemple) ; {@code null} pour l'arrêter.
     */
    void failLogoutUnexpectedly(RuntimeException failure) {
        unexpectedLogoutFailure = failure;
    }

    void loseCreation(LostCreation lost) {
        lostCreation = lost;
    }

    /**
     * Le prochain {@link #createUser} perd la course contre un autre appelant : le compte est créé par celui-ci, avec
     * ces rôles, puis la création reçoit {@code 409} (nom d'utilisateur déjà pris). {@code null} pour l'arrêter.
     */
    void concurrentCreationWithRoles(Set<Role> roles) {
        concurrentCreationWithRoles(roles, Set.of());
    }

    /** Comme {@link #concurrentCreationWithRoles(Set)}, le gagnant ayant aussi ces rôles techniques. */
    void concurrentCreationWithRoles(Set<Role> roles, Set<TechnicalRole> technicalRoles) {
        concurrentCreationRoles = roles;
        concurrentCreationTechnicalRoles = technicalRoles;
    }

    /** Exécuté au début de chaque recherche de compte (par exemple pour sonder les verrous de la base) ; {@code null} pour l'arrêter. */
    void onSearch(Runnable action) {
        onSearch = action;
    }

    /**
     * Exécuté au début de chaque création de compte, avant toute écriture (par exemple pour suspendre l'appelant pendant
     * qu'il tient ses verrous) ; {@code null} pour l'arrêter.
     */
    void onCreate(Runnable action) {
        onCreate = action;
    }

    /** Exécuté au début de chaque modification d'identité d'un compte ; {@code null} pour l'arrêter. */
    void onUpdate(Runnable action) {
        onUpdate = action;
    }

    /** Aucun compte, aucun échec programmé. */
    void reset() {
        failRoleAssignment = false;
        failAfterRoleAssignment = false;
        realmWithoutOfflineAccess = false;
        failDeletion = false;
        failSearch = false;
        failEnabledChange = false;
        failLogout = false;
        unexpectedLogoutFailure = null;
        logoutFailureFromCall = 0;
        logoutCalls.set(0);
        failUpdate = false;
        failRoleRemoval = false;
        lostCreation = LostCreation.NONE;
        concurrentCreationRoles = null;
        concurrentCreationTechnicalRoles = Set.of();
        onSearch = null;
        onCreate = null;
        onUpdate = null;
        clear();
    }

    @Override
    public void updateUser(UUID userId, UserChange change) {
        Runnable probe = onUpdate;
        if (probe != null) {
            probe.run();
        }
        if (failUpdate) {
            throw new KeycloakAdminException("Échec simulé : modification du compte.", 503);
        }
        super.updateUser(userId, change);
    }

    @Override
    public void removeRealmRoles(UUID userId, Set<Role> roles) {
        if (failRoleRemoval) {
            throw new KeycloakAdminException("Échec simulé : retrait des rôles.", 503);
        }
        super.removeRealmRoles(userId, roles);
    }

    @Override
    public UUID createUser(NewKeycloakUser user) {
        Runnable probe = onCreate;
        if (probe != null) {
            probe.run();
        }
        Set<Role> winnerRoles = concurrentCreationRoles;
        if (winnerRoles != null) {
            concurrentCreationRoles = null;
            UUID winner = super.createUser(user);
            super.assignRealmRoles(winner, winnerRoles, concurrentCreationTechnicalRoles);
            throw KeycloakAdminException.conflict(KeycloakAdminException.Conflict.USERNAME);
        }
        switch (lostCreation) {
            case NONE -> {
                return super.createUser(user);
            }
            case BEFORE_KEYCLOAK -> {
                // Rien n'est envoyé : aucun compte.
            }
            case AFTER_KEYCLOAK -> {
                try {
                    super.createUser(user);
                } catch (KeycloakAdminException refused) {
                    // Le refus (409) est perdu, comme l'aurait été l'identifiant.
                }
            }
        }
        throw KeycloakAdminException.creationOutcomeUnknown("Échec simulé : réponse de création perdue.", null, null);
    }

    @Override
    public Optional<ExistingKeycloakUser> findUserByUsername(String username) {
        Runnable probe = onSearch;
        if (probe != null) {
            probe.run();
        }
        if (failSearch) {
            throw new KeycloakAdminException("Échec simulé : recherche du compte.", 503);
        }
        return super.findUserByUsername(username);
    }

    @Override
    public void assignRealmRoles(UUID userId, Set<Role> roles, Set<TechnicalRole> technicalRoles) {
        if (failRoleAssignment) {
            throw new KeycloakAdminException("Échec simulé : attribution des rôles.", 500);
        }
        if (realmWithoutOfflineAccess && technicalRoles.contains(TechnicalRole.OFFLINE_ACCESS)) {
            throw new KeycloakAdminException(
                    "Rôle de royaume offline_access introuvable ou non attribuable dans Keycloak.", (Integer) null);
        }
        super.assignRealmRoles(userId, roles, technicalRoles);
        if (failAfterRoleAssignment) {
            throw new KeycloakAdminException("Échec simulé : réponse d'attribution des rôles perdue.", 503);
        }
    }

    @Override
    public void setEnabled(UUID userId, boolean enabled) {
        if (failEnabledChange) {
            throw new KeycloakAdminException("Échec simulé : activation ou désactivation du compte.", 503);
        }
        super.setEnabled(userId, enabled);
    }

    @Override
    public void logout(UUID userId) {
        RuntimeException unexpected = unexpectedLogoutFailure;
        if (unexpected != null) {
            throw unexpected;
        }
        int call = logoutCalls.incrementAndGet();
        int failFrom = logoutFailureFromCall;
        if (failLogout || (failFrom > 0 && call >= failFrom)) {
            throw new KeycloakAdminException("Échec simulé : révocation des sessions.", 503);
        }
        super.logout(userId);
    }

    @Override
    public void deleteUser(UUID userId) {
        if (failDeletion) {
            throw new KeycloakAdminException("Échec simulé : suppression du compte.", 503);
        }
        super.deleteUser(userId);
    }
}
