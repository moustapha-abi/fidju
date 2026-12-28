package sn.fidju.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentCaptor.forClass;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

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
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import sn.fidju.account.KeycloakAdmin.ExistingKeycloakUser;
import sn.fidju.account.KeycloakAdmin.NewKeycloakUser;
import sn.fidju.account.PassengerAccounts.Account;
import sn.fidju.account.PassengerLoginException.Reason;
import sn.fidju.account.StaffUserRepository.StoredUser;
import sn.fidju.shared.PhoneNumber;

/**
 * Compte passager d'un numéro vérifié (L1-ACC-01, partie 2a), sans base ni Keycloak : ordre des appels, reprises
 * (création concurrente, issue inconnue, rôle manquant, ligne locale manquante) et refus. Le comportement sur une vraie
 * base, avec des transactions concurrentes, est couvert par {@link PassengerLoginIntegrationTests}.
 *
 * <p><strong>Données de test fictives</strong> : numéro et identifiants inventés.
 */
class PassengerAccountsTests {

    private static final Instant NOW = Instant.parse("2026-12-06T10:15:30.123456Z");
    private static final Instant NOW_MILLIS = Instant.parse("2026-12-06T10:15:30.123Z");
    private static final PhoneNumber PHONE = PhoneNumber.of("+221770000101");
    private static final UUID ACCOUNT = UUID.fromString("5d1f0a8e-0000-4000-8000-00000000e101");
    private static final UUID ACTOR = PassengerAccounts.LOGIN_ACTOR;
    /** Nom d'utilisateur opaque retenu pour {@link #PHONE} : aucun lien avec le numéro. */
    private static final String OPAQUE = "0c3e9a52-7b6d-4f1a-9d0e-5a8b2c4d6e01";

    private static final Set<Role> PASSENGER = Set.of(Role.PASSENGER);
    private static final Set<TechnicalRole> OFFLINE = Set.of(TechnicalRole.OFFLINE_ACCESS);

    private StaffUserRepository users;
    private PassengerUsernames usernames;
    private KeycloakAdminJournal keycloak;
    private PassengerAccounts accounts;

