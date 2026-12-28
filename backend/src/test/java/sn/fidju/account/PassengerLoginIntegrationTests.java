package sn.fidju.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import sn.fidju.TestDatabase;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.account.PassengerLoginException.Reason;
import sn.fidju.shared.PhoneNumber;

/**
 * Connexion du passager par code SMS (L1-ACC-01, partie 2a) sur la vraie base (Testcontainers), avec les vraies
 * transactions, l'horloge réglable, le faux fournisseur SMS qui garde les codes, le faux Keycloak à échecs programmés
 * ({@link ScriptedKeycloakAdmin}) et un émetteur de jetons de test (aucun n'existe dans le cœur).
 *
 * <p><strong>Données de test fictives</strong> : numéros inventés, de la forme {@code +2217700012xx}.
 */
@SpringBootTest
@Import({TestDatabaseConfiguration.class, OtpTestConfiguration.class, PassengerLoginIntegrationTests.Doubles.class})
@ExtendWith(OutputCaptureExtension.class)
class PassengerLoginIntegrationTests {

    private static final String PHONE = "+221770001201";
    private static final String OTHER_PHONE = "+221770001202";

    /** Faux Keycloak à échecs programmés, prioritaire sur celui du cœur, et émetteur de jetons de test. */
    @TestConfiguration(proxyBeanMethods = false)
    static class Doubles {

        @Bean
        @Primary
        ScriptedKeycloakAdmin passengerLoginKeycloakAdmin(MutableClock clock) {
            return new ScriptedKeycloakAdmin(clock);
        }

        @Bean
        RecordingTokenIssuer recordingTokenIssuer() {
            return new RecordingTokenIssuer();
        }
    }

    /** Émetteur de test : garde les identifiants demandés, rend des jetons reconnaissables. */
    static final class RecordingTokenIssuer implements PassengerTokenIssuer {

        private final List<UUID> issuedFor = new ArrayList<>();

        @Override
        public synchronized PassengerTokens issueFor(UUID userId) {
            issuedFor.add(userId);
            return new PassengerTokens("acces-" + userId, "renouvellement-" + userId, null, 300, 1800);
        }

        synchronized List<UUID> issuedFor() {
            return List.copyOf(issuedFor);
        }

        synchronized void clear() {
            issuedFor.clear();
        }
    }

    @Autowired
    private OtpService otp;

    @Autowired
    private PassengerLoginService service;

    @Autowired
    private PassengerAccounts accounts;

    @Autowired
    private ScriptedKeycloakAdmin keycloak;

    @Autowired
    private RecordingTokenIssuer issuer;

    @Autowired
    private CapturingOtpSender sms;

    @Autowired
    private OtpProperties properties;

    @Autowired
    private MutableClock clock;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PassengerUsernames usernames;

    @BeforeEach
    void reset() {
        jdbc.update("DELETE FROM fidju.passenger_keycloak_usernames");
        jdbc.update("DELETE FROM fidju.otp_requests");
        jdbc.update("DELETE FROM fidju.otp_phone_states");
        jdbc.update("DELETE FROM fidju.users WHERE phone_number IN (?, ?)", PHONE, OTHER_PHONE);
        jdbc.update("DELETE FROM fidju.keycloak_admin_calls WHERE actor_id = ?", PassengerAccounts.LOGIN_ACTOR);
        clock.set(OtpTestConfiguration.START);
        sms.clear();
        keycloak.reset();
        issuer.clear();
    }

    // ---------------------------------------------------------------- création et retour d'un passager

