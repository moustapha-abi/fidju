package sn.fidju.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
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
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.transaction.annotation.Transactional;
import sn.fidju.account.StaffUserRepository.StoredUser;
import sn.fidju.account.StaffUserUpdate.Field;
import sn.fidju.account.StaffUserViews.User;
import sn.fidju.account.security.AccountSessions;
import sn.fidju.shared.Language;
import sn.fidju.shared.PhoneNumber;

/**
 * Modification d'un compte ({@code updateUser}), sans base : verrous, refus décidés avant toute écriture, ordre des
 * appels à Keycloak (identité, retraits, révocation, ajouts, révocation à tout changement de rôles), compensation des rôles du back-office, traduction des conflits de Keycloak, annulation sur un échec de
 * Keycloak, journal des modifications. Le comportement par HTTP et en base est couvert par
 * {@link StaffUserUpdateApiIntegrationTests}.
 *
 * <p><strong>Données de test fictives</strong> : numéros, noms, matricules et permis inventés.
 */
class StaffUserUpdateServiceTests {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Instant NOW = Instant.parse("2026-11-08T10:15:30.123456Z");
    private static final Instant NOW_MILLIS = Instant.parse("2026-11-08T10:15:30.123Z");
    private static final UUID ACCOUNT = UUID.fromString("5d1f0a8e-0000-4000-8000-00000000e901");
    private static final UUID ADMIN = UUID.fromString("5d1f0a8e-0000-4000-8000-00000000e902");

    private StaffUserRepository users;
    private KeycloakAdminJournal keycloak;
    private StaffUserChangeTrace trace;
    private AccountSessions sessions;
    private StaffUserUpdateService service;