    @BeforeEach
    void accounts() {
        users = mock(StaffUserRepository.class);
        usernames = mock(PassengerUsernames.class);
        keycloak = mock(KeycloakAdminJournal.class);
        when(usernames.reserve(PHONE)).thenReturn(OPAQUE);
        accounts = new PassengerAccounts(users, usernames, keycloak, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    // ---------------------------------------------------------------- création

    /** Numéro inconnu : compte cherché, créé sans nom, rôle {@code PASSENGER} attribué, ligne locale écrite. */
    @Test
    void anUnknownNumberGetsAKeycloakAccountThenTheRoleThenALocalRow() {
        when(keycloak.findUserByUsername(ACTOR, OPAQUE)).thenReturn(Optional.empty());
        when(keycloak.createUser(any(), any())).thenReturn(ACCOUNT);
        when(users.insertPassenger(ACCOUNT, PHONE, NOW_MILLIS)).thenReturn(true);

        Account account = accounts.findOrCreate(PHONE);

        assertThat(account).isEqualTo(new Account(ACCOUNT, true));
        InOrder order = inOrder(users, usernames, keycloak);
        order.verify(users).lockPhoneNumber(PHONE);
        order.verify(users).findByPhoneNumber(PHONE);
        order.verify(usernames).reserve(PHONE);
        order.verify(keycloak).findUserByUsername(ACTOR, OPAQUE);
        order.verify(keycloak).createUser(any(), any());
        order.verify(keycloak).assignRealmRoles(ACTOR, ACCOUNT, PASSENGER, OFFLINE);
        order.verify(users).insertPassenger(ACCOUNT, PHONE, NOW_MILLIS);
        order.verify(usernames).release(PHONE);
    }

    /**
     * Nom d'utilisateur : le nom opaque retenu, jamais le numéro. Ni prénom, ni nom, ni courriel : le passager les
     * renseigne ensuite.
     */
    @Test
    void theKeycloakAccountIsNamedByTheOpaqueUsernameAndHasNoNameNorEmail() {
        when(keycloak.findUserByUsername(ACTOR, OPAQUE)).thenReturn(Optional.empty());
        when(keycloak.createUser(any(), any())).thenReturn(ACCOUNT);
        when(users.insertPassenger(ACCOUNT, PHONE, NOW_MILLIS)).thenReturn(true);

        accounts.findOrCreate(PHONE);

        ArgumentCaptor<NewKeycloakUser> sent = forClass(NewKeycloakUser.class);
        verify(keycloak).createUser(any(), sent.capture());
        assertThat(sent.getValue().username()).isEqualTo(OPAQUE).doesNotContain("221770000101", "770000101");
        assertThat(sent.getValue().firstName()).isNull();
        assertThat(sent.getValue().lastName()).isNull();
        assertThat(sent.getValue().email()).isNull();
    }

    // ---------------------------------------------------------------- passager connu

    /** Compte local de ce numéro, rôles exactement {@code PASSENGER} : même compte, aucun appel à Keycloak. */
    @Test
    void aKnownPassengerIsReturnedWithoutCallingKeycloak() {
        when(users.findByPhoneNumber(PHONE)).thenReturn(Optional.of(local(Set.of(Role.PASSENGER), true)));

        Account account = accounts.findOrCreate(PHONE);

        assertThat(account).isEqualTo(new Account(ACCOUNT, false));
        verifyNoInteractions(keycloak);
        verify(users, never()).insertPassenger(any(), any(), any());
    }

    // ---------------------------------------------------------------- création concurrente

    /** Conflit de nom d'utilisateur : le compte créé entre-temps est relu et repris, sans second compte. */
    @Test
    void aConflictOnTheUsernameRereadsTheAccountCreatedMeanwhile() {
        when(keycloak.findUserByUsername(ACTOR, OPAQUE))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(remote(Set.of(), true)));
        when(keycloak.createUser(any(), any())).thenThrow(KeycloakAdminException.conflict(KeycloakAdminException.Conflict.USERNAME));
        when(users.insertPassenger(ACCOUNT, PHONE, NOW_MILLIS)).thenReturn(true);

        Account account = accounts.findOrCreate(PHONE);

        assertThat(account).isEqualTo(new Account(ACCOUNT, true));
        verify(keycloak).assignRealmRoles(ACTOR, ACCOUNT, PASSENGER, OFFLINE);
        verify(keycloak).createUser(any(), any());
    }

    /** L'autre appelant a déjà attribué le rôle : il n'est pas attribué une seconde fois. */
    @Test
    void aConflictWhoseWinnerAlreadyHasTheRoleAssignsNothing() {
        when(keycloak.findUserByUsername(ACTOR, OPAQUE))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(complete()));
        when(keycloak.createUser(any(), any())).thenThrow(KeycloakAdminException.conflict(KeycloakAdminException.Conflict.USERNAME));
        when(users.insertPassenger(ACCOUNT, PHONE, NOW_MILLIS)).thenReturn(true);

        assertThat(accounts.findOrCreate(PHONE)).isEqualTo(new Account(ACCOUNT, true));

        verify(keycloak, never()).assignRealmRoles(any(), any(), any(), any());
    }

    /** Conflit mais compte introuvable à la relecture : le conflit remonte, rien n'est écrit. */
    @Test
    void aConflictWithoutAnAccountOnRereadFails() {
        KeycloakAdminException conflict = KeycloakAdminException.conflict(KeycloakAdminException.Conflict.USERNAME);
        when(keycloak.findUserByUsername(ACTOR, OPAQUE)).thenReturn(Optional.empty());
        when(keycloak.createUser(any(), any())).thenThrow(conflict);

        assertThatThrownBy(() -> accounts.findOrCreate(PHONE)).isSameAs(conflict);
        verify(users, never()).insertPassenger(any(), any(), any());
    }

    /** Ligne locale écrite entre-temps par un appelant sans verrou : relue, sans doublon, et non créée par cet appel. */
    @Test
    void aLocalRowWrittenMeanwhileIsRereadWithoutADuplicate() {
        when(users.findByPhoneNumber(PHONE))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(local(Set.of(Role.PASSENGER), true)));
        when(keycloak.findUserByUsername(ACTOR, OPAQUE)).thenReturn(Optional.of(complete()));
        when(users.insertPassenger(ACCOUNT, PHONE, NOW_MILLIS)).thenReturn(false);