    @Test
    void aNewPassengerGetsAnAccountAndTokens(CapturedOutput output) {
        OtpRequestCreated created = otp.request(PHONE, null);
        String code = sms.lastCode();

        PassengerLogin login = service.login(created.otpRequestId(), PHONE, code);

        assertThat(login.newAccount()).isTrue();
        assertThat(login.tokens().accessToken()).isEqualTo("acces-" + login.userId());
        assertThat(issuer.issuedFor()).containsExactly(login.userId());

        // Table locale : un compte passager seul, actif, sans nom, courriel ni langue, son propre auteur.
        Map<String, Object> row = jdbc.queryForMap(
                "SELECT id, roles::text AS roles, enabled, first_name, last_name, email, language, created_by_id,"
                        + " updated_by_id FROM fidju.users WHERE phone_number = ?",
                PHONE);
        assertThat(row.get("id")).isEqualTo(login.userId());
        assertThat(row.get("roles")).isEqualTo("{PASSENGER}");
        assertThat(row.get("enabled")).isEqualTo(true);
        assertThat(row.get("first_name")).isNull();
        assertThat(row.get("last_name")).isNull();
        assertThat(row.get("email")).isNull();
        assertThat(row.get("language")).isNull();
        assertThat(row.get("created_by_id")).isEqualTo(login.userId());
        assertThat(row.get("updated_by_id")).isEqualTo(login.userId());

        // Keycloak : un compte, nom d'utilisateur opaque (un UUID v4, sans lien avec le numéro), rôle PASSENGER et rôle
        // technique offline_access attribués ensemble.
        assertThat(keycloak.size()).isEqualTo(1);
        String username = keycloak.usernameOf(login.userId()).orElseThrow();
        assertThat(UUID.fromString(username).version()).isEqualTo(4);
        assertThat(username).doesNotContain("221770001201", "770001201");
        assertThat(keycloak.rolesOf(login.userId())).containsExactly(Role.PASSENGER);
        assertThat(keycloak.technicalRolesOf(login.userId())).containsExactly(TechnicalRole.OFFLINE_ACCESS);
        // Le nom retenu est supprimé avec l'écriture de la ligne locale.
        assertThat(reservations(PHONE)).isZero();

        // Journal d'audit : recherche, création, attribution des deux rôles en un seul appel, par l'auteur des connexions.
        assertThat(jdbc.queryForList(
                        "SELECT action || ':' || outcome FROM fidju.keycloak_admin_calls WHERE actor_id = ?",
                        String.class,
                        PassengerAccounts.LOGIN_ACTOR))
                .containsExactlyInAnyOrder(
                        "FIND_USER:SUCCEEDED", "CREATE_USER:SUCCEEDED", "ASSIGN_REALM_ROLES:SUCCEEDED");
        assertThat(jdbc.queryForObject(
                        "SELECT array_to_string(roles, ',') FROM fidju.keycloak_admin_calls"
                                + " WHERE actor_id = ? AND action = 'ASSIGN_REALM_ROLES'",
                        String.class,
                        PassengerAccounts.LOGIN_ACTOR))
                .isEqualTo("PASSENGER,offline_access");

        // Journaux : ni le code, ni un jeton, ni le numéro.
        assertThat(output.getAll())
                .doesNotContain("code=" + code)
                .doesNotContain("\"" + code + "\"")
                .doesNotContain(login.tokens().accessToken())
                .doesNotContain(login.tokens().refreshToken())
                .doesNotContain(PHONE)
                .doesNotContain(username);
    }

    @Test
    void aKnownPassengerKeepsTheSameAccountWithoutAnyKeycloakCall() {
        PassengerLogin first = loginWithNewCode(PHONE);
        long callsAfterFirst = auditCalls();

        PassengerLogin second = loginWithNewCode(PHONE);

        assertThat(second.userId()).isEqualTo(first.userId());
        assertThat(second.newAccount()).isFalse();
        assertThat(auditCalls()).isEqualTo(callsAfterFirst);
        assertThat(keycloak.size()).isEqualTo(1);
        assertThat(countUsers(PHONE)).isEqualTo(1);
        assertThat(reservations(PHONE)).isZero();
        assertThat(issuer.issuedFor()).containsExactly(first.userId(), first.userId());
    }

