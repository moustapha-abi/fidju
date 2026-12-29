package sn.fidju.account;

import java.sql.Types;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import sn.fidju.account.KeycloakAdmin.ExistingKeycloakUser;
import sn.fidju.account.KeycloakAdmin.NewKeycloakUser;
import sn.fidju.shared.IdGenerator;

/**
 * Seul point d'appel de {@link KeycloakAdmin} : chaque appel d'administration, réussi ou non, est inscrit au journal
 * d'audit (table {@code keycloak_admin_calls}, migrations V17, V29 et V30 ; C22, issue #52 ; dossier de conception,
 * section 8) avec l'auteur, l'action, le compte visé, les rôles attribués (noms de royaume, techniques compris), le
 * résultat, le statut HTTP d'un échec et l'heure du serveur (UTC), et journalisé ({@code INFO} ou {@code WARN}) avec les mêmes champs.
 *
 * <p>Ni mot de passe, ni secret, ni jeton, ni nom, ni numéro, ni courriel : seulement des identifiants et des rôles.
 *
 * <p>La ligne est écrite dans sa propre transaction ({@code REQUIRES_NEW}) : elle reste quand l'opération qui a fait
 * l'appel est annulée, et elle peut être écrite après la fin de cette opération (compensation). Si elle ne peut pas être
 * écrite, l'appel n'échoue pas pour autant (un compte déjà créé dans Keycloak ne doit pas rester sans compensation) :
 * l'échec est journalisé en {@code ERROR}, la ligne de journal applicatif restant la trace de l'appel.
 */
@Component
class KeycloakAdminJournal {

    private static final Logger log = LoggerFactory.getLogger(KeycloakAdminJournal.class);

    /** Action journalisée ({@code keycloak_admin_calls_action_ck}). */
    enum Action {
        CREATE_USER,
        FIND_USER,
        ASSIGN_REALM_ROLES,
        DELETE_USER,
        DISABLE_USER,
        ENABLE_USER,
        LOGOUT_USER,
        UPDATE_USER,
        REMOVE_REALM_ROLES
    }

    private static final String INSERT = "INSERT INTO fidju.keycloak_admin_calls"
            + " (id, occurred_at, actor_id, action, target_user_id, roles, outcome, http_status)"
            + " VALUES (:id, :occurredAt, :actorId, :action, :targetUserId,"
            + " CAST(string_to_array(:roles, ',') AS varchar(20)[]), :outcome, :httpStatus)";

    private final KeycloakAdmin keycloak;
    private final NamedParameterJdbcTemplate jdbc;
    private final TransactionTemplate newTransaction;
    private final IdGenerator ids;
    private final Clock clock;

    KeycloakAdminJournal(
            KeycloakAdmin keycloak,
            NamedParameterJdbcTemplate jdbc,
            PlatformTransactionManager transactionManager,
            IdGenerator ids,
            Clock clock) {
        this.keycloak = keycloak;
        this.jdbc = jdbc;
        this.newTransaction = new TransactionTemplate(transactionManager);
        this.newTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.ids = ids;
        this.clock = clock;
    }

    /** {@link KeycloakAdmin#createUser}, journalisé. */
    UUID createUser(UUID actorId, NewKeycloakUser user) {
        UUID userId;
        try {
            userId = keycloak.createUser(user);
        } catch (RuntimeException e) {
            record(actorId, Action.CREATE_USER, null, null, e);
            throw e;
        }
        record(actorId, Action.CREATE_USER, userId, null, null);
        return userId;
    }

    /**
     * {@link KeycloakAdmin#findUserByUsername}, journalisé : le compte visé est le compte trouvé (aucun s'il n'existe
     * pas) ; le nom d'utilisateur cherché (matricule, numéro ou nom opaque d'un passager) n'est ni écrit ni journalisé.
     */
    Optional<ExistingKeycloakUser> findUserByUsername(UUID actorId, String username) {
        Optional<ExistingKeycloakUser> found;
        try {
            found = keycloak.findUserByUsername(username);
        } catch (RuntimeException e) {
            record(actorId, Action.FIND_USER, null, null, e);
            throw e;
        }
        record(actorId, Action.FIND_USER, found.map(ExistingKeycloakUser::id).orElse(null), null, null);
        return found;
    }

    /** {@link KeycloakAdmin#assignRealmRoles(UUID, Set)}, journalisé : rôles du contrat seulement (comptes du personnel). */
    void assignRealmRoles(UUID actorId, UUID userId, Set<Role> roles) {
        try {
            keycloak.assignRealmRoles(userId, roles);
        } catch (RuntimeException e) {
            record(actorId, Action.ASSIGN_REALM_ROLES, userId, names(roles, Set.of()), e);
            throw e;
        }
        record(actorId, Action.ASSIGN_REALM_ROLES, userId, names(roles, Set.of()), null);
    }

    /**
     * {@link KeycloakAdmin#assignRealmRoles(UUID, Set, Set)}, journalisé : une seule ligne, avec les rôles du contrat et
     * les rôles techniques (noms de royaume, par exemple {@code PASSENGER,offline_access}). Chemin du compte passager.
     */
    void assignRealmRoles(UUID actorId, UUID userId, Set<Role> roles, Set<TechnicalRole> technicalRoles) {
        try {
            keycloak.assignRealmRoles(userId, roles, technicalRoles);
        } catch (RuntimeException e) {
            record(actorId, Action.ASSIGN_REALM_ROLES, userId, names(roles, technicalRoles), e);
            throw e;
        }
        record(actorId, Action.ASSIGN_REALM_ROLES, userId, names(roles, technicalRoles), null);
    }