        assertThat(accounts.findOrCreate(PHONE)).isEqualTo(new Account(ACCOUNT, false));
    }

    /** La ligne écrite entre-temps passe par les mêmes contrôles : compte désactivé, aucun jeton. */
    @Test
    void aLocalRowWrittenMeanwhileIsCheckedToo() {
        when(users.findByPhoneNumber(PHONE))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(local(Set.of(Role.PASSENGER), false)));
        when(keycloak.findUserByUsername(ACTOR, OPAQUE)).thenReturn(Optional.of(complete()));
        when(users.insertPassenger(ACCOUNT, PHONE, NOW_MILLIS)).thenReturn(false);

        assertThatThrownBy(() -> accounts.findOrCreate(PHONE)).isInstanceOfSatisfying(PassengerLoginException.class,
                e -> assertThat(e.reason()).isEqualTo(Reason.ACCOUNT_DISABLED));
    }

    // ---------------------------------------------------------------- issue inconnue

    /** Réponse de création perdue, compte créé : retrouvé par son nom d'utilisateur et repris. */
    @Test
    void aLostCreationResponseIsReconciledByTheUsername() {
        when(keycloak.findUserByUsername(ACTOR, OPAQUE))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(remote(Set.of(), true)));
        when(keycloak.createUser(any(), any()))
                .thenThrow(KeycloakAdminException.creationOutcomeUnknown("perdue", null, null));
        when(users.insertPassenger(ACCOUNT, PHONE, NOW_MILLIS)).thenReturn(true);

        assertThat(accounts.findOrCreate(PHONE)).isEqualTo(new Account(ACCOUNT, true));
        verify(keycloak).assignRealmRoles(ACTOR, ACCOUNT, PASSENGER, OFFLINE);
    }

    /** Réponse perdue et aucun compte retrouvé : l'échec d'origine remonte, rien n'est écrit. */
    @Test
    void aLostCreationResponseWithoutAnAccountFails() {
        KeycloakAdminException lost = KeycloakAdminException.creationOutcomeUnknown("perdue", null, null);
        when(keycloak.findUserByUsername(ACTOR, OPAQUE)).thenReturn(Optional.empty());
        when(keycloak.createUser(any(), any())).thenThrow(lost);

        assertThatThrownBy(() -> accounts.findOrCreate(PHONE)).isSameAs(lost);
        verify(keycloak, never()).assignRealmRoles(any(), any(), any(), any());
        verify(users, never()).insertPassenger(any(), any(), any());
    }

    /** Réponse perdue et recherche en échec : l'échec d'origine remonte, avec celui de la recherche en supprimé. */
    @Test
    void aLostCreationResponseWithAFailingSearchKeepsTheOriginalFailure() {
        KeycloakAdminException lost = KeycloakAdminException.creationOutcomeUnknown("perdue", null, null);
        KeycloakAdminException search = new KeycloakAdminException("recherche", 503);
        when(keycloak.findUserByUsername(ACTOR, OPAQUE))
                .thenReturn(Optional.empty())
                .thenThrow(search);
        when(keycloak.createUser(any(), any())).thenThrow(lost);

        assertThatThrownBy(() -> accounts.findOrCreate(PHONE)).isSameAs(lost).hasSuppressedException(search);
        verify(users, never()).insertPassenger(any(), any(), any());
    }

    // ---------------------------------------------------------------- reprises d'une création interrompue

    /** Compte Keycloak sans rôle (création interrompue avant l'attribution) : rôle attribué, ligne écrite, pas de création. */
    @Test
    void anAccountWithoutRoleLeftByAnInterruptedCreationIsResumed() {
        when(keycloak.findUserByUsername(ACTOR, OPAQUE)).thenReturn(Optional.of(remote(Set.of(), true)));
        when(users.insertPassenger(ACCOUNT, PHONE, NOW_MILLIS)).thenReturn(true);

        assertThat(accounts.findOrCreate(PHONE)).isEqualTo(new Account(ACCOUNT, true));

        verify(keycloak, never()).createUser(any(), any());
        verify(keycloak).assignRealmRoles(ACTOR, ACCOUNT, PASSENGER, OFFLINE);
    }

    /** Compte Keycloak complet mais sans ligne locale : ligne écrite, aucun appel d'écriture à Keycloak. */
    @Test
    void anAccountWithTheRoleButNoLocalRowGetsItsRow() {
        when(keycloak.findUserByUsername(ACTOR, OPAQUE)).thenReturn(Optional.of(complete()));
        when(users.insertPassenger(ACCOUNT, PHONE, NOW_MILLIS)).thenReturn(true);

        assertThat(accounts.findOrCreate(PHONE)).isEqualTo(new Account(ACCOUNT, true));

        verify(keycloak, never()).createUser(any(), any());
        verify(keycloak, never()).assignRealmRoles(any(), any(), any(), any());
    }

    // ---------------------------------------------------------------- compte du personnel laissé sans rôle

    /** Compte sans rôle mais avec un nom ou un courriel (personnel laissé sans rôle) : refusé, aucune écriture. */
    @Test
    void anAccountWithoutRoleButWithAnIdentityIsNeverResumed() {
        for (ExistingKeycloakUser staff : List.of(
                new ExistingKeycloakUser(ACCOUNT, NOW, "Awa", "Diatta", null, Set.of(), true),
                new ExistingKeycloakUser(ACCOUNT, NOW, "Awa", null, null, Set.of(), true),
                new ExistingKeycloakUser(ACCOUNT, NOW, null, null, "awa@fidju.test", Set.of(), true),
                new ExistingKeycloakUser(ACCOUNT, NOW, "Awa", "Diatta", null, Set.of(), false))) {
            when(keycloak.findUserByUsername(ACTOR, OPAQUE)).thenReturn(Optional.of(staff));

            assertThatThrownBy(() -> accounts.findOrCreate(PHONE)).isInstanceOfSatisfying(PassengerLoginException.class,
                    e -> assertThat(e.reason()).isEqualTo(Reason.NOT_A_PASSENGER_ACCOUNT));
        }
        verify(keycloak, never()).assignRealmRoles(any(), any(), any(), any());
        verify(keycloak, never()).createUser(any(), any());
        verify(users, never()).insertPassenger(any(), any(), any());
    }

    /** Même refus quand le compte à nom n'apparaît qu'après un conflit {@code 409}. */
    @Test
    void anAccountWithoutRoleButWithAnIdentityFoundAfterAConflictIsNeverResumed() {
        when(keycloak.findUserByUsername(ACTOR, OPAQUE))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(new ExistingKeycloakUser(ACCOUNT, NOW, "Awa", "Diatta", null, Set.of(), true)));
        when(keycloak.createUser(any(), any())).thenThrow(KeycloakAdminException.conflict(KeycloakAdminException.Conflict.USERNAME));

        assertThatThrownBy(() -> accounts.findOrCreate(PHONE)).isInstanceOfSatisfying(PassengerLoginException.class,
                e -> assertThat(e.reason()).isEqualTo(Reason.NOT_A_PASSENGER_ACCOUNT));
        verify(keycloak, never()).assignRealmRoles(any(), any(), any(), any());
        verify(users, never()).insertPassenger(any(), any(), any());
    }

    /** Identifiant déjà en base sous un autre numéro : refusé proprement, avec ou sans le rôle, sans écriture. */
    @Test
    void anAccountWhoseIdIsAlreadyInTheDirectoryUnderAnotherNumberIsRefused() {
        when(users.findById(ACCOUNT)).thenReturn(Optional.of(local(Set.of(Role.PASSENGER), true)));
        for (Set<Role> roles : List.of(Set.<Role>of(), Set.of(Role.PASSENGER))) {
            when(keycloak.findUserByUsername(ACTOR, OPAQUE)).thenReturn(Optional.of(remote(roles, true)));

            assertThatThrownBy(() -> accounts.findOrCreate(PHONE))
                    .as("rôles %s", roles)
                    .isInstanceOfSatisfying(PassengerLoginException.class,
                            e -> assertThat(e.reason()).isEqualTo(Reason.NOT_A_PASSENGER_ACCOUNT));
        }
        verify(keycloak, never()).assignRealmRoles(any(), any(), any(), any());
        verify(users, never()).insertPassenger(any(), any(), any());
    }

    /** Écriture refusée (identifiant pris entre-temps) sans ligne pour ce numéro : refus, pas d'exception opaque. */
    @Test
    void aRefusedInsertWithoutAnyRowForTheNumberIsARefusalNotAnOpaqueError() {
        when(keycloak.findUserByUsername(ACTOR, OPAQUE)).thenReturn(Optional.of(complete()));
        when(users.insertPassenger(ACCOUNT, PHONE, NOW_MILLIS)).thenReturn(false);

        assertThatThrownBy(() -> accounts.findOrCreate(PHONE)).isInstanceOfSatisfying(PassengerLoginException.class,
                e -> assertThat(e.reason()).isEqualTo(Reason.NOT_A_PASSENGER_ACCOUNT));
    }

    // ---------------------------------------------------------------- compte désactivé

    @Test
    void aDisabledLocalAccountIsRefusedWithoutCallingKeycloak() {
        when(users.findByPhoneNumber(PHONE)).thenReturn(Optional.of(local(Set.of(Role.PASSENGER), false)));

        assertThatThrownBy(() -> accounts.findOrCreate(PHONE)).isInstanceOfSatisfying(PassengerLoginException.class,
                e -> {
                    assertThat(e.reason()).isEqualTo(Reason.ACCOUNT_DISABLED);
                    assertThat(e.code()).isEqualTo("ACCOUNT_DISABLED");
                    assertThat(e.httpStatus()).isEqualTo(403);
                });
        verifyNoInteractions(keycloak);
        verify(users, never()).insertPassenger(any(), any(), any());
    }

    /** Compte désactivé dans Keycloak seulement (aucune ligne locale) : refusé, ni rôle attribué ni ligne écrite. */
    @Test
    void aKeycloakAccountDisabledThereIsRefused() {
        when(keycloak.findUserByUsername(ACTOR, OPAQUE)).thenReturn(Optional.of(remote(Set.of(), false)));

        assertThatThrownBy(() -> accounts.findOrCreate(PHONE)).isInstanceOfSatisfying(PassengerLoginException.class,
                e -> assertThat(e.reason()).isEqualTo(Reason.ACCOUNT_DISABLED));
        verify(keycloak, never()).assignRealmRoles(any(), any(), any(), any());
        verify(users, never()).insertPassenger(any(), any(), any());
    }

    // ---------------------------------------------------------------- autre rôle

    /** Tout compte local qui n'a pas exactement le rôle {@code PASSENGER} : {@code 403 FORBIDDEN}, sans Keycloak. */
    @Test
    void aLocalAccountWithAnyOtherRoleSetIsRefused() {
        for (Set<Role> roles : List.of(
                Set.of(Role.DRIVER),
                Set.of(Role.PASSENGER, Role.DRIVER),
                Set.of(Role.OPERATOR, Role.SUPPORT),
                Set.of(Role.ADMIN),
                Set.of(Role.PASSENGER, Role.ADMIN))) {
            when(users.findByPhoneNumber(PHONE)).thenReturn(Optional.of(local(roles, true)));

            assertThatThrownBy(() -> accounts.findOrCreate(PHONE))
                    .as("rôles %s", roles)
                    .isInstanceOfSatisfying(PassengerLoginException.class, e -> {
                        assertThat(e.reason()).isEqualTo(Reason.NOT_A_PASSENGER_ACCOUNT);
                        assertThat(e.code()).isEqualTo("FORBIDDEN");
                        assertThat(e.httpStatus()).isEqualTo(403);
                    });
        }
        verifyNoInteractions(keycloak);
        verify(users, never()).insertPassenger(any(), any(), any());
    }

    /** Un compte du personnel désactivé reçoit le même refus qu'un compte actif : le rôle est contrôlé avant l'état. */
    @Test
    void aDisabledStaffAccountGetsTheSameRefusalAsAnEnabledOne() {
        when(users.findByPhoneNumber(PHONE)).thenReturn(Optional.of(local(Set.of(Role.DRIVER), false)));

        assertThatThrownBy(() -> accounts.findOrCreate(PHONE)).isInstanceOfSatisfying(PassengerLoginException.class,
                e -> assertThat(e.reason()).isEqualTo(Reason.NOT_A_PASSENGER_ACCOUNT));
    }

    /** Compte Keycloak d'un autre rôle (aucune ligne locale) : jamais repris, aucun rôle ajouté, aucune ligne écrite. */
    @Test
    void aKeycloakAccountWithAnotherRoleIsNeverResumed() {
        for (Set<Role> roles : List.of(Set.of(Role.DRIVER), Set.of(Role.PASSENGER, Role.ADMIN), Set.of(Role.TABLET))) {
            when(keycloak.findUserByUsername(ACTOR, OPAQUE)).thenReturn(Optional.of(remote(roles, true)));

            assertThatThrownBy(() -> accounts.findOrCreate(PHONE))
                    .as("rôles %s", roles)
                    .isInstanceOfSatisfying(PassengerLoginException.class,
                            e -> assertThat(e.reason()).isEqualTo(Reason.NOT_A_PASSENGER_ACCOUNT));
        }
        verify(keycloak, never()).assignRealmRoles(any(), any(), any(), any());
        verify(keycloak, never()).createUser(any(), any());
        verify(users, never()).insertPassenger(any(), any(), any());
    }

    // ---------------------------------------------------------------- échecs de Keycloak

    /** Refus de création ({@code 4xx} autre que 409) : l'échec remonte, rien n'est écrit. */
    @Test
    void aKeycloakRefusalOnCreationFailsWithoutALocalRow() {
        KeycloakAdminException refused = new KeycloakAdminException("refus", 400);
        when(keycloak.findUserByUsername(ACTOR, OPAQUE)).thenReturn(Optional.empty());
        when(keycloak.createUser(any(), any())).thenThrow(refused);

        assertThatThrownBy(() -> accounts.findOrCreate(PHONE)).isSameAs(refused);
        // Aucune relecture : un refus sûr n'est pas une issue inconnue.
        verify(keycloak).findUserByUsername(ACTOR, OPAQUE);
        verify(users, never()).insertPassenger(any(), any(), any());
    }

    /** Échec de l'attribution du rôle : aucune ligne locale ; le compte Keycloak reste et sera repris. */
    @Test
    void aFailedRoleAssignmentWritesNoLocalRowAndLeavesTheAccountToBeResumed() {
        KeycloakAdminException failure = new KeycloakAdminException("rôle", 500);
        when(keycloak.findUserByUsername(ACTOR, OPAQUE)).thenReturn(Optional.empty());
        when(keycloak.createUser(any(), any())).thenReturn(ACCOUNT);
        doThrow(failure).when(keycloak).assignRealmRoles(ACTOR, ACCOUNT, PASSENGER, OFFLINE);

        assertThatThrownBy(() -> accounts.findOrCreate(PHONE)).isSameAs(failure);
        verify(users, never()).insertPassenger(any(), any(), any());
        verify(keycloak, never()).compensate(any(), any());
    }

    @Test
    void aFailedSearchFailsWithoutCreatingAnything() {
        KeycloakAdminException failure = new KeycloakAdminException("recherche", 503);
        when(keycloak.findUserByUsername(ACTOR, OPAQUE)).thenThrow(failure);

        assertThatThrownBy(() -> accounts.findOrCreate(PHONE)).isSameAs(failure);
        verify(keycloak, never()).createUser(any(), any());
        verify(users, never()).insertPassenger(any(), any(), any());
    }

    // ---------------------------------------------------------------- données personnelles

    @Test
    void theRefusalsCarryNoPersonalDataAndTheActorIsNotARealAccount() {
        for (Reason reason : Reason.values()) {
            assertThat(new PassengerLoginException(reason).getMessage()).doesNotContain("221").doesNotContain("770");
        }
        assertThat(new PassengerLoginException(Reason.NOT_A_PASSENGER_ACCOUNT).getMessage())
                .doesNotContain("DRIVER", "ADMIN", "chauffeur", "personnel", "rôle");
        assertThat(PassengerAccounts.LOGIN_ACTOR).isEqualTo(new UUID(0L, 0L));
    }

    // ---------------------------------------------------------------- nom d'utilisateur opaque (ADR 0086)

    /** Nom retenu avant tout appel à Keycloak : recherche et création, puis relecture, utilisent le même nom, jamais le numéro. */
    @Test
    void everyKeycloakCallOfAPassengerUsesTheReservedNameAndNeverTheNumber() {
        when(keycloak.findUserByUsername(any(), any()))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(remote(Set.of(), true)));
        when(keycloak.createUser(any(), any()))
                .thenThrow(KeycloakAdminException.creationOutcomeUnknown("perdue", null, null));
        when(users.insertPassenger(ACCOUNT, PHONE, NOW_MILLIS)).thenReturn(true);

        accounts.findOrCreate(PHONE);

        ArgumentCaptor<String> searched = forClass(String.class);
        verify(keycloak, times(2)).findUserByUsername(eq(ACTOR), searched.capture());
        ArgumentCaptor<NewKeycloakUser> created = forClass(NewKeycloakUser.class);
        verify(keycloak).createUser(eq(ACTOR), created.capture());
        assertThat(searched.getAllValues()).containsExactly(OPAQUE, OPAQUE);
        assertThat(created.getValue().username()).isEqualTo(OPAQUE);
        assertThat(searched.getAllValues()).noneMatch(name -> name.contains("770000101"));
        verify(usernames, times(1)).reserve(PHONE);
    }

    /** Un passager connu localement : ni réservation, ni appel à Keycloak. */
    @Test
    void aKnownPassengerReservesNothingAndCallsNothing() {
        when(users.findByPhoneNumber(PHONE)).thenReturn(Optional.of(local(Set.of(Role.PASSENGER), true)));

        accounts.findOrCreate(PHONE);

        verifyNoInteractions(usernames, keycloak);
    }

    /** Un compte désactivé ou d'un autre rôle, connu localement : refus sans réservation. */
    @Test
    void aRefusedLocalAccountReservesNothing() {
        when(users.findByPhoneNumber(PHONE)).thenReturn(Optional.of(local(Set.of(Role.DRIVER), true)));

        assertThatThrownBy(() -> accounts.findOrCreate(PHONE)).isInstanceOf(PassengerLoginException.class);

        verifyNoInteractions(usernames, keycloak);
    }

    /** Réservation impossible : aucun appel à Keycloak, donc aucun compte créé sans nom retenu. */
    @Test
    void aFailedReservationCallsKeycloakNever() {
        IllegalStateException failure = new IllegalStateException("base indisponible");
        when(usernames.reserve(PHONE)).thenThrow(failure);

        assertThatThrownBy(() -> accounts.findOrCreate(PHONE)).isSameAs(failure);

        verifyNoInteractions(keycloak);
        verify(users, never()).insertPassenger(any(), any(), any());
    }

    /** La réservation n'est supprimée qu'avec l'écriture de la ligne locale, jamais sur un échec ou un refus. */
    @Test
    void theReservationIsKeptWheneverTheLocalRowIsNotWritten() {
        KeycloakAdminException failure = new KeycloakAdminException("rôle", 500);
        when(keycloak.findUserByUsername(ACTOR, OPAQUE)).thenReturn(Optional.empty());
        when(keycloak.createUser(any(), any())).thenReturn(ACCOUNT);
        doThrow(failure).when(keycloak).assignRealmRoles(ACTOR, ACCOUNT, PASSENGER, OFFLINE);

        assertThatThrownBy(() -> accounts.findOrCreate(PHONE)).isSameAs(failure);

        verify(usernames, never()).release(any());
    }

    // ---------------------------------------------------------------- PASSENGER et offline_access, ensemble

    /** Aucun des deux rôles : un seul appel les attribue ensemble. */
    @Test
    void bothRolesAreAssignedTogetherInASingleCall() {
        when(keycloak.findUserByUsername(ACTOR, OPAQUE)).thenReturn(Optional.of(remote(Set.of(), true)));
        when(users.insertPassenger(ACCOUNT, PHONE, NOW_MILLIS)).thenReturn(true);

        accounts.findOrCreate(PHONE);

        verify(keycloak).assignRealmRoles(ACTOR, ACCOUNT, PASSENGER, OFFLINE);
        verify(keycloak, never()).assignRealmRoles(any(), any(), any());
    }

    /** Compte repris qui porte déjà {@code PASSENGER} : {@code offline_access} lui est attribué, lui seul. */
    @Test
    void aResumedAccountWithPassengerOnlyReceivesOfflineAccess() {
        when(keycloak.findUserByUsername(ACTOR, OPAQUE)).thenReturn(Optional.of(remote(PASSENGER, true)));
        when(users.insertPassenger(ACCOUNT, PHONE, NOW_MILLIS)).thenReturn(true);

        assertThat(accounts.findOrCreate(PHONE)).isEqualTo(new Account(ACCOUNT, true));

        verify(keycloak).assignRealmRoles(ACTOR, ACCOUNT, Set.of(), OFFLINE);
        verify(usernames).release(PHONE);
    }

    /** Compte repris qui ne porte que {@code offline_access} : {@code PASSENGER} lui est attribué, lui seul. */
    @Test
    void aResumedAccountWithOfflineAccessOnlyReceivesPassenger() {
        when(keycloak.findUserByUsername(ACTOR, OPAQUE))
                .thenReturn(Optional.of(new ExistingKeycloakUser(ACCOUNT, NOW, null, null, null, Set.of(), OFFLINE, true)));
        when(users.insertPassenger(ACCOUNT, PHONE, NOW_MILLIS)).thenReturn(true);

        accounts.findOrCreate(PHONE);

        verify(keycloak).assignRealmRoles(ACTOR, ACCOUNT, PASSENGER, Set.of());
    }

    /** Compte repris complet : aucune écriture dans Keycloak, ligne locale écrite, réservation supprimée. */
    @Test
    void aResumedCompleteAccountIsOnlyWrittenLocally() {
        when(keycloak.findUserByUsername(ACTOR, OPAQUE)).thenReturn(Optional.of(complete()));
        when(users.insertPassenger(ACCOUNT, PHONE, NOW_MILLIS)).thenReturn(true);

        accounts.findOrCreate(PHONE);

        verify(keycloak, never()).createUser(any(), any());
        verify(keycloak, never()).assignRealmRoles(any(), any(), any(), any());
        InOrder order = inOrder(users, usernames);
        order.verify(users).insertPassenger(ACCOUNT, PHONE, NOW_MILLIS);
        order.verify(usernames).release(PHONE);
    }

    /** Un compte qui porte {@code offline_access} mais un autre rôle du contrat reste refusé, sans rien attribuer. */
    @Test
    void offlineAccessDoesNotMakeAStaffAccountResumable() {
        when(keycloak.findUserByUsername(ACTOR, OPAQUE))
                .thenReturn(Optional.of(new ExistingKeycloakUser(
                        ACCOUNT, NOW, null, null, null, Set.of(Role.PASSENGER, Role.DRIVER), OFFLINE, true)));

        assertThatThrownBy(() -> accounts.findOrCreate(PHONE)).isInstanceOfSatisfying(PassengerLoginException.class,
                e -> assertThat(e.reason()).isEqualTo(Reason.NOT_A_PASSENGER_ACCOUNT));

        verify(keycloak, never()).assignRealmRoles(any(), any(), any(), any());
        verify(users, never()).insertPassenger(any(), any(), any());
    }

    /**
     * Rôle {@code offline_access} absent du royaume : l'attribution échoue (échec de Keycloak qui nomme le rôle), aucune
     * ligne locale n'est écrite, la réservation reste pour la reprise.
     */
    @Test
    void aRealmWithoutOfflineAccessFailsWithoutALocalRowAndKeepsTheReservation() {
        KeycloakAdminException failure = new KeycloakAdminException(
                "Rôle de royaume offline_access introuvable ou non attribuable dans Keycloak.", (Integer) null);
        when(keycloak.findUserByUsername(ACTOR, OPAQUE)).thenReturn(Optional.empty());
        when(keycloak.createUser(any(), any())).thenReturn(ACCOUNT);
        doThrow(failure).when(keycloak).assignRealmRoles(ACTOR, ACCOUNT, PASSENGER, OFFLINE);

        assertThatThrownBy(() -> accounts.findOrCreate(PHONE))
                .isSameAs(failure)
                .hasMessageContaining("offline_access");

        verify(users, never()).insertPassenger(any(), any(), any());
        verify(usernames, never()).release(any());
        verify(keycloak, never()).compensate(any(), any());
    }

    // ---------------------------------------------------------------- outils

    private static StoredUser local(Set<Role> roles, boolean enabled) {
        return new StoredUser(
                ACCOUNT,
                PHONE,
                null,
                null,
                null,
                null,
                roles.isEmpty() ? EnumSet.noneOf(Role.class) : EnumSet.copyOf(roles),
                enabled,
                NOW,
                null,
                null);
    }

    /** Compte Keycloak sans rôle technique. */
    private static ExistingKeycloakUser remote(Set<Role> roles, boolean enabled) {
        return new ExistingKeycloakUser(ACCOUNT, NOW, null, null, null, roles, enabled);
    }

    /** Compte Keycloak complet : {@code PASSENGER} et {@code offline_access}, actif. */
    private static ExistingKeycloakUser complete() {
        return new ExistingKeycloakUser(ACCOUNT, NOW, null, null, null, PASSENGER, OFFLINE, true);
    }
}
