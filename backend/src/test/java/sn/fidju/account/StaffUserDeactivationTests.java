package sn.fidju.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.EnumSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.transaction.annotation.Transactional;
import sn.fidju.account.StaffUserRepository.StoredUser;
import sn.fidju.account.StaffUserViews.User;
import sn.fidju.account.security.AccountSessions;
import sn.fidju.shared.Language;
import sn.fidju.shared.PhoneNumber;

/**
 * Désactivation et réactivation d'un compte (L1-ACC-02, {@code deactivateUser} et {@code activateUser}), sans base :
 * ordre des écritures, refus {@code 409 RIDE_IN_PROGRESS} d'un chauffeur en course, {@code 404}, renvoi sur un compte
 * déjà dans l'état demandé, échec de Keycloak. Le comportement par HTTP et en base est couvert par
 * {@link StaffUserDeactivationApiIntegrationTests}.
 *
 * <p><strong>Données de test fictives</strong> : numéro, noms, matricule et permis inventés.
 */
class StaffUserDeactivationTests {

    private static final Instant NOW = Instant.parse("2026-11-08T10:15:30.123456Z");
    private static final Instant NOW_MILLIS = Instant.parse("2026-11-08T10:15:30.123Z");
    private static final UUID ACCOUNT = UUID.fromString("5d1f0a8e-0000-4000-8000-00000000d801");
    private static final UUID ADMIN = UUID.fromString("5d1f0a8e-0000-4000-8000-00000000d802");

    private StaffUserRepository users;
    private KeycloakAdminJournal keycloak;
    private AccountDeactivationGuard guard;
    private AccountSessions sessions;
    private StaffUserService service;

    @BeforeEach
    void service() {
        users = mock(StaffUserRepository.class);
        keycloak = mock(KeycloakAdminJournal.class);
        guard = mock(AccountDeactivationGuard.class);
        sessions = mock(AccountSessions.class);
        StaticListableBeanFactory guards = new StaticListableBeanFactory(Map.<String, Object>of("guard", guard));
        service = new StaffUserService(
                users,
                keycloak,
                mock(StaffUserAccessTrace.class),
                guards.getBeanProvider(AccountDeactivationGuard.class),
                sessions,
                mock(AccountDeletionRepository.class),
                Clock.fixed(NOW, ZoneOffset.UTC));
    }

    // ---------------------------------------------------------------- désactivation

    /** Compte local marqué inactif, puis compte désactivé dans Keycloak, puis sessions révoquées. */
    @Test
    void deactivationDisablesLocallyThenInKeycloakThenRevokesTheSessions() {
        when(users.lockStaffById(ACCOUNT)).thenReturn(Optional.of(account(EnumSet.of(Role.DRIVER), true)));
        when(users.findById(ACCOUNT)).thenReturn(Optional.of(account(EnumSet.of(Role.DRIVER), false)));

        User user = service.deactivate(ACCOUNT, ADMIN);

        assertThat(user.id()).isEqualTo(ACCOUNT);
        assertThat(user.enabled()).isFalse();
        InOrder order = inOrder(guard, users, keycloak);
        order.verify(guard).hasRideInProgress(ACCOUNT);
        order.verify(users).updateEnabled(ACCOUNT, false, ADMIN, NOW_MILLIS);
        order.verify(keycloak).setEnabled(ADMIN, ACCOUNT, false);
        order.verify(keycloak).logout(ADMIN, ACCOUNT);
    }

    /** Chauffeur en course : {@code 409 RIDE_IN_PROGRESS}, rien n'est changé, Keycloak n'est pas appelé. */
    @Test
    void aDriverOnARideIsNotDeactivated() {
        when(users.lockStaffById(ACCOUNT)).thenReturn(Optional.of(account(EnumSet.of(Role.DRIVER), true)));
        when(guard.hasRideInProgress(ACCOUNT)).thenReturn(true);

        assertThatThrownBy(() -> service.deactivate(ACCOUNT, ADMIN))
                .isInstanceOfSatisfying(AccountException.class, e -> {
                    assertThat(e.code()).isEqualTo(AccountException.Code.RIDE_IN_PROGRESS);
                    assertThat(e.code().httpStatus()).isEqualTo(409);
                });
        verify(users, never()).updateEnabled(any(), anyBoolean(), any(), any());
        verifyNoInteractions(keycloak);
    }

