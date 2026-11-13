package sn.fidju.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import sn.fidju.shared.PhoneNumber;

/**
 * Politique d'envoi des SMS réels (ADR 0062, décision 4) : refus par défaut, liste fermée, plafond quotidien en
 * {@code Africa/Dakar}, journal sans numéro en clair. Sans contexte Spring.
 */
@ExtendWith(OutputCaptureExtension.class)
class RestrictedSmsSendPolicyTests {

    private static final String LISTED = "+221700000001";
    private static final String OTHER_LISTED = "+221700000002";
    private static final String UNLISTED = "+221700000099";
    private static final String LIST = LISTED + "," + OTHER_LISTED;

    private static final Instant NOON = Instant.parse("2026-11-13T12:00:00Z");

    private final TestClock clock = new TestClock(NOON);

    private RestrictedSmsSendPolicy policy(String allowedNumbers, Integer dailyCap) {
        return new RestrictedSmsSendPolicy(new SmsProperties(allowedNumbers, dailyCap), clock);
    }

    private static PhoneNumber phone(String value) {
        return PhoneNumber.of(value);
    }

    @Test
    void emptyListRefusesEverything(CapturedOutput output) {
        RestrictedSmsSendPolicy policy = policy("", 5);

        assertThatThrownBy(() -> policy.authorize(phone(LISTED)))
                .isInstanceOf(SmsDeliveryException.class)
                .hasMessage(SmsDeliveryException.MESSAGE);
        assertThat(output.getAll()).contains("configuration absente");
    }

    @Test
    void absentListRefusesEverything() {
        assertThatThrownBy(() -> policy(null, 5).authorize(phone(LISTED))).isInstanceOf(SmsDeliveryException.class);
        assertThatThrownBy(() -> policy("  ", 5).authorize(phone(LISTED))).isInstanceOf(SmsDeliveryException.class);
    }

    @Test
    void absentCapRefusesEverythingEvenForAListedNumber() {
        assertThatThrownBy(() -> policy(LIST, null).authorize(phone(LISTED))).isInstanceOf(SmsDeliveryException.class);
    }

    @Test
    void unlistedNumberIsRefusedWithTheSameExceptionAsAProviderFailure(CapturedOutput output) {
        RestrictedSmsSendPolicy policy = policy(LIST, 5);

        assertThatThrownBy(() -> policy.authorize(phone(UNLISTED)))
                .isInstanceOf(SmsDeliveryException.class)
                .hasMessage(SmsDeliveryException.MESSAGE)
                .hasNoCause();
        // Même type, même message qu'une panne du fournisseur : la réponse ne révèle pas la liste.
        assertThat(new SmsDeliveryException(new IllegalStateException("panne")).getMessage())
                .isEqualTo(SmsDeliveryException.MESSAGE);
        assertThat(output.getAll())
                .contains("numéro hors liste")
                .contains("99")
                .doesNotContain(UNLISTED)
                .doesNotContain("+2217000000")
                .doesNotContain("700000099");
    }

    @Test
    void listedNumberUnderTheCapIsAuthorized() {
        RestrictedSmsSendPolicy policy = policy(LIST, 2);

        assertThatCode(() -> policy.authorize(phone(LISTED))).doesNotThrowAnyException();
        assertThatCode(() -> policy.authorize(phone(OTHER_LISTED))).doesNotThrowAnyException();
    }

    @Test
    void capReachedRefusesFurtherSendsAndUnlistedRefusalsDoNotCount(CapturedOutput output) {
        RestrictedSmsSendPolicy policy = policy(LIST, 2);

        assertThatThrownBy(() -> policy.authorize(phone(UNLISTED))).isInstanceOf(SmsDeliveryException.class);
        policy.authorize(phone(LISTED));
        policy.authorize(phone(LISTED));

        assertThatThrownBy(() -> policy.authorize(phone(LISTED)))
                .isInstanceOf(SmsDeliveryException.class)
                .hasMessage(SmsDeliveryException.MESSAGE);
        assertThat(output.getAll()).contains("plafond quotidien atteint").doesNotContain(LISTED);
    }

    @Test
    void counterResetsAtMidnightInDakar() {
        RestrictedSmsSendPolicy policy = policy(LIST, 1);
        clock.set(Instant.parse("2026-11-13T23:59:59Z"));
        policy.authorize(phone(LISTED));
        assertThatThrownBy(() -> policy.authorize(phone(LISTED))).isInstanceOf(SmsDeliveryException.class);

        // Africa/Dakar est à UTC+0 toute l'année : minuit à Dakar est minuit UTC.
        clock.set(Instant.parse("2026-11-14T00:00:00Z"));
        assertThatCode(() -> policy.authorize(phone(LISTED))).doesNotThrowAnyException();
        assertThatThrownBy(() -> policy.authorize(phone(LISTED))).isInstanceOf(SmsDeliveryException.class);
    }

    @Test
    void malformedListEntryStopsStartupWithoutRevealingTheValue() {
        assertThatThrownBy(() -> policy(LISTED + ",0612345678", 5))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("entrée n° 2")
                .hasMessageNotContaining("0612345678")
                .hasMessageNotContaining(LISTED);
    }

    @Test
    void capBelowOneStopsStartup() {
        assertThatThrownBy(() -> new SmsProperties(LIST, 0)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void listToleratesSpacesAndATrailingComma() {
        RestrictedSmsSendPolicy policy = policy(" " + LISTED + " , " + OTHER_LISTED + ",", 5);

        assertThatCode(() -> policy.authorize(phone(OTHER_LISTED))).doesNotThrowAnyException();
    }

    @Test
    void unrestrictedPolicyOfTheFakeProviderRefusesNothing() {
        assertThatCode(() -> new UnrestrictedSmsSendPolicy().authorize(phone(UNLISTED))).doesNotThrowAnyException();
    }

    /** Horloge de test, en UTC, réglée à la main. */
    private static final class TestClock extends Clock {

        private final AtomicReference<Instant> now;

        TestClock(Instant start) {
            now = new AtomicReference<>(start);
        }

        void set(Instant instant) {
            now.set(instant);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now.get();
        }
    }
}
