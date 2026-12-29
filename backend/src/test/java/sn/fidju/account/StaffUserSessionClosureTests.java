package sn.fidju.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import sn.fidju.account.StaffUserRepository.StoredUser;
import sn.fidju.account.security.AccountSessions;
import sn.fidju.account.security.AccountSessions.Closure;
import sn.fidju.shared.Language;
import sn.fidju.shared.PhoneNumber;

/**
 * Fermeture des sessions STOMP d'un compte par {@code deactivateUser} et {@code updateUser}
 * ({@code docs/api/websocket.md}, section 1), sans base ni serveur : la fin de la transaction est jouée à la main
 * (synchronisations de transaction enregistrées par le service, déclenchées par {@link #commit()} ou
 * {@link #rollback()}), pour vérifier à quel moment la fermeture a lieu.
 *
 * <p><strong>Données de test fictives</strong> : numéros, noms, matricules et permis inventés.
 */
class StaffUserSessionClosureTests {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Instant NOW = Instant.parse("2026-11-18T10:15:30.123Z");
    private static final UUID ACCOUNT = UUID.fromString("5d1f0a8e-0000-4000-8000-00000000f101");
    private static final UUID ADMIN = UUID.fromString("5d1f0a8e-0000-4000-8000-00000000f102");

    private StaffUserRepository users;
    private KeycloakAdminJournal keycloak;
    private AccountDeactivationGuard guard;
    private AccountSessions sessions;
    private StaffUserService deactivation;
    private StaffUserUpdateService update;

    @BeforeEach
    void services() {
        users = mock(StaffUserRepository.class);
        keycloak = mock(KeycloakAdminJournal.class);
        guard = mock(AccountDeactivationGuard.class);
        sessions = mock(AccountSessions.class);
        Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
        deactivation = new StaffUserService(
                users,
                keycloak,
                mock(StaffUserAccessTrace.class),
                new StaticListableBeanFactory(Map.<String, Object>of("guard", guard))
                        .getBeanProvider(AccountDeactivationGuard.class),
                sessions,
                mock(AccountDeletionRepository.class),
                clock);
        update = new StaffUserUpdateService(users, keycloak, mock(StaffUserChangeTrace.class), sessions, clock);
        TransactionSynchronizationManager.initSynchronization();
    }

    @AfterEach
    void endTheTransaction() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    // ---------------------------------------------------------------- désactivation

    /** Aucune fermeture avant la validation ; ACCOUNT_DISABLED une fois la transaction validée. */
    @Test
    void deactivationClosesTheSessionsOnlyAfterTheCommit() {
        when(users.lockStaffById(ACCOUNT)).thenReturn(Optional.of(account(EnumSet.of(Role.OPERATOR), true)));
        when(users.findById(ACCOUNT)).thenReturn(Optional.of(account(EnumSet.of(Role.OPERATOR), false)));

        deactivation.deactivate(ACCOUNT, ADMIN);
        verifyNoInteractions(sessions);

        commit();
        verify(sessions, times(1)).close(ACCOUNT, Closure.ACCOUNT_DISABLED);
    }

    /** Désactivation inachevée dans Keycloak : le compte local inactif est validé, les sessions sont fermées. */
    @Test
    void deactivationLeftIncompleteInKeycloakStillClosesTheSessionsAfterTheCommit() {
        when(users.lockStaffById(ACCOUNT)).thenReturn(Optional.of(account(EnumSet.of(Role.OPERATOR), true)));
        doThrow(new KeycloakAdminException("Échec simulé.", 503)).when(keycloak).setEnabled(ADMIN, ACCOUNT, false);

        assertThatThrownBy(() -> deactivation.deactivate(ACCOUNT, ADMIN))
                .isInstanceOf(IncompleteOperationException.class);
        verifyNoInteractions(sessions);

        commit();
        verify(sessions, times(1)).close(ACCOUNT, Closure.ACCOUNT_DISABLED);
    }

    /** Le dernier appel (révocation des sessions Keycloak) en échec : même résultat. */
    @Test
    void deactivationWithAFailedKeycloakLogoutStillClosesTheSessionsAfterTheCommit() {
        when(users.lockStaffById(ACCOUNT)).thenReturn(Optional.of(account(EnumSet.of(Role.OPERATOR), true)));
        doThrow(new IllegalStateException("Échec simulé.")).when(keycloak).logout(ADMIN, ACCOUNT);

        assertThatThrownBy(() -> deactivation.deactivate(ACCOUNT, ADMIN))
                .isInstanceOf(IncompleteOperationException.class);

        commit();
        verify(sessions, times(1)).close(ACCOUNT, Closure.ACCOUNT_DISABLED);
    }

