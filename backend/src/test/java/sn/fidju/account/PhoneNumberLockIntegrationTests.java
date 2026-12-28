package sn.fidju.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import sn.fidju.TestDatabase;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.shared.Language;
import sn.fidju.shared.PhoneNumber;

/**
 * Verrou du numéro (L1-ACC-01, issue #653) sur la vraie base : la première connexion d'un passager, la création d'un
 * compte du personnel et le changement de numéro d'un compte du personnel passent l'une après l'autre quand ils visent le
 * même numéro, si bien qu'aucun compte Keycloak {@code PASSENGER} ne reste sans ligne locale.
 *
 * <p><b>Déterminisme, sans attente fixe</b> : une opération est suspendue sur un verrou à fermeture ({@link Pause}) à
 * l'intérieur de son appel à Keycloak, donc <em>pendant qu'elle tient le verrou du numéro</em> ; l'autre opération est
 * lancée, puis le test attend, en sondant {@code pg_locks} par une connexion indépendante, qu'un verrou consultatif soit
 * en attente (l'autre opération est bloquée sur le verrou, pas encore terminée) ; seulement alors la suspension est levée.
 * Le sondage s'arrête à la condition ou à une échéance (échec), jamais après une durée fixée.
 *
 * <p>Le pool de connexions de test est de trois : une opération suspendue (une connexion), l'autre en attente (une), et
 * l'écriture du journal d'audit Keycloak, qui prend sa propre transaction (une).
 *
 * <p><strong>Données de test fictives</strong> : numéros inventés, de la forme {@code +2217700013xx}.
 */
@SpringBootTest
@Import({TestDatabaseConfiguration.class, OtpTestConfiguration.class, PassengerLoginIntegrationTests.Doubles.class})
class PhoneNumberLockIntegrationTests {

    private static final String PHONE = "+221770001301";
    private static final String OTHER_PHONE = "+221770001302";
    private static final String NEW_PHONE = "+221770001303";
    private static final String UNRELATED_PHONE = "+221770001304";
    private static final String EMPLOYEE_NUMBER = "FDJ-1301";
    private static final String[] PHONES = {PHONE, OTHER_PHONE, NEW_PHONE, UNRELATED_PHONE};

    private static final long TIMEOUT_SECONDS = 60;

    @Autowired
    private PassengerAccounts passengers;

    @Autowired
    private StaffUserService staff;

    @Autowired
    private StaffUserUpdateService staffUpdates;

    @Autowired
    private ScriptedKeycloakAdmin keycloak;

    @Autowired
    private JdbcTemplate jdbc;

    private final UUID admin = UUID.randomUUID();
    private ExecutorService pool;

    /** Opération suspendue : signale qu'elle est arrivée, puis attend d'être relâchée. Ne suspend qu'une fois. */
    private static final class Pause implements Runnable {

        private final CountDownLatch entered = new CountDownLatch(1);
        private final CountDownLatch release = new CountDownLatch(1);
        private final AtomicBoolean used = new AtomicBoolean();

        @Override
        public void run() {
            if (!used.compareAndSet(false, true)) {
                return;
            }
            entered.countDown();
            try {
                if (!release.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("Suspension jamais levée par le test.");
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
        }

        void awaitEntered() throws InterruptedException {
            assertThat(entered.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)).as("opération arrivée à sa suspension").isTrue();
        }

        void release() {
            release.countDown();
        }
    }

    @BeforeEach
    void reset() {
        clean();
        keycloak.reset();
        pool = Executors.newFixedThreadPool(2);
    }

    @AfterEach
    void cleanUp() {
        pool.shutdownNow();
        keycloak.reset();
        clean();
    }