    /** {@link KeycloakAdmin#removeRealmRoles}, journalisé ({@code REMOVE_REALM_ROLES}, avec les rôles retirés). */
    void removeRealmRoles(UUID actorId, UUID userId, Set<Role> roles) {
        try {
            keycloak.removeRealmRoles(userId, roles);
        } catch (RuntimeException e) {
            record(actorId, Action.REMOVE_REALM_ROLES, userId, names(roles, Set.of()), e);
            throw e;
        }
        record(actorId, Action.REMOVE_REALM_ROLES, userId, names(roles, Set.of()), null);
    }

    /**
     * {@link KeycloakAdmin#updateUser}, journalisé ({@code UPDATE_USER}) : ni le nom d'utilisateur, ni le nom, ni le
     * courriel ne sont écrits ; les champs changés sont dans le journal des modifications ({@link StaffUserChangeTrace}).
     */
    void updateUser(UUID actorId, UUID userId, KeycloakAdmin.UserChange change) {
        try {
            keycloak.updateUser(userId, change);
        } catch (RuntimeException e) {
            record(actorId, Action.UPDATE_USER, userId, null, e);
            throw e;
        }
        record(actorId, Action.UPDATE_USER, userId, null, null);
    }

    /** {@link KeycloakAdmin#setEnabled}, journalisé ({@code ENABLE_USER} ou {@code DISABLE_USER}). */
    void setEnabled(UUID actorId, UUID userId, boolean enabled) {
        Action action = enabled ? Action.ENABLE_USER : Action.DISABLE_USER;
        try {
            keycloak.setEnabled(userId, enabled);
        } catch (RuntimeException e) {
            record(actorId, action, userId, null, e);
            throw e;
        }
        record(actorId, action, userId, null, null);
    }

    /** {@link KeycloakAdmin#logout}, journalisé ({@code LOGOUT_USER}). */
    void logout(UUID actorId, UUID userId) {
        try {
            keycloak.logout(userId);
        } catch (RuntimeException e) {
            record(actorId, Action.LOGOUT_USER, userId, null, e);
            throw e;
        }
        record(actorId, Action.LOGOUT_USER, userId, null, null);
    }

    /** {@link KeycloakAdmin#deleteUser}, journalisé ({@code DELETE_USER}) : effacement d'un compte passager. */
    void deleteUser(UUID actorId, UUID userId) {
        try {
            keycloak.deleteUser(userId);
        } catch (RuntimeException e) {
            record(actorId, Action.DELETE_USER, userId, null, e);
            throw e;
        }
        record(actorId, Action.DELETE_USER, userId, null, null);
    }

    /**
     * Compensation : suppression d'un compte créé dans Keycloak par une opération annulée ensuite. Ne lève jamais
     * d'exception (appelée après la fin de la transaction) : un échec est journalisé en {@code ERROR}, avec
     * l'identifiant du compte à supprimer à la main.
     */
    void compensate(UUID actorId, UUID userId) {
        try {
            keycloak.deleteUser(userId);
        } catch (RuntimeException e) {
            record(actorId, Action.DELETE_USER, userId, null, e);
            log.error("Compensation impossible : le compte Keycloak {} reste à supprimer à la main ({}).",
                    userId, e.getClass().getSimpleName());
            return;
        }
        record(actorId, Action.DELETE_USER, userId, null, null);
    }

    /** Noms de royaume, triés (stables d'une ligne à l'autre) ; liste vide sans aucun rôle. */
    private static List<String> names(Set<Role> roles, Set<TechnicalRole> technicalRoles) {
        return Stream.concat(roles.stream().map(Role::name), technicalRoles.stream().map(TechnicalRole::realmRoleName))
                .sorted()
                .toList();
    }

    private void record(UUID actorId, Action action, UUID targetUserId, List<String> roles, RuntimeException failure) {
        Instant now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        String outcome = failure == null ? "SUCCEEDED" : "FAILED";
        Integer httpStatus = failure instanceof KeycloakAdminException keycloakFailure
                ? keycloakFailure.httpStatus()
                : null;
        String roleList = roles == null ? null : String.join(",", roles);
        if (failure == null) {
            log.info("Administration Keycloak : action={}, auteur={}, cible={}, rôles={}, résultat={}.",
                    action, actorId, targetUserId, roleList, outcome);
        } else {
            log.warn("Administration Keycloak : action={}, auteur={}, cible={}, rôles={}, résultat={}, statut={}.",
                    action, actorId, targetUserId, roleList, outcome, httpStatus);
        }
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("id", ids.newId())
                .addValue("occurredAt", now.atOffset(ZoneOffset.UTC), Types.TIMESTAMP_WITH_TIMEZONE)
                .addValue("actorId", actorId)
                .addValue("action", action.name())
                .addValue("targetUserId", targetUserId, Types.OTHER)
                .addValue("roles", roleList, Types.VARCHAR)
                .addValue("outcome", outcome)
                .addValue("httpStatus", httpStatus, Types.INTEGER);
        try {
            newTransaction.executeWithoutResult(status -> jdbc.update(INSERT, parameters));
        } catch (RuntimeException e) {
            // Base indisponible, transaction impossible… : l'appel à Keycloak a eu lieu, sa trace reste la ligne
            // ci-dessus.
            log.error("Journal d'audit Keycloak non écrit : action={}, auteur={}, cible={}, résultat={} ({}).",
                    action, actorId, targetUserId, outcome, e.getClass().getSimpleName());
        }
    }
}
