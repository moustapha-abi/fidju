package sn.fidju.account;

import java.time.Duration;
import java.time.Instant;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/**
 * Horloge réglable et faux fournisseur SMS qui garde les codes, prioritaires sur ceux du cœur. Le double attend la fin
 * des envois asynchrones avant chaque lecture ({@link CapturingOtpSender}).
 */
@TestConfiguration(proxyBeanMethods = false)
class OtpTestConfiguration {

    static final Instant START = Instant.parse("2026-10-30T09:00:00.123Z");

    @Bean
    @Primary
    MutableClock otpTestClock() {
        return new MutableClock(START);
    }

    @Bean
    @Primary
    CapturingOtpSender capturingOtpSender(ObjectProvider<OtpSendDispatcher> dispatcher) {
        CapturingOtpSender sender = new CapturingOtpSender();
        // L'envoi est asynchrone : les lectures du double attendent que l'exécuteur d'envoi soit au repos. Le répartiteur
        // est résolu à l'appel (il dépend lui-même de ce double).
        sender.settleWith(() -> {
            try {
                if (!dispatcher.getObject().awaitIdle(Duration.ofSeconds(30))) {
                    throw new IllegalStateException("L'exécuteur d'envoi des codes n'est pas revenu au repos en 30 s.");
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        return sender;
    }
}