    /** Compte inconnu ({@code 404}) : aucune fermeture, même après la validation. */
    @Test
    void aDeactivationOfAnUnknownAccountClosesNothing() {
        when(users.lockStaffById(ACCOUNT)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> deactivation.deactivate(ACCOUNT, ADMIN)).isInstanceOf(AccountException.class);

        commit();
        verifyNoInteractions(sessions);
    }

    /** Chauffeur en course ({@code 409 RIDE_IN_PROGRESS}) : aucune fermeture, même après la validation. */
    @Test
    void aDeactivationRefusedForARideInProgressClosesNothing() {
        when(users.lockStaffById(ACCOUNT)).thenReturn(Optional.of(account(EnumSet.of(Role.DRIVER), true)));
        when(guard.hasRideInProgress(ACCOUNT)).thenReturn(true);

        assertThatThrownBy(() -> deactivation.deactivate(ACCOUNT, ADMIN))
                .isInstanceOfSatisfying(AccountException.class, e ->
                        assertThat(e.code()).isEqualTo(AccountException.Code.RIDE_IN_PROGRESS));

        commit();
        verifyNoInteractions(sessions);
    }

    /** Transaction annulée (écriture locale en échec) : le compte n'est pas désactivé, aucune fermeture. */
    @Test
    void aRolledBackDeactivationClosesNothing() {
        when(users.lockStaffById(ACCOUNT)).thenReturn(Optional.of(account(EnumSet.of(Role.OPERATOR), true)));
        doThrow(new IllegalStateException("Échec simulé de l'écriture."))
                .when(users).updateEnabled(any(), org.mockito.ArgumentMatchers.anyBoolean(), any(), any());

        assertThatThrownBy(() -> deactivation.deactivate(ACCOUNT, ADMIN)).isInstanceOf(IllegalStateException.class);

        rollback();
        verifyNoInteractions(sessions);
    }

    /** La réactivation ne ferme rien. */
    @Test
    void anActivationClosesNothing() {
        when(users.lockStaffById(ACCOUNT)).thenReturn(Optional.of(account(EnumSet.of(Role.OPERATOR), false)));
        when(users.findById(ACCOUNT)).thenReturn(Optional.of(account(EnumSet.of(Role.OPERATOR), true)));

        deactivation.activate(ACCOUNT, ADMIN);

        commit();
        verifyNoInteractions(sessions);
    }

    // ---------------------------------------------------------------- rôles modifiés

    /** Rôle retiré : TOKEN_EXPIRED (motif « rôles modifiés ») après la validation, jamais avant, une seule fois. */
    @Test
    void aRemovedRoleClosesTheSessionsAfterTheCommit() {
        found(staff(Role.OPERATOR, Role.SUPPORT));

        update.update(ACCOUNT, parse("{\"roles\":[\"OPERATOR\"]}"), ADMIN);
        verifyNoInteractions(sessions);

        commit();
        verify(sessions, times(1)).close(ACCOUNT, Closure.ROLES_CHANGED);
        assertThat(Closure.ROLES_CHANGED.code()).isEqualTo(sn.fidju.shared.RealtimeRefusal.Code.TOKEN_EXPIRED);
    }

    /** Rôle du back-office ajouté (deux révocations des sessions Keycloak) : une seule fermeture. */
    @Test
    void anAddedRoleClosesTheSessionsOnceAfterTheCommit() {
        found(operator());

        update.update(ACCOUNT, parse("{\"roles\":[\"OPERATOR\",\"ADMIN\"]}"), ADMIN);
        verifyNoInteractions(sessions);

        commit();
        verify(sessions, times(1)).close(ACCOUNT, Closure.ROLES_CHANGED);
    }

    /** Nom seul modifié, ou rôles identiques : aucune fermeture. */
    @Test
    void aChangeWithoutAnyRoleChangeClosesNothing() {
        found(operator());

        update.update(ACCOUNT, parse("{\"firstName\":\"Nouveau\"}"), ADMIN);
        update.update(ACCOUNT, parse("{\"roles\":[\"OPERATOR\"]}"), ADMIN);

        commit();
        verifyNoInteractions(sessions);
    }