    @BeforeEach
    void service() {
        users = mock(StaffUserRepository.class);
        keycloak = mock(KeycloakAdminJournal.class);
        trace = mock(StaffUserChangeTrace.class);
        sessions = mock(AccountSessions.class);
        service = new StaffUserUpdateService(users, keycloak, trace, sessions, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void locksThenCallsKeycloakInOrderThenWritesAndTraces() {
        StoredUser driver = driver();
        when(users.lockStaffById(ACCOUNT)).thenReturn(Optional.of(driver));
        when(users.findById(ACCOUNT)).thenReturn(Optional.of(driver));

        User user = service.update(ACCOUNT, parse("{\"firstName\":\"Nouveau\",\"roles\":[\"SUPPORT\",\"OPERATOR\"]}"),
                ADMIN);

        assertThat(user.id()).isEqualTo(ACCOUNT);
        InOrder order = inOrder(users, keycloak, trace);
        order.verify(users).lockDirectory();
        order.verify(users).lockStaffById(ACCOUNT);
        order.verify(keycloak).updateUser(eq(ADMIN), eq(ACCOUNT), any(KeycloakAdmin.UserChange.class));
        order.verify(keycloak).removeRealmRoles(ADMIN, ACCOUNT, EnumSet.of(Role.DRIVER));
        // Rôle du back-office ajouté : sessions révoquées avant l'ajout, puis de nouveau après (ADR 0020).
        order.verify(keycloak).logout(ADMIN, ACCOUNT);
        order.verify(keycloak).assignRealmRoles(ADMIN, ACCOUNT, EnumSet.of(Role.OPERATOR, Role.SUPPORT));
        order.verify(keycloak).logout(ADMIN, ACCOUNT);
        order.verify(users).update(eq(ACCOUNT), any(StaffUserUpdate.Result.class), eq(ADMIN), eq(NOW_MILLIS));
        order.verify(trace).record(ACCOUNT, ADMIN, NOW_MILLIS, List.of(Field.FIRST_NAME, Field.ROLES));
    }

    /**
     * Aucun compte du personnel ne reçoit un rôle technique (ADR 0086, {@code offline_access} pour les seuls passagers) :
     * la modification n'appelle que l'attribution des rôles du contrat, jamais celle qui porte des rôles techniques.
     */
    @Test
    void aStaffUpdateNeverAssignsATechnicalRole() {
        StoredUser operator = operator();
        when(users.lockStaffById(ACCOUNT)).thenReturn(Optional.of(operator));
        when(users.findById(ACCOUNT)).thenReturn(Optional.of(operator));

        service.update(ACCOUNT, parse("{\"roles\":[\"OPERATOR\",\"SUPPORT\",\"ADMIN\",\"FLEET_MANAGER\"]}"), ADMIN);

        verify(keycloak).assignRealmRoles(eq(ADMIN), eq(ACCOUNT), any());
        verify(keycloak, never()).assignRealmRoles(any(), any(), any(), any());
    }

    /**
     * Un compte passager seul ne devient pas un compte du personnel par {@code updateUser} : la ligne du compte est
     * cherchée parmi les comptes du personnel seulement ({@code lockStaffById}), un passager seul est inconnu ({@code 404}),
     * sans aucun appel à Keycloak : il ne reçoit aucun rôle du personnel, et il n'y a donc rien à lui retirer.
     */
    @Test
    void aPassengerAccountIsNotFoundByAnUpdateAndKeycloakIsNeverCalled() {
        when(users.lockStaffById(ACCOUNT)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.update(
                        ACCOUNT, parse("{\"roles\":[\"ADMIN\"],\"firstName\":\"Nouveau\"}"), ADMIN))
                .isInstanceOfSatisfying(AccountException.class,
                        e -> assertThat(e.code()).isEqualTo(AccountException.Code.RESOURCE_NOT_FOUND));
        verifyNoInteractions(keycloak);
    }

    /**
     * Sessions révoquées à tout changement de rôles (décision du product owner du 12 novembre 2026), une seule fois
     * après le changement quand aucun rôle du back-office n'est ajouté ; jamais sans changement de rôles.
     */
    @Test
    void theSessionsAreRevokedOnAnyChangeOfRolesAndOnlyThen() {
        StoredUser operator = operator();
        when(users.lockStaffById(ACCOUNT)).thenReturn(Optional.of(operator));
        when(users.findById(ACCOUNT)).thenReturn(Optional.of(operator));

        // Changements sans rôles, ou rôles inchangés : aucune révocation.
        service.update(ACCOUNT, parse("{\"lastName\":\"Change\"}"), ADMIN);
        service.update(ACCOUNT, parse("{\"roles\":[\"OPERATOR\"]}"), ADMIN);
        verify(keycloak, never()).logout(any(), any());

        // Ajout de DRIVER seul : une révocation, après l'ajout.
        service.update(ACCOUNT, parse("{\"roles\":[\"OPERATOR\",\"DRIVER\"],"
                + "\"driverProfile\":{\"employeeNumber\":\"FDJ-0902\",\"licenseNumber\":\"ZG-0902\"}}"), ADMIN);
        InOrder order = inOrder(keycloak);
        order.verify(keycloak).assignRealmRoles(ADMIN, ACCOUNT, EnumSet.of(Role.DRIVER));
        order.verify(keycloak).logout(ADMIN, ACCOUNT);
        verify(keycloak, times(1)).logout(ADMIN, ACCOUNT);

        // Ajout d'un rôle du back-office : deux révocations (avant et après l'ajout) par ajout.
        for (String role : List.of("FLEET_MANAGER", "SUPPORT", "ADMIN")) {
            service.update(ACCOUNT, parse("{\"roles\":[\"OPERATOR\",\"" + role + "\"]}"), ADMIN);
        }
        verify(keycloak, times(1 + 6)).logout(ADMIN, ACCOUNT);
    }

    /** Retrait seul : retrait, puis une révocation ; aucun ajout, aucune révocation avant le retrait. */
    @Test
    void aRemovalAloneRevokesTheSessionsAfterTheRemoval() {
        StoredUser staff = staff(Role.OPERATOR, Role.SUPPORT);
        when(users.lockStaffById(ACCOUNT)).thenReturn(Optional.of(staff));
        when(users.findById(ACCOUNT)).thenReturn(Optional.of(staff));

        service.update(ACCOUNT, parse("{\"roles\":[\"OPERATOR\"]}"), ADMIN);

        InOrder order = inOrder(keycloak, users, trace);
        order.verify(keycloak).removeRealmRoles(ADMIN, ACCOUNT, EnumSet.of(Role.SUPPORT));
        order.verify(keycloak).logout(ADMIN, ACCOUNT);
        order.verify(users).update(eq(ACCOUNT), any(StaffUserUpdate.Result.class), eq(ADMIN), eq(NOW_MILLIS));
        order.verify(trace).record(ACCOUNT, ADMIN, NOW_MILLIS, List.of(Field.ROLES));
        verify(keycloak, times(1)).logout(ADMIN, ACCOUNT);
        verify(keycloak, never()).assignRealmRoles(any(), any(), any());
    }

    /** Retrait et ajout de {@code DRIVER} (pas du back-office) : retrait, ajout, une seule révocation à la fin. */
    @Test
    void aRemovalWithAnAdditionOutsideTheBackOfficeRevokesOnceAfterTheAddition() {
        StoredUser operator = operator();
        when(users.lockStaffById(ACCOUNT)).thenReturn(Optional.of(operator));
        when(users.findById(ACCOUNT)).thenReturn(Optional.of(operator));

        service.update(ACCOUNT, parse("{\"roles\":[\"DRIVER\"],"
                + "\"driverProfile\":{\"employeeNumber\":\"FDJ-0902\",\"licenseNumber\":\"ZG-0902\"}}"), ADMIN);

        InOrder order = inOrder(keycloak);
        order.verify(keycloak).removeRealmRoles(ADMIN, ACCOUNT, EnumSet.of(Role.OPERATOR));
        order.verify(keycloak).assignRealmRoles(ADMIN, ACCOUNT, EnumSet.of(Role.DRIVER));
        order.verify(keycloak).logout(ADMIN, ACCOUNT);
        verify(keycloak, times(1)).logout(ADMIN, ACCOUNT);
    }

    /**
     * Révocation en échec après un retrait seul : l'échec remonte, transaction annulée (rien d'écrit ni tracé) ; le
     * rôle retiré n'est pas rétabli (aucune compensation, ce serait rendre un privilège) ; le renvoi converge.
     */
    @Test
    void aFailureOfTheLogoutAfterARemovalIsNotCompensated() {
        when(users.lockStaffById(ACCOUNT)).thenReturn(Optional.of(staff(Role.OPERATOR, Role.SUPPORT)));
        KeycloakAdminException failure = new KeycloakAdminException("Échec simulé.", 503);
        doThrow(failure).when(keycloak).logout(any(), any());

        assertThatThrownBy(() -> service.update(ACCOUNT, parse("{\"roles\":[\"OPERATOR\"]}"), ADMIN))
                .isSameAs(failure);
        verify(keycloak, times(1)).removeRealmRoles(ADMIN, ACCOUNT, EnumSet.of(Role.SUPPORT));
        verify(keycloak, never()).assignRealmRoles(any(), any(), any());
        verify(users, never()).update(any(), any(), any(), any());
        verifyNoInteractions(trace);
    }

    /**
     * Retrait et ajout d'un rôle du back-office, première révocation en échec : le retrait est fait, aucun rôle n'est
     * ajouté, rien n'est écrit.
     */
    @Test
    void aFailureOfTheFirstLogoutAfterARemovalAndBeforeABackOfficeAdditionAddsNothing() {
        when(users.lockStaffById(ACCOUNT)).thenReturn(Optional.of(driver()));
        KeycloakAdminException failure = new KeycloakAdminException("Échec simulé.", 503);
        doThrow(failure).when(keycloak).logout(any(), any());

        assertThatThrownBy(() -> service.update(ACCOUNT, parse("{\"roles\":[\"SUPPORT\"]}"), ADMIN))
                .isSameAs(failure);
        InOrder order = inOrder(keycloak);
        order.verify(keycloak).removeRealmRoles(ADMIN, ACCOUNT, EnumSet.of(Role.DRIVER));
        order.verify(keycloak).logout(ADMIN, ACCOUNT);
        verify(keycloak, never()).assignRealmRoles(any(), any(), any());
        verify(users, never()).update(any(), any(), any(), any());
        verifyNoInteractions(trace);
    }

    /**
     * Première révocation en échec : l'échec remonte (transaction annulée), aucun rôle n'est ajouté ni retiré par
     * compensation, rien n'est écrit.
     */
    @Test
    void aFailureOfTheFirstLogoutStopsBeforeAnyNewPrivilege() {
        when(users.lockStaffById(ACCOUNT)).thenReturn(Optional.of(driver()));
        KeycloakAdminException failure = new KeycloakAdminException("Échec simulé.", 503);
        doThrow(failure).when(keycloak).logout(any(), any());

        assertThatThrownBy(() -> service.update(ACCOUNT, parse("{\"roles\":[\"DRIVER\",\"ADMIN\"]}"), ADMIN))
                .isSameAs(failure);
        verify(keycloak).logout(ADMIN, ACCOUNT);
        verify(keycloak, never()).assignRealmRoles(any(), any(), any());
        verify(keycloak, never()).removeRealmRoles(any(), any(), any());
        verify(users, never()).update(any(), any(), any(), any());
        verifyNoInteractions(trace);
    }

    /**
     * Seconde révocation en échec, après l'ajout : les rôles du back-office ajoutés (pas {@code DRIVER}) sont retirés
     * par compensation, puis l'échec d'origine remonte ; rien n'est écrit.
     */
    @Test
    void aFailureOfTheSecondLogoutRemovesTheAddedBackOfficeRoles() {
        when(users.lockStaffById(ACCOUNT)).thenReturn(Optional.of(operator()));
        KeycloakAdminException failure = new KeycloakAdminException("Échec simulé.", 503);
        doNothing().doThrow(failure).when(keycloak).logout(any(), any());

        assertThatThrownBy(() -> service.update(ACCOUNT, parse("{\"roles\":[\"OPERATOR\",\"DRIVER\",\"ADMIN\"],"
                        + "\"driverProfile\":{\"employeeNumber\":\"FDJ-0902\",\"licenseNumber\":\"ZG-0902\"}}"), ADMIN))
                .isSameAs(failure);
        InOrder order = inOrder(keycloak);
        order.verify(keycloak).logout(ADMIN, ACCOUNT);
        order.verify(keycloak).assignRealmRoles(ADMIN, ACCOUNT, EnumSet.of(Role.DRIVER, Role.ADMIN));
        order.verify(keycloak).logout(ADMIN, ACCOUNT);
        order.verify(keycloak).removeRealmRoles(ADMIN, ACCOUNT, EnumSet.of(Role.ADMIN));
        verify(users, never()).update(any(), any(), any(), any());
        verifyNoInteractions(trace);
    }

    /** Ajout en échec (réponse perdue, rôle peut-être attribué) : même compensation, l'échec d'origine remonte. */
    @Test
    void aFailedAssignmentOfABackOfficeRoleIsCompensated() {
        when(users.lockStaffById(ACCOUNT)).thenReturn(Optional.of(driver()));
        KeycloakAdminException failure = new KeycloakAdminException("Échec simulé.", 500);
        doThrow(failure).when(keycloak).assignRealmRoles(any(), any(), any());

        assertThatThrownBy(() -> service.update(ACCOUNT, parse("{\"roles\":[\"DRIVER\",\"SUPPORT\"]}"), ADMIN))
                .isSameAs(failure);
        verify(keycloak, times(1)).logout(ADMIN, ACCOUNT);
        verify(keycloak).removeRealmRoles(ADMIN, ACCOUNT, EnumSet.of(Role.SUPPORT));
        verify(users, never()).update(any(), any(), any(), any());
        verifyNoInteractions(trace);
    }

    /** Compensation en échec à son tour : l'échec d'origine remonte quand même, rien n'est écrit. */
    @Test
    void aFailedCompensationStillRaisesTheOriginalFailure() {
        when(users.lockStaffById(ACCOUNT)).thenReturn(Optional.of(driver()));
        KeycloakAdminException failure = new KeycloakAdminException("Échec simulé.", 503);
        doNothing().doThrow(failure).when(keycloak).logout(any(), any());
        doThrow(new KeycloakAdminException("Échec simulé de la compensation.", 503))
                .when(keycloak).removeRealmRoles(any(), any(), any());

        assertThatThrownBy(() -> service.update(ACCOUNT, parse("{\"roles\":[\"DRIVER\",\"ADMIN\"]}"), ADMIN))
                .isSameAs(failure);
        verify(keycloak).removeRealmRoles(ADMIN, ACCOUNT, EnumSet.of(Role.ADMIN));
        verify(users, never()).update(any(), any(), any(), any());
        verifyNoInteractions(trace);
    }

    /** Ajout de {@code DRIVER} seul en échec : ni révocation ni compensation (aucun rôle du back-office ajouté). */
    @Test
    void aFailedAssignmentWithoutBackOfficeRoleIsNotCompensated() {
        when(users.lockStaffById(ACCOUNT)).thenReturn(Optional.of(operator()));
        KeycloakAdminException failure = new KeycloakAdminException("Échec simulé.", 500);
        doThrow(failure).when(keycloak).assignRealmRoles(any(), any(), any());

        assertThatThrownBy(() -> service.update(ACCOUNT, parse("{\"roles\":[\"OPERATOR\",\"DRIVER\"],"
                        + "\"driverProfile\":{\"employeeNumber\":\"FDJ-0902\",\"licenseNumber\":\"ZG-0902\"}}"), ADMIN))
                .isSameAs(failure);
        verify(keycloak, never()).logout(any(), any());
        verify(keycloak, never()).removeRealmRoles(any(), any(), any());
        verify(users, never()).update(any(), any(), any(), any());
    }

    /** Licence seule : rien à porter dans Keycloak. */
    @Test
    void aChangeThatKeycloakDoesNotHoldIsNotSentToKeycloak() {
        when(users.lockStaffById(ACCOUNT)).thenReturn(Optional.of(driver()));
        when(users.findById(ACCOUNT)).thenReturn(Optional.of(driver()));

        service.update(ACCOUNT, parse(
                "{\"driverProfile\":{\"employeeNumber\":\"FDJ-0901\",\"licenseNumber\":\"ZG-NOUVEAU\"}}"), ADMIN);

        verifyNoInteractions(keycloak);
        verify(users, never()).employeeNumberTakenByOther(any(), any());
        verify(users).update(eq(ACCOUNT), any(StaffUserUpdate.Result.class), eq(ADMIN), eq(NOW_MILLIS));
        verify(trace).record(ACCOUNT, ADMIN, NOW_MILLIS, List.of(Field.LICENSE_NUMBER));
    }

    /** Rien ne change : ni Keycloak, ni écriture du compte ; la requête est tout de même journalisée. */
    @Test
    void anUpdateThatChangesNothingIsOnlyTraced() {
        when(users.lockStaffById(ACCOUNT)).thenReturn(Optional.of(driver()));
        when(users.findById(ACCOUNT)).thenReturn(Optional.of(driver()));

        service.update(ACCOUNT, parse("{\"firstName\":\"Prénom\"}"), ADMIN);

        verifyNoInteractions(keycloak);
        verify(users, never()).update(any(), any(), any(), any());
        verify(trace).record(ACCOUNT, ADMIN, NOW_MILLIS, List.of());
    }

    @Test
    void anUnknownAccountIsNotFound() {
        when(users.lockStaffById(ACCOUNT)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.update(ACCOUNT, parse("{\"firstName\":\"Nouveau\"}"), ADMIN))
                .isInstanceOfSatisfying(AccountException.class, e ->
                        assertThat(e.code()).isEqualTo(AccountException.Code.RESOURCE_NOT_FOUND));
        verifyNoInteractions(keycloak, trace);
    }

    @Test
    void aTakenEmployeeNumberIsRefusedBeforeKeycloak() {
        when(users.lockStaffById(ACCOUNT)).thenReturn(Optional.of(driver()));
        when(users.employeeNumberTakenByOther("FDJ-0999", ACCOUNT)).thenReturn(true);

        assertThatThrownBy(() -> service.update(ACCOUNT, parse(
                        "{\"driverProfile\":{\"employeeNumber\":\"FDJ-0999\",\"licenseNumber\":\"ZG-1\"}}"), ADMIN))
                .isInstanceOfSatisfying(AccountException.class, e -> {
                    assertThat(e.code()).isEqualTo(AccountException.Code.EMPLOYEE_NUMBER_ALREADY_EXISTS);
                    assertThat(e.code().httpStatus()).isEqualTo(409);
                });
        verifyNoInteractions(keycloak, trace);
        verify(users, never()).update(any(), any(), any(), any());
    }

    @Test
    void aTakenPhoneNumberOrEmailIsRefusedBeforeKeycloak() {
        when(users.lockStaffById(ACCOUNT)).thenReturn(Optional.of(driver()));
        when(users.phoneNumberTakenByOther(PhoneNumber.of("+221770000999"), ACCOUNT)).thenReturn(true);
        when(users.emailTakenByOther("pris@fidju.test", ACCOUNT)).thenReturn(true);

        for (String body : List.of("{\"phoneNumber\":\"+221770000999\"}", "{\"email\":\"pris@fidju.test\"}")) {
            assertThatThrownBy(() -> service.update(ACCOUNT, parse(body), ADMIN))
                    .isInstanceOfSatisfying(AccountException.class, e ->
                            assertThat(e.code()).isEqualTo(AccountException.Code.USER_ALREADY_EXISTS));
        }
        verifyNoInteractions(keycloak, trace);
    }

    /** Un courriel effacé n'est pas contrôlé ; une valeur inchangée non plus. */
    @Test
    void aClearedEmailOrAnUnchangedValueIsNotCheckedForUniqueness() {
        when(users.lockStaffById(ACCOUNT)).thenReturn(Optional.of(driver()));
        when(users.findById(ACCOUNT)).thenReturn(Optional.of(driver()));

        service.update(ACCOUNT, parse("{\"email\":null,\"phoneNumber\":\"+221770000901\"}"), ADMIN);

        verify(users, never()).emailTakenByOther(any(), any());
        verify(users, never()).phoneNumberTakenByOther(any(), any());
    }

    /** Valeur prise dans Keycloak seul : mêmes refus ; rien n'est écrit, aucun rôle n'est touché. */
    @Test
    void aConflictInKeycloakIsTranslatedAndStopsEverything() {
        when(users.lockStaffById(ACCOUNT)).thenReturn(Optional.of(driver()));
        doThrow(KeycloakAdminException.conflict(KeycloakAdminException.Conflict.USERNAME))
                .when(keycloak).updateUser(eq(ADMIN), eq(ACCOUNT), any());

        assertThatThrownBy(() -> service.update(ACCOUNT, parse("{\"roles\":[\"SUPPORT\"],"
                        + "\"driverProfile\":{\"employeeNumber\":\"FDJ-0999\",\"licenseNumber\":\"ZG-1\"}}"), ADMIN))
                .isInstanceOf(AccountException.class);
        // Le profil chauffeur sans DRIVER est refusé avant : aucun appel.
        verifyNoInteractions(keycloak);

        assertThatThrownBy(() -> service.update(ACCOUNT, parse("{\"roles\":[\"DRIVER\",\"SUPPORT\"],"
                        + "\"driverProfile\":{\"employeeNumber\":\"FDJ-0999\",\"licenseNumber\":\"ZG-1\"}}"), ADMIN))
                .isInstanceOfSatisfying(AccountException.class, e ->
                        assertThat(e.code()).isEqualTo(AccountException.Code.EMPLOYEE_NUMBER_ALREADY_EXISTS));
        verify(keycloak, never()).assignRealmRoles(any(), any(), any());
        verify(keycloak, never()).removeRealmRoles(any(), any(), any());
        verify(users, never()).update(any(), any(), any(), any());
        verifyNoInteractions(trace);

        doThrow(KeycloakAdminException.conflict(KeycloakAdminException.Conflict.EMAIL))
                .when(keycloak).updateUser(eq(ADMIN), eq(ACCOUNT), any());
        assertThatThrownBy(() -> service.update(ACCOUNT, parse("{\"email\":\"autre@fidju.test\"}"), ADMIN))
                .isInstanceOfSatisfying(AccountException.class, e ->
                        assertThat(e.code()).isEqualTo(AccountException.Code.USER_ALREADY_EXISTS));
    }

    /** Numéro, nom d'utilisateur d'un compte sans profil chauffeur, pris dans Keycloak : {@code USER_ALREADY_EXISTS}. */
    @Test
    void aTakenUsernameOfABackOfficeAccountIsAUserConflict() {
        when(users.lockStaffById(ACCOUNT)).thenReturn(Optional.of(operator()));
        doThrow(KeycloakAdminException.conflict(KeycloakAdminException.Conflict.USERNAME))
                .when(keycloak).updateUser(eq(ADMIN), eq(ACCOUNT), any());

        assertThatThrownBy(() -> service.update(ACCOUNT, parse("{\"phoneNumber\":\"+221770000998\"}"), ADMIN))
                .isInstanceOfSatisfying(AccountException.class, e ->
                        assertThat(e.code()).isEqualTo(AccountException.Code.USER_ALREADY_EXISTS));
    }

    /**
     * Échec de Keycloak (identité, retrait ou ajout de rôles) : l'échec remonte tel quel (transaction annulée), rien
     * n'est écrit dans la table locale ni dans le journal des modifications, les appels suivants ne sont pas faits.
     */
    @Test
    void aKeycloakFailureStopsBeforeAnyLocalWrite() {
        when(users.lockStaffById(ACCOUNT)).thenReturn(Optional.of(driver()));
        KeycloakAdminException failure = new KeycloakAdminException("Échec simulé.", 503);
        doThrow(failure).when(keycloak).removeRealmRoles(any(), any(), any());

        assertThatThrownBy(() -> service.update(ACCOUNT, parse("{\"firstName\":\"N\",\"roles\":[\"SUPPORT\"]}"), ADMIN))
                .isSameAs(failure);
        verify(keycloak).updateUser(eq(ADMIN), eq(ACCOUNT), any());
        verify(keycloak, never()).assignRealmRoles(any(), any(), any());
        verify(users, never()).update(any(), any(), any(), any());
        verifyNoInteractions(trace);

        IllegalStateException unexpected = new IllegalStateException("Échec simulé inattendu.");
        doThrow(unexpected).when(keycloak).updateUser(eq(ADMIN), eq(ACCOUNT), any());
        assertThatThrownBy(() -> service.update(ACCOUNT, parse("{\"firstName\":\"N\"}"), ADMIN)).isSameAs(unexpected);
        verify(users, never()).update(any(), any(), any(), any());
    }

    /** Un échec de Keycloak annule la transaction : seuls les refus métier la valident. */
    @Test
    void onlyBusinessRefusalsCommitTheTransaction() throws NoSuchMethodException {
        Transactional transactional = StaffUserUpdateService.class
                .getMethod("update", UUID.class, StaffUserUpdate.class, UUID.class)
                .getAnnotation(Transactional.class);

        assertThat(transactional.noRollbackFor()).containsExactly(AccountException.class);
        assertThat(transactional.readOnly()).isFalse();
    }

    /**
     * Changement de numéro (L1-ACC-01, issue #653) : verrou de l'annuaire, ligne du compte, puis verrou de l'ancien et du
     * nouveau numéro (celui de la première connexion d'un passager), avant l'unicité et tout appel à Keycloak.
     */
    @Test
    void aChangeOfNumberLocksTheOldAndTheNewNumberBeforeAnyCheckOrKeycloakCall() {
        StoredUser driver = driver();
        when(users.lockStaffById(ACCOUNT)).thenReturn(Optional.of(driver));
        when(users.findById(ACCOUNT)).thenReturn(Optional.of(driver));

        service.update(ACCOUNT, parse("{\"phoneNumber\":\"+221770000977\"}"), ADMIN);

        InOrder order = inOrder(users, keycloak);
        order.verify(users).lockDirectory();
        order.verify(users).lockStaffById(ACCOUNT);
        order.verify(users).lockPhoneNumbers(List.of(PhoneNumber.of("+221770000901"), PhoneNumber.of("+221770000977")));
        order.verify(users).phoneNumberTakenByOther(PhoneNumber.of("+221770000977"), ACCOUNT);
        order.verify(users).update(eq(ACCOUNT), any(StaffUserUpdate.Result.class), eq(ADMIN), eq(NOW_MILLIS));
    }

    /** Un numéro refusé (déjà pris) a tout de même été verrouillé avant la vérification : elle reste vraie jusqu'à la fin. */
    @Test
    void theNumberIsLockedBeforeTheUniquenessCheckThatRefusesIt() {
        when(users.lockStaffById(ACCOUNT)).thenReturn(Optional.of(driver()));
        when(users.phoneNumberTakenByOther(PhoneNumber.of("+221770000999"), ACCOUNT)).thenReturn(true);

        assertThatThrownBy(() -> service.update(ACCOUNT, parse("{\"phoneNumber\":\"+221770000999\"}"), ADMIN))
                .isInstanceOf(AccountException.class);

        InOrder order = inOrder(users);
        order.verify(users).lockPhoneNumbers(List.of(PhoneNumber.of("+221770000901"), PhoneNumber.of("+221770000999")));
        order.verify(users).phoneNumberTakenByOther(PhoneNumber.of("+221770000999"), ACCOUNT);
    }

    /** Aucun verrou de numéro quand le numéro ne change pas (champ absent, ou valeur identique). */
    @Test
    void noNumberLockWithoutAChangeOfNumber() {
        StoredUser driver = driver();
        when(users.lockStaffById(ACCOUNT)).thenReturn(Optional.of(driver));
        when(users.findById(ACCOUNT)).thenReturn(Optional.of(driver));

        service.update(ACCOUNT, parse("{\"firstName\":\"Nouveau\"}"), ADMIN);
        service.update(ACCOUNT, parse("{\"phoneNumber\":\"+221770000901\"}"), ADMIN);

        verify(users, never()).lockPhoneNumbers(any());
        verify(users, never()).lockPhoneNumber(any());
    }

    private static StaffUserUpdate parse(String body) {
        try {
            return StaffUserRules.userUpdate(JSON.readTree(body));
        } catch (java.io.IOException e) {
            throw new IllegalArgumentException(e);
        }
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
        return new StoredUser(ACCOUNT, PhoneNumber.of("+221770000902"), null, "Autre", "Fictive", null,
                Set.of(Role.OPERATOR), true, Instant.parse("2026-11-01T08:00:00Z"), null, null);
    }
}