    private void clean() {
        jdbc.update("DELETE FROM fidju.user_driver_profiles WHERE employee_number = ?", EMPLOYEE_NUMBER);
        for (String phone : PHONES) {
            jdbc.update("DELETE FROM fidju.users WHERE phone_number = ?", phone);
        }
        jdbc.update("DELETE FROM fidju.keycloak_admin_calls");
        jdbc.update("DELETE FROM fidju.passenger_keycloak_usernames");
    }

    // ---------------------------------------------------------------- première connexion en cours

    /** Critères 1 et 3 : première connexion en cours, création d'un chauffeur au même numéro. */
    @Test
    void aStaffCreationWaitsForAFirstLoginInProgressOnTheSameNumber() throws Exception {
        Pause login = new Pause();
        keycloak.onSearch(login);
        Future<PassengerAccounts.Account> firstLogin = pool.submit(() -> passengers.findOrCreate(PhoneNumber.of(PHONE)));
        login.awaitEntered();

        Future<?> creation = pool.submit(() -> staff.create(driver(PHONE, EMPLOYEE_NUMBER), admin));
        awaitBlockedOnALock();
        assertThat(creation.isDone()).as("la création attend la première connexion").isFalse();
        login.release();

        PassengerAccounts.Account account = firstLogin.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        assertThat(failureOf(creation))
                .isInstanceOfSatisfying(AccountException.class,
                        e -> assertThat(e.code()).isEqualTo(AccountException.Code.USER_ALREADY_EXISTS));

        assertThat(account.created()).isTrue();
        assertThat(count("SELECT count(*) FROM fidju.users WHERE phone_number = ?", PHONE)).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM fidju.users WHERE id = ?", account.id())).isEqualTo(1);
        assertThat(keycloak.size()).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM fidju.passenger_keycloak_usernames WHERE phone_number = ?", PHONE))
                .isZero();
        assertNoPassengerAccountWithoutLocalRow();
    }

    /** Critères 2 et 3 : première connexion en cours, changement du numéro d'un chauffeur vers ce numéro. */
    @Test
    void aChangeOfNumberToTheNumberOfAFirstLoginInProgressWaitsAndIsRefused() throws Exception {
        UUID driver = staff.create(driver(OTHER_PHONE, EMPLOYEE_NUMBER), admin).id();
        Pause login = new Pause();
        keycloak.onSearch(login);
        Future<PassengerAccounts.Account> firstLogin = pool.submit(() -> passengers.findOrCreate(PhoneNumber.of(PHONE)));
        login.awaitEntered();

        Future<?> change = pool.submit(() -> staffUpdates.update(driver, changeNumberTo(PHONE), admin));
        awaitBlockedOnALock();
        assertThat(change.isDone()).as("le changement attend la première connexion").isFalse();
        login.release();

        PassengerAccounts.Account account = firstLogin.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        assertThat(failureOf(change))
                .isInstanceOfSatisfying(AccountException.class,
                        e -> assertThat(e.code()).isEqualTo(AccountException.Code.USER_ALREADY_EXISTS));

        assertThat(account.created()).isTrue();
        assertThat(jdbc.queryForObject("SELECT phone_number FROM fidju.users WHERE id = ?", String.class, driver))
                .isEqualTo(OTHER_PHONE);
        assertThat(count("SELECT count(*) FROM fidju.users WHERE phone_number = ?", PHONE)).isEqualTo(1);
        assertThat(keycloak.size()).isEqualTo(2);
        assertNoPassengerAccountWithoutLocalRow();
    }

    // ---------------------------------------------------------------- opération du personnel en cours