    /** Ajout en échec dans Keycloak : transaction annulée, sessions fermées quand même (rôles peut-être changés). */
    @Test
    void aFailedAssignmentStillClosesTheSessionsAfterTheRollback() {
        found(driver());
        KeycloakAdminException failure = new KeycloakAdminException("Échec simulé.", 503);
        doThrow(failure).when(keycloak).assignRealmRoles(any(), any(), any());

        assertThatThrownBy(() -> update.update(ACCOUNT, parse("{\"roles\":[\"DRIVER\",\"SUPPORT\"]}"), ADMIN))
                .isSameAs(failure);
        verifyNoInteractions(sessions);

        rollback();
        verify(sessions, times(1)).close(ACCOUNT, Closure.ROLES_CHANGED);
    }

    /** Révocation finale en échec après l'ajout : même résultat. */
    @Test
    void aFailedFinalLogoutStillClosesTheSessionsAfterTheRollback() {
        found(driver());
        KeycloakAdminException failure = new KeycloakAdminException("Échec simulé.", 503);
        doNothing().doThrow(failure).when(keycloak).logout(any(), any());

        assertThatThrownBy(() -> update.update(ACCOUNT, parse("{\"roles\":[\"DRIVER\",\"ADMIN\"]}"), ADMIN))
                .isSameAs(failure);

        rollback();
        verify(sessions, times(1)).close(ACCOUNT, Closure.ROLES_CHANGED);
    }

    /** Révocation finale en échec après un simple retrait : même résultat. */
    @Test
    void aFailedLogoutAfterARemovalStillClosesTheSessionsAfterTheRollback() {
        found(staff(Role.OPERATOR, Role.SUPPORT));
        KeycloakAdminException failure = new KeycloakAdminException("Échec simulé.", 503);
        doThrow(failure).when(keycloak).logout(any(), any());

        assertThatThrownBy(() -> update.update(ACCOUNT, parse("{\"roles\":[\"OPERATOR\"]}"), ADMIN))
                .isSameAs(failure);

        rollback();
        verify(sessions, times(1)).close(ACCOUNT, Closure.ROLES_CHANGED);
    }

    /** Retrait en échec : l'appel a été tenté, sessions fermées après l'annulation. */
    @Test
    void aFailedRemovalStillClosesTheSessionsAfterTheRollback() {
        found(staff(Role.OPERATOR, Role.SUPPORT));
        doThrow(new KeycloakAdminException("Échec simulé.", 503)).when(keycloak).removeRealmRoles(any(), any(), any());

        assertThatThrownBy(() -> update.update(ACCOUNT, parse("{\"roles\":[\"OPERATOR\"]}"), ADMIN))
                .isInstanceOf(KeycloakAdminException.class);

        rollback();
        verify(sessions, times(1)).close(ACCOUNT, Closure.ROLES_CHANGED);
    }

    /** Mise à jour de l'identité refusée ou en échec, avant les rôles : aucune fermeture. */
    @Test
    void aFailureOfTheIdentityUpdateBeforeTheRolesClosesNothing() {
        found(staff(Role.OPERATOR, Role.SUPPORT));
        doThrow(new KeycloakAdminException("Échec simulé.", 503)).when(keycloak).updateUser(any(), any(), any());

        assertThatThrownBy(() -> update.update(ACCOUNT, parse("{\"firstName\":\"N\",\"roles\":[\"OPERATOR\"]}"), ADMIN))
                .isInstanceOf(KeycloakAdminException.class);
        rollback();

        verifyNoInteractions(sessions);
    }

    /** Conflit {@code 409} de Keycloak sur l'identité, avant les rôles : aucune fermeture. */
    @Test
    void aKeycloakConflictOnTheIdentityClosesNothing() {
        found(staff(Role.OPERATOR, Role.SUPPORT));
        doThrow(KeycloakAdminException.conflict(KeycloakAdminException.Conflict.EMAIL))
                .when(keycloak).updateUser(any(), any(), any());

        assertThatThrownBy(() -> update.update(
                        ACCOUNT, parse("{\"email\":\"autre@fidju.test\",\"roles\":[\"OPERATOR\"]}"), ADMIN))
                .isInstanceOf(AccountException.class);
        commit();

        verifyNoInteractions(sessions);
    }

