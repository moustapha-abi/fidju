package sn.fidju.account;

import java.time.Instant;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/** Horloge réglable et faux fournisseur SMS qui garde les codes, prioritaires sur ceux du cœur. */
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
    CapturingSmsGateway capturingSmsGateway() {
        return new CapturingSmsGateway();
    }
}