    /** Compte du back-office : la course n'est pas cherchée. */
    @Test
    void aBackOfficeAccountIsDeactivatedWithoutLookingForARide() {
        when(users.lockStaffById(ACCOUNT)).thenReturn(Optional.of(account(EnumSet.of(Role.OPERATOR), true)));
        when(users.findById(ACCOUNT)).thenReturn(Optional.of(account(EnumSet.of(Role.OPERATOR), false)));

        service.deactivate(ACCOUNT, ADMIN);

        verifyNoInteractions(guard);
        verify(keycloak).setEnabled(ADMIN, ACCOUNT, false);
        verify(keycloak).logout(ADMIN, ACCOUNT);
    }

    /** Compte inconnu, ou passager seul : {@code 404}, rien n'est changé. */
    @Test
    void anUnknownAccountIsNotFound() {
        when(users.lockStaffById(ACCOUNT)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.deactivate(ACCOUNT, ADMIN))
                .isInstanceOfSatisfying(AccountException.class, e -> assertThat(e.code())
                        .isEqualTo(AccountException.Code.RESOURCE_NOT_FOUND));
        assertThatThrownBy(() -> service.activate(ACCOUNT, ADMIN))
                .isInstanceOfSatisfying(AccountException.class, e -> assertThat(e.code())
                        .isEqualTo(AccountException.Code.RESOURCE_NOT_FOUND));
        verifyNoInteractions(keycloak, guard);
        verify(users, never()).updateEnabled(any(), anyBoolean(), any(), any());
    }

    /**
     * Compte déjà inactif : la ligne locale n'est pas réécrite (auteur et heure de la désactivation gardés), mais
     * Keycloak est rappelé, pour réparer une désactivation interrompue.
     */
    @Test
    void anAlreadyDisabledAccountIsDisabledAgainInKeycloakOnly() {
        when(users.lockStaffById(ACCOUNT)).thenReturn(Optional.of(account(EnumSet.of(Role.SUPPORT), false)));
        when(users.findById(ACCOUNT)).thenReturn(Optional.of(account(EnumSet.of(Role.SUPPORT), false)));

        assertThat(service.deactivate(ACCOUNT, ADMIN).enabled()).isFalse();

        verify(users, never()).updateEnabled(any(), anyBoolean(), any(), any());
        verify(keycloak).setEnabled(ADMIN, ACCOUNT, false);
        verify(keycloak).logout(ADMIN, ACCOUNT);
    }

    /**
     * Révocation des sessions en échec : le compte local est marqué inactif avant l'appel, et l'échec remonte en
     * {@link IncompleteOperationException}, que la transaction ne défait pas (compte local inactif validé).
     */
    @Test
    void aLogoutFailureKeepsTheAccountDisabledLocally() throws NoSuchMethodException {
        when(users.lockStaffById(ACCOUNT)).thenReturn(Optional.of(account(EnumSet.of(Role.DRIVER), true)));
        KeycloakAdminException failure = new KeycloakAdminException("Échec simulé.", 503);
        doThrow(failure).when(keycloak).logout(ADMIN, ACCOUNT);

        assertThatThrownBy(() -> service.deactivate(ACCOUNT, ADMIN))
                .isInstanceOf(IncompleteOperationException.class)
                .hasCause(failure);
        InOrder order = inOrder(users, keycloak);
        order.verify(users).updateEnabled(ACCOUNT, false, ADMIN, NOW_MILLIS);
        order.verify(keycloak).setEnabled(ADMIN, ACCOUNT, false);
        order.verify(keycloak).logout(ADMIN, ACCOUNT);
        assertThat(StaffUserService.class
                        .getMethod("deactivate", UUID.class, UUID.class)
                        .getAnnotation(Transactional.class)
                        .noRollbackFor())
                .contains(IncompleteOperationException.class, AccountException.class);
    }

    /**
     * Désactivation dans Keycloak en échec (sa réponse a pu être perdue après son traitement) : compte local inactif
     * gardé de même, sessions non révoquées ; le renvoi refera les deux appels.
     */
    @Test
    void aKeycloakDisableFailureAlsoKeepsTheAccountDisabledLocally() {
        when(users.lockStaffById(ACCOUNT)).thenReturn(Optional.of(account(EnumSet.of(Role.ADMIN), true)));
        KeycloakAdminException failure = new KeycloakAdminException("Échec simulé.", (Integer) null);
        doThrow(failure).when(keycloak).setEnabled(ADMIN, ACCOUNT, false);

        assertThatThrownBy(() -> service.deactivate(ACCOUNT, ADMIN))
                .isInstanceOf(IncompleteOperationException.class)
                .hasCause(failure);
        verify(users).updateEnabled(ACCOUNT, false, ADMIN, NOW_MILLIS);
        verify(keycloak, never()).logout(any(), any());
    }