    /** Refus {@code 404}, {@code 400}, {@code 422} et {@code 409} local : aucune fermeture, même après la validation. */
    @Test
    void theRefusalsDecidedBeforeKeycloakCloseNothing() {
        // 404
        when(users.lockStaffById(ACCOUNT)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> update.update(ACCOUNT, parse("{\"roles\":[\"OPERATOR\"]}"), ADMIN))
                .isInstanceOf(AccountException.class);

        // 400 : profil chauffeur sans le rôle DRIVER, et 422 : rôle DRIVER sans profil.
        when(users.lockStaffById(ACCOUNT)).thenReturn(Optional.of(operator()));
        assertThatThrownBy(() -> update.update(ACCOUNT, parse(
                        "{\"driverProfile\":{\"employeeNumber\":\"FDJ-0902\",\"licenseNumber\":\"ZG-0902\"}}"), ADMIN))
                .isInstanceOf(AccountException.class);
        assertThatThrownBy(() -> update.update(ACCOUNT, parse("{\"roles\":[\"OPERATOR\",\"DRIVER\"]}"), ADMIN))
                .isInstanceOf(AccountException.class);

        // 409 local : numéro déjà pris par un autre compte, avec un changement de rôles dans la même requête.
        when(users.phoneNumberTakenByOther(any(), any())).thenReturn(true);
        assertThatThrownBy(() -> update.update(
                        ACCOUNT, parse("{\"phoneNumber\":\"+221770000998\",\"roles\":[\"SUPPORT\"]}"), ADMIN))
                .isInstanceOf(AccountException.class);

        commit();
        verifyNoInteractions(sessions);
        verifyNoInteractions(keycloak);
    }

    // ---------------------------------------------------------------- outils

    /** Fin de transaction validée : {@code afterCommit} puis {@code afterCompletion}, comme Spring. */
    private void commit() {
        List<TransactionSynchronization> registered = TransactionSynchronizationManager.getSynchronizations();
        registered.forEach(TransactionSynchronization::afterCommit);
        registered.forEach(synchronization -> synchronization.afterCompletion(TransactionSynchronization.STATUS_COMMITTED));
        TransactionSynchronizationManager.clearSynchronization();
    }

    /** Fin de transaction annulée : seulement {@code afterCompletion}. */
    private void rollback() {
        List<TransactionSynchronization> registered = TransactionSynchronizationManager.getSynchronizations();
        registered.forEach(
                synchronization -> synchronization.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK));
        TransactionSynchronizationManager.clearSynchronization();
    }

    private void found(StoredUser user) {
        when(users.lockStaffById(ACCOUNT)).thenReturn(Optional.of(user));
        when(users.findById(ACCOUNT)).thenReturn(Optional.of(user));
    }

    private static StaffUserUpdate parse(String body) {
        try {
            return StaffUserRules.userUpdate(JSON.readTree(body));
        } catch (java.io.IOException e) {
            throw new IllegalArgumentException(e);
        }
    }

    private static StoredUser account(Set<Role> roles, boolean enabled) {
        boolean driver = roles.contains(Role.DRIVER);
        return new StoredUser(
                ACCOUNT,
                PhoneNumber.of("+221770000991"),
                null,
                "Prénom",
                "Fictif",
                Language.FR,
                roles,
                enabled,
                Instant.parse("2026-11-01T08:00:00Z"),
                driver ? "FDJ-0991" : null,
                driver ? "ZG-PERMIS-0991" : null);
    }

    private static StoredUser driver() {
        return new StoredUser(ACCOUNT, PhoneNumber.of("+221770000901"), "chauffeur9@fidju.test", "Prénom", "Fictif",
                Language.FR, Set.of(Role.DRIVER), true, Instant.parse("2026-11-01T08:00:00Z"), "FDJ-0901", "ZG-0901");
    }

    private static StoredUser staff(Role... roles) {
        return new StoredUser(ACCOUNT, PhoneNumber.of("+221770000903"), null, "Autre", "Fictive", null,
                Set.of(roles), true, Instant.parse("2026-11-01T08:00:00Z"), null, null);
    }

    private static StoredUser operator() {
        return staff(Role.OPERATOR);
    }
}
