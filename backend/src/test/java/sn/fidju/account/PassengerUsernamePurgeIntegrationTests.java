package sn.fidju.account;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.shared.PhoneNumber;

/**
 * Purge des noms d'utilisateur retenus (L1-ACC-01, issue #671 ; décision du 16 décembre 2026, pull request #673, choix
 * A) sur la vraie base PostgreSQL (Testcontainers), sous le rôle d'exécution {@code fidju_app}, avec les vraies
 * transactions, le verrou du numéro, l'horloge réglable et le faux Keycloak à échecs programmés : limite exacte des 30
 * jours, connexion en cours jamais cassée, reprise après la purge (nouveau nom, compte Keycloak orphelin), plusieurs
 * instances, journal.
 *
 * <p><strong>Données de test fictives</strong> : numéros inventés, de la forme {@code +2217700017xx}.
 */
@SpringBootTest
@Import({
    TestDatabaseConfiguration.class,
    OtpTestConfiguration.class,
    PassengerUsernamePurgeIntegrationTests.Doubles.class
})
@ExtendWith(OutputCaptureExtension.class)
class PassengerUsernamePurgeIntegrationTests {

    private static final PhoneNumber PHONE = PhoneNumber.of("+221770001711");
    private static final PhoneNumber OTHER_PHONE = PhoneNumber.of("+221770001712");
    private static final Duration THIRTY_DAYS = Duration.ofDays(30);

    @TestConfiguration(proxyBeanMethods = false)
    static class Doubles {

        @Bean
        @Primary
        ScriptedKeycloakAdmin passengerPurgeKeycloakAdmin(MutableClock clock) {
            return new ScriptedKeycloakAdmin(clock);
        }
    }

    @Autowired
    private PassengerUsernamePurge purge;

    @Autowired
    private PassengerAccounts accounts;

    @Autowired
    private StaffUserRepository users;

    @Autowired
    private ScriptedKeycloakAdmin keycloak;

    @Autowired
    private MutableClock clock;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @BeforeEach
    @AfterEach
    void reset() {
        jdbc.update("DELETE FROM fidju.passenger_keycloak_usernames");
        jdbc.update("DELETE FROM fidju.users WHERE phone_number IN (?, ?)", PHONE.value(), OTHER_PHONE.value());
        jdbc.update("DELETE FROM fidju.keycloak_admin_calls WHERE actor_id = ?", PassengerAccounts.LOGIN_ACTOR);
        clock.set(OtpTestConfiguration.START);
        keycloak.reset();
    }

    // ---------------------------------------------------------------- critère 1 : limite exacte des 30 jours

    /** 30 jours exactement : gardée ; 30 jours et 1 ms : supprimée ; plus récente : gardée. */
    @Test
    void aRowOlderThanThirtyDaysIsDeletedAndTheExactLimitAndNewerRowsStay() {
        Instant now = clock.instant();
        insert(PHONE, now.minus(THIRTY_DAYS).minusMillis(1));
        insert(OTHER_PHONE, now.minus(THIRTY_DAYS));
        PhoneNumber third = PhoneNumber.of("+221770001713");
        PhoneNumber fourth = PhoneNumber.of("+221770001714");
        insert(third, now.minus(THIRTY_DAYS).plusMillis(1));
        insert(fourth, now.minus(Duration.ofDays(2)));

        PassengerUsernamePurge.Result result = purge.purge();

        assertThat(result).isEqualTo(new PassengerUsernamePurge.Result(1, 0));
        assertThat(reserved(PHONE)).isFalse();
        assertThat(reserved(OTHER_PHONE)).isTrue();
        assertThat(reserved(third)).isTrue();
        assertThat(reserved(fourth)).isTrue();
    }

    @Test
    void aSecondPassDeletesNothingMore() {
        insert(PHONE, clock.instant().minus(THIRTY_DAYS).minusSeconds(1));

        assertThat(purge.purge().deleted()).isEqualTo(1);
        assertThat(purge.purge()).isEqualTo(new PassengerUsernamePurge.Result(0, 0));
    }

    // ---------------------------------------------------------------- critère 2 : connexion en cours