    @Test
    void theCodeIsConsumedOnceAndAReplayGetsOtpExpired() {
        OtpRequestCreated created = otp.request(PHONE, null);
        String code = sms.lastCode();
        PassengerLogin login = service.login(created.otpRequestId(), PHONE, code);

        Throwable replay = catchThrowable(() -> service.login(created.otpRequestId(), PHONE, code));

        assertThat(replay).isInstanceOfSatisfying(OtpException.class,
                e -> assertThat(e.code()).isEqualTo(OtpErrorCode.OTP_EXPIRED));
        assertThat(issuer.issuedFor()).containsExactly(login.userId());
        assertThat(countUsers(PHONE)).isEqualTo(1);
    }

    // ---------------------------------------------------------------- concurrence

    /** Deux premières connexions simultanées du même numéro (petit pool de test : deux fils au plus) : un seul compte. */
    @Test
    void concurrentFirstLoginsOfTheSameNumberCreateOneAccount() throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<PassengerAccounts.Account>> results = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                results.add(pool.submit(() -> {
                    start.await();
                    return accounts.findOrCreate(PhoneNumber.of(PHONE));
                }));
            }
            start.countDown();
            List<PassengerAccounts.Account> done = new ArrayList<>();
            for (Future<PassengerAccounts.Account> result : results) {
                done.add(result.get(60, TimeUnit.SECONDS));
            }

            assertThat(done).extracting(PassengerAccounts.Account::id).containsOnly(done.get(0).id());
            assertThat(done).filteredOn(PassengerAccounts.Account::created).hasSize(1);
            assertThat(keycloak.size()).isEqualTo(1);
            assertThat(countUsers(PHONE)).isEqualTo(1);
            assertThat(reservations(PHONE)).isZero();
            assertThat(keycloak.technicalRolesOf(done.get(0).id())).containsExactly(TechnicalRole.OFFLINE_ACCESS);
        } finally {
            pool.shutdownNow();
        }
    }

    /** Un autre appelant crée le compte Keycloak entre la recherche et la création : conflit, relecture, un seul compte. */
    @Test
    void aKeycloakAccountCreatedMeanwhileIsReread() {
        keycloak.concurrentCreationWithRoles(Set.of(Role.PASSENGER));

        PassengerLogin login = loginWithNewCode(PHONE);

        assertThat(login.newAccount()).isTrue();
        assertThat(keycloak.size()).isEqualTo(1);
        assertThat(keycloak.rolesOf(login.userId())).containsExactly(Role.PASSENGER);
        // Le gagnant n'avait que PASSENGER : le compte repris reçoit offline_access.
        assertThat(keycloak.technicalRolesOf(login.userId())).containsExactly(TechnicalRole.OFFLINE_ACCESS);
        assertThat(countUsers(PHONE)).isEqualTo(1);
    }

    // ---------------------------------------------------------------- issue inconnue et reprises

    /** Réponse de création perdue après le traitement par Keycloak : compte retrouvé par son nom, rôle attribué. */
    @Test
    void aLostCreationResponseIsReconciled() {
        keycloak.loseCreation(ScriptedKeycloakAdmin.LostCreation.AFTER_KEYCLOAK);

        PassengerLogin login = loginWithNewCode(PHONE);

        assertThat(login.newAccount()).isTrue();
        assertThat(keycloak.size()).isEqualTo(1);
        assertThat(keycloak.rolesOf(login.userId())).containsExactly(Role.PASSENGER);
        assertThat(keycloak.technicalRolesOf(login.userId())).containsExactly(TechnicalRole.OFFLINE_ACCESS);
        assertThat(countUsers(PHONE)).isEqualTo(1);
        assertThat(reservations(PHONE)).isZero();
    }

    /** Réponse perdue avant Keycloak : rien n'est créé, l'échec remonte, aucun jeton ; une nouvelle connexion réussit. */
    @Test
    void aCreationLostBeforeKeycloakFailsThenARetrySucceeds() {
        keycloak.loseCreation(ScriptedKeycloakAdmin.LostCreation.BEFORE_KEYCLOAK);
        OtpRequestCreated created = otp.request(PHONE, null);

        Throwable failure = catchThrowable(() -> service.login(created.otpRequestId(), PHONE, sms.lastCode()));

        assertThat(failure).isInstanceOf(KeycloakAdminException.class);
        assertThat(keycloak.size()).isZero();
        assertThat(countUsers(PHONE)).isZero();
        assertThat(issuer.issuedFor()).isEmpty();
        // Le nom a été retenu avant l'appel (transaction validée à part) : il survit à l'échec.
        String reserved = reservedUsername(PHONE);

        keycloak.loseCreation(ScriptedKeycloakAdmin.LostCreation.NONE);
        PassengerLogin retry = loginWithNewCode(PHONE);
        assertThat(retry.newAccount()).isTrue();
        assertThat(keycloak.size()).isEqualTo(1);
        assertThat(keycloak.usernameOf(retry.userId())).contains(reserved);
        assertThat(reservations(PHONE)).isZero();
    }

    /** Création interrompue avant l'attribution des rôles : le compte Keycloak reste sans rôle, la reprise l'achève. */
    @Test
    void aCreationInterruptedBeforeTheRolesIsResumedByTheNextLogin() {
        keycloak.failRoleAssignment(true);
        OtpRequestCreated created = otp.request(PHONE, null);
        Throwable failure = catchThrowable(() -> service.login(created.otpRequestId(), PHONE, sms.lastCode()));

        assertThat(failure).isInstanceOf(KeycloakAdminException.class);
        assertThat(keycloak.size()).isEqualTo(1);
        String reserved = reservedUsername(PHONE);
        UUID orphan = keycloak.findUserByUsername(reserved).orElseThrow().id();
        assertThat(keycloak.rolesOf(orphan)).isEmpty();
        assertThat(keycloak.technicalRolesOf(orphan)).isEmpty();
        assertThat(countUsers(PHONE)).isZero();
        assertThat(issuer.issuedFor()).isEmpty();

        keycloak.failRoleAssignment(false);
        PassengerLogin resumed = loginWithNewCode(PHONE);

        assertThat(resumed.userId()).isEqualTo(orphan);
        assertThat(resumed.newAccount()).isTrue();
        assertThat(keycloak.size()).isEqualTo(1);
        assertThat(keycloak.rolesOf(orphan)).containsExactly(Role.PASSENGER);
        assertThat(keycloak.technicalRolesOf(orphan)).containsExactly(TechnicalRole.OFFLINE_ACCESS);
        assertThat(countUsers(PHONE)).isEqualTo(1);
        assertThat(reservations(PHONE)).isZero();
    }

    /**
     * Création interrompue avant l'écriture locale (réponse de l'attribution des rôles perdue : Keycloak a tout fait, la
     * transaction du cœur est annulée) : le compte Keycloak est complet sans ligne locale, la reprise trouve le même nom,
     * donc le même compte, et écrit la ligne.
     */
    @Test
    void aCreationInterruptedBeforeTheLocalRowIsResumedWithoutADuplicate() {
        keycloak.failAfterRoleAssignment(true);
        OtpRequestCreated created = otp.request(PHONE, null);
        Throwable failure = catchThrowable(() -> service.login(created.otpRequestId(), PHONE, sms.lastCode()));

        assertThat(failure).isInstanceOf(KeycloakAdminException.class);
        assertThat(countUsers(PHONE)).isZero();
        assertThat(reservations(PHONE)).isEqualTo(1);
        UUID orphan = keycloak.findUserByUsername(reservedUsername(PHONE)).orElseThrow().id();
        assertThat(keycloak.rolesOf(orphan)).containsExactly(Role.PASSENGER);
        assertThat(keycloak.technicalRolesOf(orphan)).containsExactly(TechnicalRole.OFFLINE_ACCESS);

        keycloak.failAfterRoleAssignment(false);
        long callsBeforeResume = auditCalls();
        PassengerLogin again = loginWithNewCode(PHONE);

        assertThat(again.userId()).isEqualTo(orphan);
        assertThat(again.newAccount()).isTrue();
        assertThat(keycloak.size()).isEqualTo(1);
        assertThat(countUsers(PHONE)).isEqualTo(1);
        assertThat(reservations(PHONE)).isZero();
        // Reprise : une recherche seulement (le compte est complet), ni création ni attribution.
        assertThat(auditCalls() - callsBeforeResume).isEqualTo(1);
    }

    /** Le nom retenu par un échec de Keycloak (recherche) sert à la connexion suivante : un seul compte, ce nom. */
    @Test
    void aReservationLeftByAFailedSearchIsReusedByTheNextLogin() {
        keycloak.failSearch(true);
        OtpRequestCreated created = otp.request(PHONE, null);
        catchThrowable(() -> service.login(created.otpRequestId(), PHONE, sms.lastCode()));
        String reserved = reservedUsername(PHONE);
        assertThat(keycloak.size()).isZero();

        keycloak.failSearch(false);
        PassengerLogin retry = loginWithNewCode(PHONE);

        assertThat(keycloak.size()).isEqualTo(1);
        assertThat(keycloak.usernameOf(retry.userId())).contains(reserved);
        assertThat(reservations(PHONE)).isZero();
    }

    /** Compte repris qui porte déjà {@code PASSENGER} : {@code offline_access} lui est attribué, lui seul. */
    @Test
    void aResumedAccountWithPassengerOnlyReceivesOfflineAccess() {
        String reserved = usernames.reserve(PhoneNumber.of(PHONE));
        UUID existing = keycloak.createUser(new KeycloakAdmin.NewKeycloakUser(reserved, null, null, null));
        keycloak.assignRealmRoles(existing, Set.of(Role.PASSENGER));

        PassengerLogin login = loginWithNewCode(PHONE);

        assertThat(login.userId()).isEqualTo(existing);
        assertThat(keycloak.rolesOf(existing)).containsExactly(Role.PASSENGER);
        assertThat(keycloak.technicalRolesOf(existing)).containsExactly(TechnicalRole.OFFLINE_ACCESS);
        assertThat(keycloak.size()).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                        "SELECT array_to_string(roles, ',') FROM fidju.keycloak_admin_calls"
                                + " WHERE actor_id = ? AND action = 'ASSIGN_REALM_ROLES'",
                        String.class,
                        PassengerAccounts.LOGIN_ACTOR))
                .isEqualTo("offline_access");
    }

    /**
     * Rôle {@code offline_access} absent du royaume : échec clair, aucun des deux rôles attribué, aucune ligne locale ;
     * une fois le royaume corrigé, la connexion suivante reprend le même compte.
     */
    @Test
    void aRealmWithoutOfflineAccessFailsClearlyAndIsResumedOnceFixed() {
        keycloak.realmWithoutOfflineAccess(true);
        OtpRequestCreated created = otp.request(PHONE, null);
        Throwable failure = catchThrowable(() -> service.login(created.otpRequestId(), PHONE, sms.lastCode()));

        assertThat(failure).isInstanceOf(KeycloakAdminException.class).hasMessageContaining("offline_access");
        assertThat(countUsers(PHONE)).isZero();
        assertThat(issuer.issuedFor()).isEmpty();
        assertThat(keycloak.size()).isEqualTo(1);
        UUID orphan = keycloak.findUserByUsername(reservedUsername(PHONE)).orElseThrow().id();
        assertThat(keycloak.rolesOf(orphan)).isEmpty();
        assertThat(keycloak.technicalRolesOf(orphan)).isEmpty();
        assertThat(jdbc.queryForList(
                        "SELECT action || ':' || outcome FROM fidju.keycloak_admin_calls WHERE actor_id = ?",
                        String.class,
                        PassengerAccounts.LOGIN_ACTOR))
                .contains("ASSIGN_REALM_ROLES:FAILED");

        keycloak.realmWithoutOfflineAccess(false);
        PassengerLogin resumed = loginWithNewCode(PHONE);

        assertThat(resumed.userId()).isEqualTo(orphan);
        assertThat(keycloak.size()).isEqualTo(1);
        assertThat(keycloak.rolesOf(orphan)).containsExactly(Role.PASSENGER);
        assertThat(keycloak.technicalRolesOf(orphan)).containsExactly(TechnicalRole.OFFLINE_ACCESS);
        assertThat(countUsers(PHONE)).isEqualTo(1);
    }

    // ---------------------------------------------------------------- refus, aucun jeton

    @Test
    void aDisabledPassengerIsRefusedWithoutToken() {
        PassengerLogin first = loginWithNewCode(PHONE);
        jdbc.update("UPDATE fidju.users SET enabled = false WHERE phone_number = ?", PHONE);
        issuer.clear();
        OtpRequestCreated created = otp.request(PHONE, null);
        String code = sms.lastCode();

        Throwable refusal = catchThrowable(() -> service.login(created.otpRequestId(), PHONE, code));

        assertThat(refusal).isInstanceOfSatisfying(PassengerLoginException.class, e -> {
            assertThat(e.reason()).isEqualTo(Reason.ACCOUNT_DISABLED);
            assertThat(e.code()).isEqualTo("ACCOUNT_DISABLED");
        });
        assertThat(issuer.issuedFor()).isEmpty();
        assertThat(keycloak.size()).isEqualTo(1);
        // Le code est consommé : un rejeu reçoit OTP_EXPIRED.
        assertThat(catchThrowable(() -> service.login(created.otpRequestId(), PHONE, code)))
                .isInstanceOfSatisfying(OtpException.class,
                        e -> assertThat(e.code()).isEqualTo(OtpErrorCode.OTP_EXPIRED));
        assertThat(first.userId()).isNotNull();
    }

    /** Le compte du numéro porte un autre rôle (seul ou avec PASSENGER) : refus identique, aucun jeton, aucun compte créé. */
    @Test
    void anAccountWithAnotherRoleIsRefusedWithoutTokenWhateverItsState() {
        for (String roles : List.of("{DRIVER}", "{PASSENGER,DRIVER}", "{OPERATOR,SUPPORT}", "{ADMIN}")) {
            for (boolean enabled : List.of(true, false)) {
                jdbc.update("DELETE FROM fidju.users WHERE phone_number = ?", PHONE);
                jdbc.update("DELETE FROM fidju.otp_requests");
                jdbc.update("DELETE FROM fidju.otp_phone_states");
                OtpRequestCreated created = otp.request(PHONE, null);
                String code = sms.lastCode();
                UUID id = UUID.randomUUID();
                jdbc.update("INSERT INTO fidju.users (id, phone_number, first_name, last_name, roles, enabled,"
                                + " created_at, created_by_id, updated_at, updated_by_id)"
                                + " VALUES (?, ?, 'Prénom', 'Fictif', CAST(? AS varchar(20)[]), ?, now(), ?, now(), ?)",
                        id, PHONE, roles, enabled, id, id);

                Throwable refusal = catchThrowable(() -> service.login(created.otpRequestId(), PHONE, code));

                assertThat(refusal)
                        .as("rôles %s, actif %s", roles, enabled)
                        .isInstanceOfSatisfying(PassengerLoginException.class, e -> {
                            assertThat(e.reason()).isEqualTo(Reason.NOT_A_PASSENGER_ACCOUNT);
                            assertThat(e.code()).isEqualTo("FORBIDDEN");
                        });
            }
        }
        assertThat(issuer.issuedFor()).isEmpty();
        assertThat(keycloak.size()).isZero();
        assertThat(countUsers(PHONE)).isEqualTo(1);
        assertThat(reservations(PHONE)).isZero();
    }

    /**
     * Un compte Keycloak d'un autre rôle, sans ligne locale, n'est jamais repris : aucun rôle ajouté, pas
     * {@code offline_access} non plus. (Un nom opaque n'est celui d'aucun compte du personnel : le cas suppose un
     * matricule saisi au format du nom retenu.)
     */
    @Test
    void aKeycloakAccountWithAnotherRoleIsNeverResumed() {
        String reserved = usernames.reserve(PhoneNumber.of(PHONE));
        UUID staff = keycloak.createUser(new KeycloakAdmin.NewKeycloakUser(reserved, "Prénom", "Fictif", null));
        keycloak.assignRealmRoles(staff, Set.of(Role.DRIVER));
        OtpRequestCreated created = otp.request(PHONE, null);

        Throwable refusal = catchThrowable(() -> service.login(created.otpRequestId(), PHONE, sms.lastCode()));

        assertThat(refusal).isInstanceOfSatisfying(PassengerLoginException.class,
                e -> assertThat(e.reason()).isEqualTo(Reason.NOT_A_PASSENGER_ACCOUNT));
        assertThat(keycloak.rolesOf(staff)).containsExactly(Role.DRIVER);
        assertThat(keycloak.technicalRolesOf(staff)).isEmpty();
        assertThat(countUsers(PHONE)).isZero();
        assertThat(issuer.issuedFor()).isEmpty();
    }

    // ---------------------------------------------------------------- échec de Keycloak après le code consommé

    @Test
    void aKeycloakFailureAfterTheCodeWasConsumedGivesNoTokenAndTheCodeIsGone() {
        keycloak.failSearch(true);
        OtpRequestCreated created = otp.request(PHONE, null);
        String code = sms.lastCode();

        Throwable failure = catchThrowable(() -> service.login(created.otpRequestId(), PHONE, code));

        assertThat(failure).isInstanceOf(KeycloakAdminException.class);
        assertThat(issuer.issuedFor()).isEmpty();
        assertThat(countUsers(PHONE)).isZero();
        assertThat(consumed(created.otpRequestId())).isTrue();
        // Le même code ne sert plus : un rejeu reçoit OTP_EXPIRED, sans nouvel appel à Keycloak.
        keycloak.failSearch(false);
        assertThat(catchThrowable(() -> service.login(created.otpRequestId(), PHONE, code)))
                .isInstanceOfSatisfying(OtpException.class,
                        e -> assertThat(e.code()).isEqualTo(OtpErrorCode.OTP_EXPIRED));
        assertThat(keycloak.size()).isZero();
    }

    // ---------------------------------------------------------------- erreurs du code

    @Test
    void aWrongCodeIsCountedAndTouchesNeitherKeycloakNorTheAccounts() {
        OtpRequestCreated created = otp.request(PHONE, null);
        String wrong = sms.lastCode().equals("000000") ? "000001" : "000000";

        Throwable refusal = catchThrowable(() -> service.login(created.otpRequestId(), PHONE, wrong));

        assertThat(refusal).isInstanceOfSatisfying(OtpException.class,
                e -> assertThat(e.code()).isEqualTo(OtpErrorCode.OTP_INVALID));
        assertThat(jdbc.queryForObject(
                        "SELECT failed_attempts FROM fidju.otp_phone_states WHERE phone_number = ?",
                        Integer.class,
                        PHONE))
                .isEqualTo(1);
        assertThat(keycloak.size()).isZero();
        assertThat(countUsers(PHONE)).isZero();
        assertThat(auditCalls()).isZero();
        assertThat(issuer.issuedFor()).isEmpty();
    }

    @Test
    void aLockedNumberIsRefusedEvenWithTheRightCode() {
        OtpRequestCreated created = otp.request(PHONE, null);
        String code = sms.lastCode();
        String wrong = code.equals("000000") ? "000001" : "000000";
        int attempts = properties.maxFailedAttempts();
        Throwable last = null;
        for (int i = 0; i < attempts; i++) {
            last = catchThrowable(() -> service.login(created.otpRequestId(), PHONE, wrong));
        }
        assertThat(last).isInstanceOfSatisfying(OtpException.class,
                e -> assertThat(e.code()).isEqualTo(OtpErrorCode.OTP_LOCKED));

        Throwable locked = catchThrowable(() -> service.login(created.otpRequestId(), PHONE, code));

        assertThat(locked).isInstanceOfSatisfying(OtpException.class, e -> {
            assertThat(e.code()).isEqualTo(OtpErrorCode.OTP_LOCKED);
            assertThat(e.retryAfterSeconds()).isPresent();
        });
        assertThat(keycloak.size()).isZero();
        assertThat(issuer.issuedFor()).isEmpty();
    }

    @Test
    void anExpiredRequestGetsOtpExpiredWithoutAccount() {
        OtpRequestCreated created = otp.request(PHONE, null);
        String code = sms.lastCode();
        clock.set(created.expiresAt().plusSeconds(1));

        Throwable refusal = catchThrowable(() -> service.login(created.otpRequestId(), PHONE, code));

        assertThat(refusal).isInstanceOfSatisfying(OtpException.class,
                e -> assertThat(e.code()).isEqualTo(OtpErrorCode.OTP_EXPIRED));
        assertThat(keycloak.size()).isZero();
        assertThat(issuer.issuedFor()).isEmpty();
    }

    // ---------------------------------------------------------------- verrous

    /** Aucun appel à Keycloak sous le verrou du numéro : pendant la recherche, la ligne du numéro est libre. */
    @Test
    void keycloakIsNeverCalledWhileTheNumberLockIsHeld() {
        AtomicBoolean probed = new AtomicBoolean();
        AtomicBoolean lockFree = new AtomicBoolean();
        keycloak.onSearch(() -> {
            probed.set(true);
            try {
                // Connexion indépendante de toute transaction du cœur : échoue tout de suite si une transaction tient la
                // ligne.
                TestDatabase.owner().queryForList(
                        "SELECT 1 FROM fidju.otp_phone_states WHERE phone_number = ? FOR UPDATE NOWAIT", PHONE);
                lockFree.set(true);
            } catch (DataAccessException locked) {
                lockFree.set(false);
            }
        });

        loginWithNewCode(PHONE);

        assertThat(probed).isTrue();
        assertThat(lockFree).as("ligne otp_phone_states libre pendant l'appel à Keycloak").isTrue();
    }

    // ---------------------------------------------------------------- outils

    private PassengerLogin loginWithNewCode(String phone) {
        OtpRequestCreated created = otp.request(phone, null);
        return service.login(created.otpRequestId(), phone, sms.lastCode());
    }

    private long reservations(String phone) {
        return jdbc.queryForObject(
                "SELECT count(*) FROM fidju.passenger_keycloak_usernames WHERE phone_number = ?", Long.class, phone);
    }

    private String reservedUsername(String phone) {
        return jdbc.queryForObject(
                "SELECT username::text FROM fidju.passenger_keycloak_usernames WHERE phone_number = ?",
                String.class,
                phone);
    }

    private long countUsers(String phone) {
        return jdbc.queryForObject("SELECT count(*) FROM fidju.users WHERE phone_number = ?", Long.class, phone);
    }

    private long auditCalls() {
        return jdbc.queryForObject(
                "SELECT count(*) FROM fidju.keycloak_admin_calls WHERE actor_id = ?",
                Long.class,
                PassengerAccounts.LOGIN_ACTOR);
    }

    private boolean consumed(UUID otpRequestId) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT consumed_at IS NOT NULL FROM fidju.otp_requests WHERE id = ?", Boolean.class, otpRequestId));
    }
}
