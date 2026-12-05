package sn.fidju.account;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import sn.fidju.shared.Language;
import sn.fidju.shared.PhoneNumber;

/**
 * Exécuteur d'envoi des codes ({@link OtpSendDispatcher}), sans Spring ni base : mise en file non bloquante, file
 * saturée sans repli synchrone, échecs et refus comptés sans effet sur l'appelant, numéro du personnel sans envoi,
 * journaux sans code.
 */
@ExtendWith(OutputCaptureExtension.class)
class OtpSendDispatcherTests {

    private static final PhoneNumber PHONE = PhoneNumber.of("+221770000701");
    private static final String CODE = "48271906";

    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final BlockingSender sender = new BlockingSender();
    private OtpSendDispatcher dispatcher;

    private OtpSendDispatcher dispatcher(int threads, int queue) {
        OtpProperties properties = new OtpProperties(
                8, Duration.ofMinutes(5), 5, Duration.ofMinutes(15), 3, Duration.ofHours(1), null, 100,
                Duration.ofHours(1), Duration.ofSeconds(2), threads, queue);
        dispatcher = new OtpSendDispatcher(sender, properties, meters);
        return dispatcher;
    }

    @AfterEach
    void stop() {
        sender.release();
        if (dispatcher != null) {
            dispatcher.shutdown();
        }
    }

    private static OtpSendDispatcher.Task request(boolean smsRecipient) {
        return new OtpSendDispatcher.Task(UUID.randomUUID(), PHONE, new LoginCode(CODE), Language.FR, smsRecipient);
    }

    private double outcome(String outcome) {
        return meters.counter(OtpSendDispatcher.METER_SMS, "outcome", outcome).count();
    }

    @Test
    void queuingNeverWaitsForTheProvider() throws Exception {
        dispatcher(1, 10);
        sender.blockSends();

        long begin = System.nanoTime();
        dispatcher.enqueue(request(true));
        dispatcher.enqueue(request(true));
        Duration elapsed = Duration.ofNanos(System.nanoTime() - begin);

        // Le fournisseur est bloqué : si le fil de l'appelant l'attendait, l'appel ne rendrait jamais la main.
        assertThat(elapsed).isLessThan(Duration.ofMillis(500));
        assertThat(sender.sent).isEmpty();

        sender.release();
        assertThat(dispatcher.awaitIdle(Duration.ofSeconds(5))).isTrue();
        assertThat(sender.sent).hasSize(2);
        assertThat(outcome("sent")).isEqualTo(2.0);
    }

    @Test
    void sendsNeverRunInTheCallerThread() throws Exception {
        dispatcher(2, 10);
        String caller = Thread.currentThread().getName();

        dispatcher.enqueue(request(true));
        dispatcher.enqueue(request(true));
        assertThat(dispatcher.awaitIdle(Duration.ofSeconds(5))).isTrue();

        assertThat(sender.threads).hasSize(2).doesNotContain(caller).allSatisfy(name -> assertThat(name)
                .startsWith("otp-sms-"));
    }

    /**
     * File saturée : un fil occupé, une place en file, le reste abandonné, compté et journalisé ; l'appelant n'est jamais
     * bloqué et aucun envoi ne se replie dans son fil (pas de {@code CallerRunsPolicy}).
     */
    @Test
    void aFullQueueAbandonsTheSendWithoutBlockingNorRunningInTheCallerThread(CapturedOutput output) throws Exception {
        dispatcher(1, 1);
        sender.blockSends();
        String caller = Thread.currentThread().getName();

        long begin = System.nanoTime();
        for (int i = 0; i < 5; i++) {
            dispatcher.enqueue(request(true));
        }
        Duration elapsed = Duration.ofNanos(System.nanoTime() - begin);

        // 1 en cours (fil), 1 en file, 3 abandonnés.
        assertThat(elapsed).isLessThan(Duration.ofMillis(500));
        assertThat(outcome("abandoned")).isEqualTo(3.0);
        assertThat(output.getAll()).contains("envoi abandonné").doesNotContain(CODE).doesNotContain("+22177").doesNotContain("*****");

        sender.release();
        assertThat(dispatcher.awaitIdle(Duration.ofSeconds(5))).isTrue();
        assertThat(sender.sent).hasSize(2);
        assertThat(sender.threads).doesNotContain(caller);
        assertThat(outcome("sent")).isEqualTo(2.0);
    }