    /**
     * Échec inattendu pendant les appels à Keycloak ({@link RuntimeException} qui n'est pas une
     * {@link KeycloakAdminException} : erreur du client HTTP, par exemple) : traité comme un échec de Keycloak, le
     * compte local reste inactif ({@link IncompleteOperationException}, que la transaction ne défait pas), cause
     * d'origine conservée.
     */
    @Test
    void anUnexpectedFailureDuringTheKeycloakCallsAlsoKeepsTheAccountDisabledLocally() {
        when(users.lockStaffById(ACCOUNT)).thenReturn(Optional.of(account(EnumSet.of(Role.DRIVER), true)));
        IllegalStateException failure = new IllegalStateException("Échec simulé.");
        doThrow(failure).when(keycloak).logout(ADMIN, ACCOUNT);

        assertThatThrownBy(() -> service.deactivate(ACCOUNT, ADMIN))
                .isInstanceOf(IncompleteOperationException.class)
                .hasCause(failure)
                .hasMessage("Désactivation inachevée dans Keycloak : compte inactif dans le cœur, à renvoyer.");
        InOrder order = inOrder(users, keycloak);
        order.verify(users).updateEnabled(ACCOUNT, false, ADMIN, NOW_MILLIS);
        order.verify(keycloak).setEnabled(ADMIN, ACCOUNT, false);
        order.verify(keycloak).logout(ADMIN, ACCOUNT);
    }

    /** Échec inattendu sur la désactivation dans Keycloak : compte local inactif gardé, sessions non révoquées. */
    @Test
    void anUnexpectedFailureOnTheKeycloakDisableAlsoKeepsTheAccountDisabledLocally() {
        when(users.lockStaffById(ACCOUNT)).thenReturn(Optional.of(account(EnumSet.of(Role.ADMIN), true)));
        RuntimeException failure = new RuntimeException("Échec simulé.");
        doThrow(failure).when(keycloak).setEnabled(ADMIN, ACCOUNT, false);

        assertThatThrownBy(() -> service.deactivate(ACCOUNT, ADMIN))
                .isInstanceOf(IncompleteOperationException.class)
                .hasCause(failure);
        verify(users).updateEnabled(ACCOUNT, false, ADMIN, NOW_MILLIS);
        verify(keycloak, never()).logout(any(), any());
    }

    /** Réactivation en échec dans Keycloak : l'exception d'origine remonte (la transaction est annulée). */
    @Test
    void aKeycloakFailureOnActivationIsRaisedAsIs() {
        when(users.lockStaffById(ACCOUNT)).thenReturn(Optional.of(account(EnumSet.of(Role.ADMIN), false)));
        KeycloakAdminException failure = new KeycloakAdminException("Échec simulé.", 503);
        doThrow(failure).when(keycloak).setEnabled(ADMIN, ACCOUNT, true);

        assertThatThrownBy(() -> service.activate(ACCOUNT, ADMIN)).isSameAs(failure);
    }

    // ---------------------------------------------------------------- réactivation

    /** Compte local marqué actif, puis compte réactivé dans Keycloak ; ni course cherchée, ni session touchée. */
    @Test
    void activationEnablesLocallyThenInKeycloak() {
        when(users.lockStaffById(ACCOUNT)).thenReturn(Optional.of(account(EnumSet.of(Role.DRIVER), false)));
        when(users.findById(ACCOUNT)).thenReturn(Optional.of(account(EnumSet.of(Role.DRIVER), true)));

        assertThat(service.activate(ACCOUNT, ADMIN).enabled()).isTrue();

        InOrder order = inOrder(users, keycloak);
        order.verify(users).updateEnabled(ACCOUNT, true, ADMIN, NOW_MILLIS);
        order.verify(keycloak).setEnabled(ADMIN, ACCOUNT, true);
        verify(keycloak, never()).logout(any(), any());
        verifyNoInteractions(guard);
    }

    /** Compte déjà actif : la ligne locale n'est pas réécrite, Keycloak est rappelé. */
    @Test
    void anAlreadyEnabledAccountIsEnabledAgainInKeycloakOnly() {
        when(users.lockStaffById(ACCOUNT)).thenReturn(Optional.of(account(EnumSet.of(Role.DRIVER), true)));
        when(users.findById(ACCOUNT)).thenReturn(Optional.of(account(EnumSet.of(Role.DRIVER), true)));

        service.activate(ACCOUNT, ADMIN);

        verify(users, never()).updateEnabled(any(), anyBoolean(), any(), any());
        verify(keycloak).setEnabled(ADMIN, ACCOUNT, true);
    }

    // ---------------------------------------------------------------- outils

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
}