    /** Une transaction qui tient le verrou du numéro (connexion en cours) : la ligne reste ; libre, elle est supprimée. */
    @Test
    void aNumberLockedByAnotherTransactionIsLeftThenDeletedOnceFree() throws Exception {
        insert(PHONE, clock.instant().minus(THIRTY_DAYS).minusSeconds(1));
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<?> holder = executor.submit(() -> new TransactionTemplate(transactionManager).executeWithoutResult(s -> {
                users.lockPhoneNumber(PHONE);
                locked.countDown();
                await(release);
            }));
            assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();

            PassengerUsernamePurge.Result whileLocked = purge.purge();

            assertThat(whileLocked).isEqualTo(new PassengerUsernamePurge.Result(0, 1));
            assertThat(reserved(PHONE)).isTrue();
            release.countDown();
            holder.get(10, TimeUnit.SECONDS);
            assertThat(purge.purge()).isEqualTo(new PassengerUsernamePurge.Result(1, 0));
            assertThat(reserved(PHONE)).isFalse();
        } finally {
            release.countDown();
            executor.shutdownNow();
        }
    }

    /**
     * Une première connexion en cours sur une réservation de plus de 30 jours (reprise d'une ancienne tentative) : la
     * purge passe pendant l'appel de création à Keycloak, laisse la ligne, et la connexion finit sous l'ancien nom, sans
     * doublon ni compte perdu. La ligne est ensuite supprimée par la connexion elle-même (release).
     */
    @Test
    void aLoginInProgressIsNeverBrokenByThePurge() throws Exception {
        UUID reserved = insert(PHONE, clock.instant().minus(THIRTY_DAYS).minusSeconds(1));
        String reservedName = reserved.toString();
        ExecutorService executor = Executors.newSingleThreadExecutor();
        PassengerUsernamePurge.Result[] duringLogin = new PassengerUsernamePurge.Result[1];
        keycloak.onCreate(() -> {
            try {
                Callable<PassengerUsernamePurge.Result> pass = purge::purge;
                duringLogin[0] = executor.submit(pass).get(10, TimeUnit.SECONDS);
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        try {
            PassengerAccounts.Account account = accounts.findOrCreate(PHONE);

            assertThat(duringLogin[0]).isEqualTo(new PassengerUsernamePurge.Result(0, 1));
            assertThat(account.created()).isTrue();
            assertThat(keycloak.size()).isEqualTo(1);
            assertThat(keycloak.usernameOf(account.id())).contains(reservedName);
            assertThat(reserved(PHONE)).isFalse();
            assertThat(jdbc.queryForObject(
                            "SELECT count(*) FROM fidju.users WHERE phone_number = ?", Long.class, PHONE.value()))
                    .isEqualTo(1L);
        } finally {
            executor.shutdownNow();
        }
    }

    /**
     * Reprise après la purge, compte Keycloak déjà créé sous l'ancien nom (création interrompue avant la ligne locale) :
     * un nouveau nom opaque est tiré et un second compte est créé ; le premier reste, complet, sans ligne locale et
     * sans lien avec le numéro. Comportement constaté, pas une règle de nettoyage.
     */
    @Test
    void aLoginAfterThePurgeDrawsANewNameAndLeavesTheOldKeycloakAccountOrphaned() {
        keycloak.failAfterRoleAssignment(true);
        try {
            accounts.findOrCreate(PHONE);
        } catch (KeycloakAdminException expected) {
            // Réponse de l'attribution des rôles perdue : Keycloak a tout fait, la transaction du cœur est annulée.
        }
        keycloak.failAfterRoleAssignment(false);
        String oldName = reservedName(PHONE);
        UUID orphan = keycloak.findUserByUsername(oldName).orElseThrow().id();
        assertThat(keycloak.size()).isEqualTo(1);

        clock.advance(THIRTY_DAYS.plusMillis(1));
        assertThat(purge.purge()).isEqualTo(new PassengerUsernamePurge.Result(1, 0));
        assertThat(reserved(PHONE)).isFalse();

        PassengerAccounts.Account account = accounts.findOrCreate(PHONE);

        assertThat(account.created()).isTrue();
        assertThat(account.id()).isNotEqualTo(orphan);
        assertThat(keycloak.usernameOf(account.id())).isPresent().get().isNotEqualTo(oldName);
        assertThat(keycloak.size()).isEqualTo(2);
        assertThat(keycloak.usernameOf(orphan)).contains(oldName);
        assertThat(keycloak.rolesOf(orphan)).containsExactly(Role.PASSENGER);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.users WHERE id = ?", Long.class, orphan))
                .isZero();
    }

    /** Avant les 30 jours, la même reprise retrouve le même compte (comportement de la partie 3, inchangé). */
    @Test
    void beforeThirtyDaysTheSameAccountIsResumed() {
        keycloak.failAfterRoleAssignment(true);
        try {
            accounts.findOrCreate(PHONE);
        } catch (KeycloakAdminException expected) {
            // voir ci-dessus
        }
        keycloak.failAfterRoleAssignment(false);
        UUID orphan = keycloak.findUserByUsername(reservedName(PHONE)).orElseThrow().id();

        clock.advance(THIRTY_DAYS);
        assertThat(purge.purge()).isEqualTo(new PassengerUsernamePurge.Result(0, 0));

        assertThat(accounts.findOrCreate(PHONE).id()).isEqualTo(orphan);
        assertThat(keycloak.size()).isEqualTo(1);
    }

    // ---------------------------------------------------------------- critère 3 : plusieurs instances

    /** Deux purges simultanées (deux instances) : chaque ligne est supprimée une fois, aucune erreur. */
    @Test
    void twoSimultaneousPassesDeleteEachRowOnceWithoutError() throws Exception {
        Instant old = clock.instant().minus(THIRTY_DAYS).minusSeconds(1);
        for (int i = 0; i < 20; i++) {
            insert(PhoneNumber.of("+2217700018" + String.format("%02d", i)), old);
        }
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch start = new CountDownLatch(1);
            List<Future<PassengerUsernamePurge.Result>> passes = List.of(
                    executor.submit(() -> {
                        start.await();
                        return purge.purge();
                    }),
                    executor.submit(() -> {
                        start.await();
                        return purge.purge();
                    }));
            start.countDown();
            int deleted = 0;
            for (Future<PassengerUsernamePurge.Result> pass : passes) {
                PassengerUsernamePurge.Result result = pass.get(30, TimeUnit.SECONDS);
                deleted += result.deleted();
            }
            // Une ligne laissée par l'une (verrou pris par l'autre) est supprimée par l'autre : jamais laissée par les deux.
            assertThat(deleted).isEqualTo(20);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.passenger_keycloak_usernames", Long.class))
                    .isZero();
        } finally {
            executor.shutdownNow();
        }
    }

    // ---------------------------------------------------------------- critère 4 : journaux

    @Test
    void theLogGivesRowCountsOnly(CapturedOutput output) {
        insert(PHONE, clock.instant().minus(THIRTY_DAYS).minusSeconds(1));
        String name = reservedName(PHONE);

        purge.purge();

        assertThat(output.getAll())
                .contains("1 nom(s) d'utilisateur retenu(s) supprimé(s), 0 laissé(s)")
                .doesNotContain(PHONE.value(), "770001711", name);
    }

    @Test
    void nothingToDeleteWritesNoLine(CapturedOutput output) {
        insert(PHONE, clock.instant());

        purge.purge();

        assertThat(output.getAll()).doesNotContain("nom(s) d'utilisateur retenu(s) supprimé(s)");
    }

    // ---------------------------------------------------------------- outils

    private UUID insert(PhoneNumber phone, Instant reservedAt) {
        UUID username = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.passenger_keycloak_usernames (phone_number, username, reserved_at) VALUES (?, ?, ?)",
                phone.value(),
                username,
                reservedAt.atOffset(ZoneOffset.UTC));
        return username;
    }

    private boolean reserved(PhoneNumber phone) {
        return jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.passenger_keycloak_usernames WHERE phone_number = ?",
                        Long.class,
                        phone.value())
                == 1;
    }

    private String reservedName(PhoneNumber phone) {
        return jdbc.queryForObject(
                "SELECT username::text FROM fidju.passenger_keycloak_usernames WHERE phone_number = ?",
                String.class,
                phone.value());
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(30, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