    /**
     * Critères 1 et 3, dans l'autre sens : création d'un chauffeur en cours (suspendue dans Keycloak, verrous tenus),
     * première connexion du même numéro. Avant le correctif, la connexion créait son compte Keycloak {@code PASSENGER}
     * (le nom d'utilisateur du chauffeur est son matricule : aucun conflit), puis était refusée sur la ligne locale du
     * chauffeur, en laissant ce compte sans ligne locale.
     */
    @Test
    void aFirstLoginWaitsForAStaffCreationInProgressAndLeavesNoKeycloakAccount() throws Exception {
        Pause creating = new Pause();
        keycloak.onCreate(creating);
        Future<?> creation = pool.submit(() -> staff.create(driver(PHONE, EMPLOYEE_NUMBER), admin));
        creating.awaitEntered();

        Future<PassengerAccounts.Account> firstLogin = pool.submit(() -> passengers.findOrCreate(PhoneNumber.of(PHONE)));
        awaitBlockedOnALock();
        assertThat(firstLogin.isDone()).as("la connexion attend la création").isFalse();
        creating.release();

        creation.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        assertThat(failureOf(firstLogin))
                .isInstanceOfSatisfying(PassengerLoginException.class,
                        e -> assertThat(e.reason()).isEqualTo(PassengerLoginException.Reason.NOT_A_PASSENGER_ACCOUNT));

        // Un seul compte Keycloak : celui du chauffeur ; la connexion refusée n'a appelé Keycloak ni pour chercher ni créer.
        assertThat(keycloak.size()).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM fidju.users WHERE phone_number = ?", PHONE)).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM fidju.keycloak_admin_calls WHERE actor_id = ?",
                        PassengerAccounts.LOGIN_ACTOR))
                .isZero();
        // Refusée sur la ligne locale du chauffeur : aucun nom n'a été retenu.
        assertThat(count("SELECT count(*) FROM fidju.passenger_keycloak_usernames WHERE phone_number = ?", PHONE))
                .isZero();
        assertNoPassengerAccountWithoutLocalRow();
    }

    /**
     * Critères 2 et 3, dans l'autre sens : changement de numéro en cours (suspendu dans Keycloak, verrous tenus, compte
     * du back-office dont le nom d'utilisateur est le numéro), première connexion du nouveau numéro.
     */
    @Test
    void aFirstLoginWaitsForAChangeOfNumberInProgressAndLeavesNoKeycloakAccount() throws Exception {
        UUID operator = staff.create(operator(OTHER_PHONE), admin).id();
        Pause changing = new Pause();
        keycloak.onUpdate(changing);
        Future<?> change = pool.submit(() -> staffUpdates.update(operator, changeNumberTo(NEW_PHONE), admin));
        changing.awaitEntered();

        Future<PassengerAccounts.Account> firstLogin =
                pool.submit(() -> passengers.findOrCreate(PhoneNumber.of(NEW_PHONE)));
        awaitBlockedOnALock();
        assertThat(firstLogin.isDone()).as("la connexion attend le changement").isFalse();
        changing.release();

        change.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        assertThat(failureOf(firstLogin))
                .isInstanceOfSatisfying(PassengerLoginException.class,
                        e -> assertThat(e.reason()).isEqualTo(PassengerLoginException.Reason.NOT_A_PASSENGER_ACCOUNT));

        assertThat(keycloak.size()).isEqualTo(1);
        assertThat(keycloak.usernameOf(operator)).contains(NEW_PHONE);
        assertThat(count("SELECT count(*) FROM fidju.keycloak_admin_calls WHERE actor_id = ?",
                        PassengerAccounts.LOGIN_ACTOR))
                .isZero();
        assertNoPassengerAccountWithoutLocalRow();
    }

    // ---------------------------------------------------------------- ancien et nouveau numéros, autres numéros

    /** Le changement de numéro prend le verrou du nouveau numéro, tenu ici par une autre transaction. */
    @Test
    void aChangeOfNumberWaitsForTheLockOfTheNewNumber() throws Exception {
        assertWaitsForNumberLock(NEW_PHONE);
    }

    /** Le changement de numéro prend aussi le verrou de l'ancien numéro. */
    @Test
    void aChangeOfNumberWaitsForTheLockOfTheOldNumber() throws Exception {
        assertWaitsForNumberLock(OTHER_PHONE);
    }

    private void assertWaitsForNumberLock(String heldNumber) throws Exception {
        UUID operator = staff.create(operator(OTHER_PHONE), admin).id();
        try (Connection holder = DriverManager.getConnection(
                TestDatabase.container().getJdbcUrl(), TestDatabase.MIGRATION_USER, TestDatabase.MIGRATION_PASSWORD)) {
            holder.setAutoCommit(false);
            lockNumber(holder, heldNumber);

            Future<?> change = pool.submit(() -> staffUpdates.update(operator, changeNumberTo(NEW_PHONE), admin));
            awaitBlockedOnALock();
            assertThat(change.isDone()).as("le changement attend le verrou du numéro " + (heldNumber.equals(NEW_PHONE) ? "nouveau" : "ancien")).isFalse();

            holder.commit();
            change.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        }
        assertThat(jdbc.queryForObject("SELECT phone_number FROM fidju.users WHERE id = ?", String.class, operator))
                .isEqualTo(NEW_PHONE);
    }

    /** Le verrou est propre au numéro : la première connexion d'un autre numéro n'attend pas une création en cours. */
    @Test
    void aFirstLoginOfAnotherNumberDoesNotWaitForAStaffCreationInProgress() throws Exception {
        Pause creating = new Pause();
        keycloak.onCreate(creating);
        Future<?> creation = pool.submit(() -> staff.create(driver(PHONE, EMPLOYEE_NUMBER), admin));
        creating.awaitEntered();
        try {
            // Sans attente de verrou : la connexion de l'autre numéro aboutit pendant que la création est suspendue.
            Future<PassengerAccounts.Account> other =
                    pool.submit(() -> passengers.findOrCreate(PhoneNumber.of(UNRELATED_PHONE)));
            assertThat(other.get(TIMEOUT_SECONDS, TimeUnit.SECONDS).created()).isTrue();
            assertThat(creation.isDone()).isFalse();
        } finally {
            creating.release();
        }
        creation.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        assertThat(keycloak.size()).isEqualTo(2);
        assertNoPassengerAccountWithoutLocalRow();
    }

    // ---------------------------------------------------------------- numéro pris après une première connexion interrompue

    /**
     * Première connexion interrompue après la création dans Keycloak (compte complet, aucune ligne locale, nom retenu),
     * puis un compte du personnel prend le numéro. Le nom d'utilisateur du passager étant opaque, Keycloak ne refuse plus
     * la création du personnel par un conflit de nom : la table locale et le verrou suffisent, la création aboutit. La
     * connexion suivante est refusée sur la ligne locale du personnel, sans appel à Keycloak ni nouvelle réservation. Le
     * compte laissé dans Keycloak reste, comme avant, à supprimer à la main ; le nom retenu permet de le retrouver. Le
     * compte du personnel ne reçoit pas {@code offline_access}.
     */
    @Test
    void aStaffAccountTakingTheNumberOfAnInterruptedFirstLoginLeavesTheOrphanFindable() {
        keycloak.failAfterRoleAssignment(true);
        Throwable interrupted = catchThrowable(() -> passengers.findOrCreate(PhoneNumber.of(PHONE)));
        assertThat(interrupted).isInstanceOf(KeycloakAdminException.class);
        keycloak.failAfterRoleAssignment(false);
        String reserved = jdbc.queryForObject(
                "SELECT username::text FROM fidju.passenger_keycloak_usernames WHERE phone_number = ?",
                String.class,
                PHONE);
        UUID orphan = keycloak.findUserByUsername(reserved).orElseThrow().id();

        UUID operator = staff.create(operator(PHONE), admin).id();

        assertThat(keycloak.size()).isEqualTo(2);
        assertThat(keycloak.technicalRolesOf(operator)).isEmpty();
        assertThat(count("SELECT count(*) FROM fidju.users WHERE id = ?", orphan)).isZero();
        long callsBefore = count("SELECT count(*) FROM fidju.keycloak_admin_calls WHERE actor_id = ?",
                PassengerAccounts.LOGIN_ACTOR);

        assertThat(catchThrowable(() -> passengers.findOrCreate(PhoneNumber.of(PHONE))))
                .isInstanceOfSatisfying(PassengerLoginException.class,
                        e -> assertThat(e.reason()).isEqualTo(PassengerLoginException.Reason.NOT_A_PASSENGER_ACCOUNT));

        assertThat(count("SELECT count(*) FROM fidju.keycloak_admin_calls WHERE actor_id = ?",
                        PassengerAccounts.LOGIN_ACTOR))
                .isEqualTo(callsBefore);
        assertThat(jdbc.queryForObject(
                        "SELECT username::text FROM fidju.passenger_keycloak_usernames WHERE phone_number = ?",
                        String.class,
                        PHONE))
                .isEqualTo(reserved);
    }

    // ---------------------------------------------------------------- outils

    private static NewStaffUser driver(String phone, String employeeNumber) {
        return new NewStaffUser(PhoneNumber.of(phone), null, "Prénom", "Fictif", Language.FR, Set.of(Role.DRIVER),
                employeeNumber, "ZG-1301");
    }

    private static NewStaffUser operator(String phone) {
        return new NewStaffUser(PhoneNumber.of(phone), null, "Autre", "Fictive", Language.FR, Set.of(Role.OPERATOR),
                null, null);
    }

    private static StaffUserUpdate changeNumberTo(String phone) {
        return new StaffUserUpdate(PhoneNumber.of(phone), false, null, null, null, null, null);
    }

    /** Verrou du numéro pris par une connexion à part, tenu jusqu'à la fin de sa transaction. */
    private static void lockNumber(Connection connection, String phone) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.execute("SELECT pg_advisory_xact_lock("
                    + StaffUserRepository.phoneLockKey(PhoneNumber.of(phone)) + ")");
        }
    }

    /**
     * Attend, par une connexion indépendante du cœur, qu'une transaction soit en attente d'un verrou consultatif :
     * condition observée, pas une durée. Échoue à l'échéance.
     */
    private void awaitBlockedOnALock() throws InterruptedException {
        JdbcTemplate probe = TestDatabase.owner();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(TIMEOUT_SECONDS);
        while (System.nanoTime() < deadline) {
            Long waiting = probe.queryForObject(
                    "SELECT count(*) FROM pg_locks WHERE locktype = 'advisory' AND NOT granted", Long.class);
            if (waiting != null && waiting > 0) {
                return;
            }
            Thread.sleep(5);
        }
        throw new AssertionError("Aucune transaction en attente d'un verrou consultatif.");
    }

    /** Échec de l'opération, une fois terminée. */
    private static Throwable failureOf(Future<?> future) throws InterruptedException, TimeoutException {
        Throwable thrown = catchThrowable(() -> future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS));
        assertThat(thrown).isInstanceOf(ExecutionException.class);
        return thrown.getCause();
    }

    private long count(String sql, Object... arguments) {
        return jdbc.queryForObject(sql, Long.class, arguments);
    }

    /**
     * Aucun compte Keycloak {@code PASSENGER} dont l'identifiant n'est pas dans la table locale. Le nom d'utilisateur d'un
     * passager étant opaque, on ne le cherche plus par numéro : tous les comptes {@code PASSENGER} du faux Keycloak sont
     * examinés (la base de test ne contient que ceux de ce test, nettoyée avant et après).
     */
    private void assertNoPassengerAccountWithoutLocalRow() {
        keycloak.onSearch(null);
        for (UUID id : keycloak.idsWithRole(Role.PASSENGER)) {
            assertThat(count("SELECT count(*) FROM fidju.users WHERE id = ?", id))
                    .as("ligne locale du compte Keycloak PASSENGER " + id)
                    .isEqualTo(1);
        }
    }
}
