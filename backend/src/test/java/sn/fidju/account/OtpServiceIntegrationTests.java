package sn.fidju.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.shared.Language;

/**
 * Code SMS de connexion sur la vraie base, transactions réelles, horloge réglable et faux fournisseur SMS qui garde
 * les codes. Paramètres par défaut (ADR 0031), sans délai avant renvoi.
 */
@SpringBootTest
@Import({TestDatabaseConfiguration.class, OtpTestConfiguration.class})
class OtpServiceIntegrationTests {

    private static final String PHONE = "+221770000101";
    private static final String OTHER_PHONE = "+221770000102";

    @Autowired
    private OtpService otp;

    @Autowired
    private OtpProperties properties;

    @Autowired
    private MutableClock clock;

    @Autowired
    private CapturingSmsGateway sms;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager transactions;

    @BeforeEach
    void reset() {
        jdbc.update("DELETE FROM fidju.otp_requests");
        jdbc.update("DELETE FROM fidju.otp_phone_states");
        clock.set(OtpTestConfiguration.START);
        sms.clear();
    }

    // ---------------------------------------------------------------- paramètres

    @Test
    void defaultParametersAreThoseOfAdr0031() {
        assertThat(properties.codeLength()).isEqualTo(6);
        assertThat(properties.validity()).isEqualTo(Duration.ofMinutes(5));
        assertThat(properties.maxFailedAttempts()).isEqualTo(5);
        assertThat(properties.lockDuration()).isEqualTo(Duration.ofMinutes(15));
        assertThat(properties.maxRequestsPerWindow()).isEqualTo(3);
        assertThat(properties.requestWindow()).isEqualTo(Duration.ofHours(1));
        assertThat(properties.resendDelay()).isNull();
    }

    // ---------------------------------------------------------------- demande

    @Test
    void requestSendsASixDigitCodeAndReturnsTheTimes() {
        OtpRequestCreated created = otp.request(PHONE, Language.WO);

        assertThat(created.otpRequestId()).isNotNull();
        assertThat(created.expiresAt()).isEqualTo(OtpTestConfiguration.START.plus(Duration.ofMinutes(5)));
        assertThat(created.resendAvailableAt()).isEqualTo(OtpTestConfiguration.START);
        assertThat(sms.sent()).singleElement().satisfies(sent -> {
            assertThat(sent.recipient().value()).isEqualTo(PHONE);
            assertThat(sent.digits()).matches("[0-9]{6}");
            assertThat(sent.language()).isEqualTo(Language.WO);
        });
        assertThat(jdbc.queryForObject(
                        "SELECT language FROM fidju.otp_requests WHERE id = ?", String.class, created.otpRequestId()))
                .isEqualTo("wo");
    }

    @Test
    void requestWithoutLanguageStoresNoLanguage() {
        OtpRequestCreated created = otp.request(PHONE, null);

        assertThat(sms.sent()).singleElement().satisfies(sent -> assertThat(sent.language()).isNull());
        assertThat(jdbc.queryForObject(
                        "SELECT language FROM fidju.otp_requests WHERE id = ?", String.class, created.otpRequestId()))
                .isNull();
    }

    @Test
    void codeIsNeverStoredInClear() {
        OtpRequestCreated created = otp.request(PHONE, Language.FR);
        String code = sms.lastCode();

        assertThat(jdbc.queryForList(
                        "SELECT column_name FROM information_schema.columns"
                                + " WHERE table_schema = 'fidju' AND table_name = 'otp_requests'",
                        String.class))
                .containsExactlyInAnyOrder(
                        "id",
                        "phone_number",
                        "code_salt",
                        "code_hash",
                        "language",
                        "created_at",
                        "expires_at",
                        "consumed_at",
                        "superseded_at");
        String row = jdbc.queryForObject(
                "SELECT row_to_json(r)::text FROM fidju.otp_requests r WHERE id = ?", String.class, created.otpRequestId());
        assertThat(row).doesNotContain(code);

        Map<String, Object> stored = jdbc.queryForMap(
                "SELECT code_salt, code_hash FROM fidju.otp_requests WHERE id = ?", created.otpRequestId());
        byte[] salt = (byte[]) stored.get("code_salt");
        byte[] hash = (byte[]) stored.get("code_hash");
        assertThat(salt).hasSize(16);
        assertThat(hash).hasSize(32).isEqualTo(OtpCodes.hash(salt, code));
    }