    @Test
    void aProviderFailureIsCountedAndNeverReachesTheCaller(CapturedOutput output) throws Exception {
        dispatcher(1, 10);
        sender.failSends = true;

        dispatcher.enqueue(request(true));
        assertThat(dispatcher.awaitIdle(Duration.ofSeconds(5))).isTrue();

        assertThat(outcome("failed")).isEqualTo(1.0);
        assertThat(outcome("sent")).isZero();
        assertThat(output.getAll()).contains("échoué").doesNotContain(CODE).doesNotContain("+22177").doesNotContain("*****");
        assertThat(output.getAll()).doesNotContain("+221770000701");

        // Le fil survit : l'envoi suivant part.
        sender.failSends = false;
        dispatcher.enqueue(request(true));
        assertThat(dispatcher.awaitIdle(Duration.ofSeconds(5))).isTrue();
        assertThat(sender.sent).hasSize(1);
    }

    @Test
    void aSendPolicyRefusalIsCountedAndNothingIsSent() throws Exception {
        dispatcher(1, 10);
        sender.refuseAuthorization = true;

        dispatcher.enqueue(request(true));
        assertThat(dispatcher.awaitIdle(Duration.ofSeconds(5))).isTrue();

        assertThat(outcome("refused")).isEqualTo(1.0);
        assertThat(outcome("failed")).isZero();
        assertThat(sender.sent).isEmpty();
    }

    @Test
    void aStaffNumberFollowsTheSamePathButNothingIsAuthorizedNorSent() throws Exception {
        dispatcher(1, 10);

        dispatcher.enqueue(request(false));
        assertThat(dispatcher.awaitIdle(Duration.ofSeconds(5))).isTrue();

        assertThat(sender.authorized).isEmpty();
        assertThat(sender.sent).isEmpty();
        assertThat(outcome("sent")).isZero();
        assertThat(outcome("refused")).isZero();
        assertThat(outcome("failed")).isZero();
    }

    @Test
    void enqueueAfterCommitSendsNothingBeforeCommitAndNothingOnRollback() throws Exception {
        dispatcher(1, 10);
        TransactionSynchronizationManager.initSynchronization();
        try {
            dispatcher.enqueueAfterCommit(request(true));
            assertThat(dispatcher.awaitIdle(Duration.ofSeconds(1))).isTrue();
            assertThat(sender.sent).isEmpty();
            // Annulation : afterCompletion seul, jamais afterCommit.
            for (TransactionSynchronization sync : TransactionSynchronizationManager.getSynchronizations()) {
                sync.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK);
            }
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
        assertThat(dispatcher.awaitIdle(Duration.ofSeconds(1))).isTrue();
        assertThat(sender.sent).isEmpty();

        TransactionSynchronizationManager.initSynchronization();
        try {
            dispatcher.enqueueAfterCommit(request(true));
            for (TransactionSynchronization sync : TransactionSynchronizationManager.getSynchronizations()) {
                sync.afterCommit();
            }
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
        assertThat(dispatcher.awaitIdle(Duration.ofSeconds(5))).isTrue();
        assertThat(sender.sent).hasSize(1);
    }

    @Test
    void withoutAnActiveTransactionTheSendIsQueuedAtOnce() throws Exception {
        dispatcher(1, 10);

        dispatcher.enqueueAfterCommit(request(true));

        assertThat(dispatcher.awaitIdle(Duration.ofSeconds(5))).isTrue();
        assertThat(sender.sent).hasSize(1);
    }

    @Test
    void theTaskNeverShowsTheCodeNorTheFullNumber() {
        String text = request(true).toString();

        assertThat(text).doesNotContain(CODE).doesNotContain("+221770000701").doesNotContain("+22177");
    }

    /** Double de la SPI : peut bloquer les envois, les refuser ou les faire échouer. */
    private static final class BlockingSender implements OtpSender {

        final List<PhoneNumber> authorized = new CopyOnWriteArrayList<>();
        final List<PhoneNumber> sent = new CopyOnWriteArrayList<>();
        final List<String> threads = new CopyOnWriteArrayList<>();
        volatile boolean failSends;
        volatile boolean refuseAuthorization;
        private volatile CountDownLatch gate = new CountDownLatch(0);
        private final AtomicBoolean blocking = new AtomicBoolean();

        void blockSends() {
            gate = new CountDownLatch(1);
            blocking.set(true);
        }

        void release() {
            gate.countDown();
            blocking.set(false);
        }

        @Override
        public void authorize(PhoneNumber recipient) {
            authorized.add(recipient);
            if (refuseAuthorization) {
                throw new OtpSendException();
            }
        }

        @Override
        public void sendLoginCode(PhoneNumber recipient, LoginCode code, Language language) {
            threads.add(Thread.currentThread().getName());
            try {
                gate.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            if (failSends) {
                throw new OtpSendException();
            }
            sent.add(recipient);
        }
    }
}