    @Test
    void newRequestSupersedesThePreviousOne() {
        OtpRequestCreated first = otp.request(PHONE, null);
        String firstCode = sms.lastCode();
        clock.advance(Duration.ofMinutes(1));
        OtpRequestCreated second = otp.request(PHONE, null);

        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.otp_requests"
                                + " WHERE phone_number = ? AND consumed_at IS NULL AND superseded_at IS NULL",
                        Integer.class,
                        PHONE))
                .isEqualTo(1);
        // Le code de la demande remplacée, même correct : OTP_EXPIRED, sans compter d'essai.
        assertThat(error(() -> otp.verify(first.otpRequestId(), PHONE, firstCode)).code())
                .isEqualTo(OtpErrorCode.OTP_EXPIRED);
        assertThat(failedAttempts(PHONE)).isZero();
        assertThat(otp.verify(second.otpRequestId(), PHONE, sms.lastCode()).otpRequestId())
                .isEqualTo(second.otpRequestId());
    }

    @Test
    void wrongCodesOnASupersededRequestAreNeverCounted() {
        OtpRequestCreated first = otp.request(PHONE, null);
        String firstCode = sms.lastCode();
        otp.request(PHONE, null);

        for (int i = 0; i < 10; i++) {
            assertThat(error(() -> otp.verify(first.otpRequestId(), PHONE, wrong(firstCode))).code())
                    .isEqualTo(OtpErrorCode.OTP_EXPIRED);
        }
        assertThat(failedAttempts(PHONE)).isZero();
        assertThat(lockedUntilIsSet(PHONE)).isFalse();
    }

    @Test
    void requestThatWaitedForTheNumberLockIsDatedAfterTheWait() throws Exception {
        otp.request(PHONE, null);
        clock.advance(Duration.ofMinutes(2));
        Instant afterWait = OtpTestConfiguration.START.plus(Duration.ofMinutes(10));

        Object result = afterWaitingForTheNumberLock(PHONE, () -> otp.request(PHONE, null), afterWait);

        assertThat(result).isInstanceOf(OtpRequestCreated.class);
        OtpRequestCreated created = (OtpRequestCreated) result;
        assertThat(created.expiresAt()).isEqualTo(afterWait.plus(Duration.ofMinutes(5)));
        assertThat(created.resendAvailableAt()).isEqualTo(afterWait);
        assertThat(jdbc.queryForObject(
                        "SELECT (extract(epoch FROM created_at) * 1000)::bigint FROM fidju.otp_requests WHERE id = ?",
                        Long.class,
                        created.otpRequestId()))
                .isEqualTo(afterWait.toEpochMilli());
    }

    @Test
    void concurrentRequestsLeaveASingleActiveCode() throws Exception {
        List<Callable<Object>> tasks = List.of(() -> otp.request(PHONE, null), () -> otp.request(PHONE, null));

        List<Object> results = runConcurrently(tasks);

        assertThat(results).allSatisfy(result -> assertThat(result).isInstanceOf(OtpRequestCreated.class));
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.otp_requests"
                                + " WHERE phone_number = ? AND consumed_at IS NULL AND superseded_at IS NULL",
                        Integer.class,
                        PHONE))
                .isEqualTo(1);
    }

    // ---------------------------------------------------------------- limite par numéro

    @Test
    void fourthRequestWithinTheHourIsRateLimitedUntilTheOldestLeavesTheWindow() {
        otp.request(PHONE, null);
        clock.advance(Duration.ofMinutes(1));
        otp.request(PHONE, null);
        clock.advance(Duration.ofMinutes(1));
        otp.request(PHONE, null);
        clock.advance(Duration.ofMinutes(1));

        OtpException limited = error(() -> otp.request(PHONE, null));

        assertThat(limited.code()).isEqualTo(OtpErrorCode.RATE_LIMITED);
        assertThat(limited.code().httpStatus()).isEqualTo(429);
        // Première demande à START, sortie de la fenêtre à START + 1 h ; il est START + 3 min.
        assertThat(limited.retryAfterSeconds()).hasValue(Duration.ofMinutes(57).toSeconds());
        assertThat(sms.sent()).hasSize(3);
        assertThat(requestCount(PHONE)).isEqualTo(3);

        // Un autre numéro n'est pas concerné.
        otp.request(OTHER_PHONE, null);

        clock.set(OtpTestConfiguration.START.plus(Duration.ofHours(1)));
        otp.request(PHONE, null);
        assertThat(requestCount(PHONE)).isEqualTo(4);
    }

    // ---------------------------------------------------------------- vérification

    @Test
    void correctCodeIsConsumedOnceAndResetsTheCounter() {
        OtpRequestCreated created = otp.request(PHONE, null);
        String code = sms.lastCode();
        for (int i = 0; i < 3; i++) {
            assertThat(error(() -> otp.verify(created.otpRequestId(), PHONE, wrong(code))).code())
                    .isEqualTo(OtpErrorCode.OTP_INVALID);
        }
        assertThat(failedAttempts(PHONE)).isEqualTo(3);

        VerifiedPhoneNumber verified = otp.verify(created.otpRequestId(), PHONE, code);

        assertThat(verified.phoneNumber().value()).isEqualTo(PHONE);
        assertThat(verified.otpRequestId()).isEqualTo(created.otpRequestId());
        assertThat(verified.toString()).doesNotContain(PHONE);
        assertThat(failedAttempts(PHONE)).isZero();
        assertThat(jdbc.queryForObject(
                        "SELECT consumed_at IS NOT NULL FROM fidju.otp_requests WHERE id = ?",
                        Boolean.class,
                        created.otpRequestId()))
                .isTrue();

        // Rejeu après succès : OTP_EXPIRED, sans compter d'essai.
        assertThat(error(() -> otp.verify(created.otpRequestId(), PHONE, code)).code())
                .isEqualTo(OtpErrorCode.OTP_EXPIRED);
        assertThat(failedAttempts(PHONE)).isZero();
    }

    @Test
    void wrongCodeIsCountedOnThePhoneNumber() {
        OtpRequestCreated created = otp.request(PHONE, null);

        OtpException invalid = error(() -> otp.verify(created.otpRequestId(), PHONE, wrong(sms.lastCode())));

        assertThat(invalid.code()).isEqualTo(OtpErrorCode.OTP_INVALID);
        assertThat(invalid.code().httpStatus()).isEqualTo(422);
        assertThat(invalid.retryAfterSeconds()).isEmpty();
        assertThat(failedAttempts(PHONE)).isEqualTo(1);
    }

    @Test
    void codeOfAnotherLengthIsAWrongCode() {
        OtpRequestCreated created = otp.request(PHONE, null);

        assertThat(error(() -> otp.verify(created.otpRequestId(), PHONE, "1234")).code())
                .isEqualTo(OtpErrorCode.OTP_INVALID);
        assertThat(failedAttempts(PHONE)).isEqualTo(1);
    }

    @Test
    void fifthWrongCodeLocksTheNumberEvenForTheRightCode() {
        OtpRequestCreated created = otp.request(PHONE, null);
        String code = sms.lastCode();
        for (int i = 1; i <= 4; i++) {
            assertThat(error(() -> otp.verify(created.otpRequestId(), PHONE, wrong(code))).code())
                    .isEqualTo(OtpErrorCode.OTP_INVALID);
        }

        OtpException fifth = error(() -> otp.verify(created.otpRequestId(), PHONE, wrong(code)));

        assertThat(fifth.code()).isEqualTo(OtpErrorCode.OTP_LOCKED);
        assertThat(fifth.code().httpStatus()).isEqualTo(429);
        assertThat(fifth.retryAfterSeconds()).hasValue(15 * 60L);
        assertThat(lockedUntilIsSet(PHONE)).isTrue();

        clock.advance(Duration.ofMinutes(1));
        OtpException withRightCode = error(() -> otp.verify(created.otpRequestId(), PHONE, code));
        assertThat(withRightCode.code()).isEqualTo(OtpErrorCode.OTP_LOCKED);
        assertThat(withRightCode.retryAfterSeconds()).hasValue(14 * 60L);
        // Le code n'a pas été consommé, mais le blocage tient jusqu'à son expiration.
        assertThat(jdbc.queryForObject(
                        "SELECT consumed_at IS NULL FROM fidju.otp_requests WHERE id = ?",
                        Boolean.class,
                        created.otpRequestId()))
                .isTrue();
    }

    @Test
    void lockedNumberCannotRequestACodeAndNoSmsIsSent() {
        lock(PHONE);
        int sentBefore = sms.sent().size();
        int requestsBefore = requestCount(PHONE);
        clock.advance(Duration.ofMinutes(5));

        OtpException locked = error(() -> otp.request(PHONE, Language.FR));

        assertThat(locked.code()).isEqualTo(OtpErrorCode.OTP_LOCKED);
        assertThat(locked.retryAfterSeconds()).hasValue(10 * 60L);
        assertThat(sms.sent()).hasSize(sentBefore);
        assertThat(requestCount(PHONE)).isEqualTo(requestsBefore);
    }

    @Test
    void lockIsFixedAndTheCounterRestartsFromZeroWhenItEnds() {
        lock(PHONE);
        clock.advance(Duration.ofMinutes(15));

        OtpRequestCreated afterLock = otp.request(PHONE, null);
        String code = sms.lastCode();
        assertThat(failedAttempts(PHONE)).isZero();
        assertThat(lockedUntilIsSet(PHONE)).isFalse();

        // Le compteur repart de zéro : quatre essais erronés de plus ne bloquent pas, le cinquième bloque de nouveau
        // pour la même durée (jamais progressive).
        for (int i = 1; i <= 4; i++) {
            assertThat(error(() -> otp.verify(afterLock.otpRequestId(), PHONE, wrong(code))).code())
                    .isEqualTo(OtpErrorCode.OTP_INVALID);
        }
        OtpException relocked = error(() -> otp.verify(afterLock.otpRequestId(), PHONE, wrong(code)));
        assertThat(relocked.code()).isEqualTo(OtpErrorCode.OTP_LOCKED);
        assertThat(relocked.retryAfterSeconds()).hasValue(15 * 60L);
    }

    @Test
    void endOfLockAlsoResetsTheCounterForVerification() {
        OtpRequestCreated created = otp.request(PHONE, null);
        String code = sms.lastCode();
        lockWith(created, code);
        clock.advance(Duration.ofMinutes(15));

        // Le blocage est levé à la vérification aussi ; la demande a expiré entre-temps (5 min) : OTP_EXPIRED.
        assertThat(error(() -> otp.verify(created.otpRequestId(), PHONE, code)).code())
                .isEqualTo(OtpErrorCode.OTP_EXPIRED);
        assertThat(failedAttempts(PHONE)).isZero();
        assertThat(lockedUntilIsSet(PHONE)).isFalse();
    }

    @Test
    void newRequestDoesNotResetTheCounter() {
        OtpRequestCreated first = otp.request(PHONE, null);
        String firstCode = sms.lastCode();
        error(() -> otp.verify(first.otpRequestId(), PHONE, wrong(firstCode)));
        error(() -> otp.verify(first.otpRequestId(), PHONE, wrong(firstCode)));
        clock.advance(Duration.ofMinutes(1));

        OtpRequestCreated second = otp.request(PHONE, null);
        String secondCode = sms.lastCode();
        assertThat(failedAttempts(PHONE)).isEqualTo(2);
        error(() -> otp.verify(second.otpRequestId(), PHONE, wrong(secondCode)));
        error(() -> otp.verify(second.otpRequestId(), PHONE, wrong(secondCode)));

        assertThat(error(() -> otp.verify(second.otpRequestId(), PHONE, wrong(secondCode))).code())
                .isEqualTo(OtpErrorCode.OTP_LOCKED);
    }

    @Test
    void requestIssuedForAnotherNumberIsExpiredAndCountsNothing() {
        OtpRequestCreated forPhone = otp.request(PHONE, null);
        String code = sms.lastCode();
        otp.request(OTHER_PHONE, null);

        assertThat(error(() -> otp.verify(forPhone.otpRequestId(), OTHER_PHONE, code)).code())
                .isEqualTo(OtpErrorCode.OTP_EXPIRED);
        assertThat(error(() -> otp.verify(forPhone.otpRequestId(), OTHER_PHONE, wrong(code))).code())
                .isEqualTo(OtpErrorCode.OTP_EXPIRED);
        assertThat(failedAttempts(PHONE)).isZero();
        assertThat(failedAttempts(OTHER_PHONE)).isZero();
        // La demande reste utilisable par son numéro.
        assertThat(otp.verify(forPhone.otpRequestId(), PHONE, code).phoneNumber().value()).isEqualTo(PHONE);
    }

    @Test
    void numberWithoutAnyRequestOrUnknownRequestIsExpired() {
        assertThat(error(() -> otp.verify(UUID.randomUUID(), OTHER_PHONE, "123456")).code())
                .isEqualTo(OtpErrorCode.OTP_EXPIRED);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.otp_phone_states", Integer.class))
                .isZero();

        otp.request(PHONE, null);
        assertThat(error(() -> otp.verify(UUID.randomUUID(), PHONE, "123456")).code())
                .isEqualTo(OtpErrorCode.OTP_EXPIRED);
        assertThat(failedAttempts(PHONE)).isZero();
    }

    @Test
    void expiredCodeIsRejectedWithoutCountingAnAttempt() {
        OtpRequestCreated created = otp.request(PHONE, null);
        String code = sms.lastCode();
        clock.advance(Duration.ofMinutes(5).minusMillis(1));
        clock.advance(Duration.ofMillis(1));

        assertThat(error(() -> otp.verify(created.otpRequestId(), PHONE, code)).code())
                .isEqualTo(OtpErrorCode.OTP_EXPIRED);
        assertThat(error(() -> otp.verify(created.otpRequestId(), PHONE, wrong(code))).code())
                .isEqualTo(OtpErrorCode.OTP_EXPIRED);
        assertThat(failedAttempts(PHONE)).isZero();
    }

    @Test
    void codeIsStillValidJustBeforeExpiry() {
        OtpRequestCreated created = otp.request(PHONE, null);
        clock.advance(Duration.ofMinutes(5).minusMillis(1));

        assertThat(otp.verify(created.otpRequestId(), PHONE, sms.lastCode()).otpRequestId())
                .isEqualTo(created.otpRequestId());
    }

    @Test
    void codeThatExpiresWhileWaitingForTheNumberLockIsExpiredAndCountsNothing() throws Exception {
        OtpRequestCreated created = otp.request(PHONE, null);
        String code = sms.lastCode();
        // La vérification arrive avant l'expiration, mais n'obtient le verrou du numéro qu'après.
        clock.advance(Duration.ofMinutes(4));
        Instant afterWait = created.expiresAt().plusMillis(1);

        Object rightCode = afterWaitingForTheNumberLock(
                PHONE, () -> otp.verify(created.otpRequestId(), PHONE, code), afterWait);
        Object wrongCode = afterWaitingForTheNumberLock(
                PHONE, () -> otp.verify(created.otpRequestId(), PHONE, wrong(code)), afterWait);

        assertThat(rightCode).isInstanceOfSatisfying(OtpException.class, failure -> assertThat(failure.code())
                .isEqualTo(OtpErrorCode.OTP_EXPIRED));
        assertThat(wrongCode).isInstanceOfSatisfying(OtpException.class, failure -> assertThat(failure.code())
                .isEqualTo(OtpErrorCode.OTP_EXPIRED));
        assertThat(failedAttempts(PHONE)).isZero();
        assertThat(jdbc.queryForObject(
                        "SELECT consumed_at IS NULL FROM fidju.otp_requests WHERE id = ?",
                        Boolean.class,
                        created.otpRequestId()))
                .isTrue();
    }

    @Test
    void concurrentVerificationsOfTheSameCodeSucceedOnlyOnce() throws Exception {
        for (int round = 0; round < 5; round++) {
            clock.advance(Duration.ofHours(1));
            OtpRequestCreated created = otp.request(PHONE, null);
            String code = sms.lastCode();
            List<Callable<Object>> tasks = List.of(
                    () -> otp.verify(created.otpRequestId(), PHONE, code),
                    () -> otp.verify(created.otpRequestId(), PHONE, code));

            List<Object> results = runConcurrently(tasks);

            assertThat(results).filteredOn(VerifiedPhoneNumber.class::isInstance).hasSize(1);
            assertThat(results)
                    .filteredOn(OtpException.class::isInstance)
                    .singleElement()
                    .satisfies(failure -> assertThat(((OtpException) failure).code())
                            .isEqualTo(OtpErrorCode.OTP_EXPIRED));
            assertThat(failedAttempts(PHONE)).isZero();
        }
    }

    // ---------------------------------------------------------------- saisie

    @Test
    void malformedInputsAreValidationErrors() {
        for (String phone : new String[] {null, "", "770000101", "+33000000000", "+22177000010", "+2217700001011",
            "+221 770000101", "+221770000101\n"}) {
            OtpException onRequest = error(() -> otp.request(phone, null));
            assertThat(onRequest.code()).isEqualTo(OtpErrorCode.VALIDATION_ERROR);
            assertThat(onRequest.code().httpStatus()).isEqualTo(400);
            assertThat(onRequest.field()).isEqualTo("phoneNumber");
            assertThat(error(() -> otp.verify(UUID.randomUUID(), phone, "123456")).field())
                    .isEqualTo("phoneNumber");
        }
        for (String code : new String[] {null, "", "123", "123456789", "12a456", " 123456"}) {
            OtpException onVerify = error(() -> otp.verify(UUID.randomUUID(), PHONE, code));
            assertThat(onVerify.code()).isEqualTo(OtpErrorCode.VALIDATION_ERROR);
            assertThat(onVerify.field()).isEqualTo("code");
        }
        assertThat(error(() -> otp.verify(null, PHONE, "123456")).field()).isEqualTo("otpRequestId");
        assertThat(sms.sent()).isEmpty();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.otp_phone_states", Integer.class))
                .isZero();
    }

    @Test
    void errorMessagesNeverContainTheCodeOrTheNumber() {
        OtpRequestCreated created = otp.request(PHONE, null);
        String code = sms.lastCode();
        List<OtpException> errors = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            errors.add(error(() -> otp.verify(created.otpRequestId(), PHONE, wrong(code))));
        }
        errors.add(error(() -> otp.verify(created.otpRequestId(), PHONE, code)));
        errors.add(error(() -> otp.request(PHONE, null)));

        assertThat(errors).allSatisfy(failure -> {
            assertThat(failure.getMessage()).doesNotContain(code).doesNotContain(PHONE);
            assertThat(failure.toString()).doesNotContain(code).doesNotContain(PHONE);
        });
    }

    // ---------------------------------------------------------------- outils

    /** Bloque le numéro par cinq essais erronés sur une nouvelle demande. */
    private void lock(String phone) {
        OtpRequestCreated created = otp.request(phone, null);
        lockWith(created, sms.lastCode());
    }

    private void lockWith(OtpRequestCreated created, String code) {
        for (int i = 0; i < 5; i++) {
            error(() -> otp.verify(created.otpRequestId(), PHONE, wrong(code)));
        }
        assertThat(lockedUntilIsSet(PHONE)).isTrue();
    }

    /** Un autre code de même longueur. */
    static String wrong(String code) {
        char first = code.charAt(0);
        char changed = (char) ('0' + (first - '0' + 1) % 10);
        return changed + code.substring(1);
    }

    static OtpException error(ThrowingCallable call) {
        Throwable thrown = catchThrowable(call);
        assertThat(thrown).isInstanceOf(OtpException.class);
        return (OtpException) thrown;
    }

    private int failedAttempts(String phone) {
        List<Integer> found = jdbc.queryForList(
                "SELECT failed_attempts FROM fidju.otp_phone_states WHERE phone_number = ?", Integer.class, phone);
        return found.isEmpty() ? 0 : found.get(0);
    }

    private boolean lockedUntilIsSet(String phone) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT locked_until IS NOT NULL FROM fidju.otp_phone_states WHERE phone_number = ?",
                Boolean.class,
                phone));
    }

    private int requestCount(String phone) {
        return jdbc.queryForObject(
                "SELECT count(*) FROM fidju.otp_requests WHERE phone_number = ?", Integer.class, phone);
    }

    /**
     * Lance {@code task} pendant qu'une autre transaction tient le verrou du numéro ({@code SELECT ... FOR UPDATE}
     * sur {@code otp_phone_states}) ; une fois la tâche en attente de ce verrou, règle l'horloge sur {@code
     * releasedAt}, puis libère le verrou. Rend la valeur de la tâche ou l'exception {@link OtpException} levée.
     */
    private Object afterWaitingForTheNumberLock(String phone, Callable<Object> task, Instant releasedAt)
            throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch held = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try {
            Future<?> holder = executor.submit(() -> new TransactionTemplate(transactions).executeWithoutResult(tx -> {
                jdbc.queryForList("SELECT id FROM fidju.otp_phone_states WHERE phone_number = ? FOR UPDATE", phone);
                held.countDown();
                awaitQuietly(release);
            }));
            assertThat(held.await(30, TimeUnit.SECONDS)).isTrue();
            Future<Object> waiting = executor.submit(() -> {
                try {
                    return task.call();
                } catch (OtpException e) {
                    return e;
                }
            });
            awaitATransactionWaitingForTheNumberLock(waiting);
            clock.set(releasedAt);
            release.countDown();
            holder.get(30, TimeUnit.SECONDS);
            return waiting.get(30, TimeUnit.SECONDS);
        } finally {
            release.countDown();
            executor.shutdownNow();
        }
    }

    private void awaitATransactionWaitingForTheNumberLock(Future<Object> waiting) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
        while (jdbc.queryForObject(
                        "SELECT count(*) FROM pg_stat_activity WHERE datname = current_database()"
                                + " AND wait_event_type = 'Lock' AND query ILIKE '%otp_phone_states%'",
                        Integer.class)
                == 0) {
            if (waiting.isDone() || System.nanoTime() > deadline) {
                throw new AssertionError("La tâche n'a pas attendu le verrou du numéro.");
            }
            Thread.sleep(10);
        }
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            if (!latch.await(30, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Verrou du numéro tenu trop longtemps.");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    /** Lance les tâches en même temps ; chaque résultat est la valeur rendue ou l'exception levée. */
    private static List<Object> runConcurrently(List<Callable<Object>> tasks) throws InterruptedException {
        ExecutorService executor = Executors.newFixedThreadPool(tasks.size());
        try {
            CountDownLatch start = new CountDownLatch(1);
            List<Future<Object>> futures = new ArrayList<>();
            for (Callable<Object> task : tasks) {
                futures.add(executor.submit(() -> {
                    start.await();
                    return task.call();
                }));
            }
            start.countDown();
            List<Object> results = new ArrayList<>();
            for (Future<Object> future : futures) {
                try {
                    results.add(future.get(30, TimeUnit.SECONDS));
                } catch (ExecutionException e) {
                    results.add(e.getCause());
                } catch (java.util.concurrent.TimeoutException e) {
                    throw new AssertionError("Tâche concurrente trop longue", e);
                }
            }
            return results;
        } finally {
            executor.shutdownNow();
        }
    }
}
