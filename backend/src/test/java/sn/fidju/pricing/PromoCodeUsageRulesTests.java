package sn.fidju.pricing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.time.Period;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import sn.fidju.shared.PhoneNumber;

/** Réduction, validité et causes de refus d'un code promotionnel à l'estimation (L1-PRC-02), sans base. */
class PromoCodeUsageRulesTests {

    private static final Instant NOW = Instant.parse("2027-01-15T12:00:00Z");
    private static final Instant FROM = Instant.parse("2027-01-01T00:00:00Z");
    private static final Instant UNTIL = Instant.parse("2027-02-01T00:00:00Z");
    private static final UUID PASSENGER = UUID.randomUUID();

    private final PromoCodeStore codes = mock(PromoCodeStore.class);
    private final PromoCodeRedemptionStore redemptions = mock(PromoCodeRedemptionStore.class);

    @ParameterizedTest(name = "{0} % de {1} XOF = {2} XOF")
    @CsvSource({
        "10, 500, 50", "33, 500, 165", "1, 199, 1", "1, 99, 0", "99, 500, 495", "99, 1, 0",
        "50, 9223372036854775807, 4611686018427387903"
    })
    void aPercentageIsRoundedDownToTheFranc(int percent, long price, long expected) {
        assertThat(PromoCodeRules.discountXof(percentage(percent), price)).isEqualTo(expected);
    }

    @ParameterizedTest(name = "{0} XOF sur {1} XOF = {2} XOF")
    @CsvSource({"100, 500, 100", "499, 500, 499", "500, 500, 499", "900, 500, 499", "100, 1, 0"})
    void aFixedAmountNeverMakesTheRideFree(long amount, long price, long expected) {
        long discount = PromoCodeRules.discountXof(fixed(amount), price);

        assertThat(discount).isEqualTo(expected);
        assertThat(price - discount).isPositive();
    }

    @ParameterizedTest(name = "{0} : {1}")
    @CsvSource({
        "2026-12-31T23:59:59.999Z, false",
        "2027-01-01T00:00:00Z, true",
        "2027-01-31T23:59:59.999Z, true",
        "2027-02-01T00:00:00Z, false"
    })
    void theStartIsIncludedAndTheEndIsExcluded(Instant now, boolean running) {
        assertThat(PromoCodeRules.isRunning(fixed(100), now)).isEqualTo(running);
    }

    @Test
    void anAcceptedCodeGivesItsDiscountWhateverItsCase() {
        PromoCode code = code(100L, null, UNTIL, 2, 1, 1, true);
        found(code);

        PromoCodeVerification.Applied applied = verification(true).verify("bienvenue", PASSENGER, null, 500, NOW);

        assertThat(applied.discountXof()).isEqualTo(100);
        assertThat(applied.promo()).isEqualTo(new StoredEstimate.Promo(code.id(), "BIENVENUE"));
    }

    @Test
    void anUnknownMalformedInactiveOrOutOfPeriodCodeIsInvalid() {
        when(codes.findByCode(any())).thenReturn(Optional.empty());
        assertRefused(verification(true), "INCONNU", PricingErrorCode.PROMO_CODE_INVALID);
        assertRefused(verification(true), "abc", PricingErrorCode.PROMO_CODE_INVALID);

        found(code(100L, null, UNTIL, null, null, 0, false));
        assertRefused(verification(true), "BIENVENUE", PricingErrorCode.PROMO_CODE_INVALID);

        found(code(100L, null, NOW, null, null, 0, true));
        assertRefused(verification(true), "BIENVENUE", PricingErrorCode.PROMO_CODE_INVALID);
    }

    @Test
    void everyCodeIsRefusedWhileTheEntryIsClosed() {
        found(fixed(100));

        assertRefused(verification(false), "BIENVENUE", PricingErrorCode.PROMO_CODE_INVALID);
    }

    @Test
    void anExhaustedCodeAndAPassengerAtHisLimitHaveTheirOwnRefusal() {
        found(code(100L, null, UNTIL, 2, null, 2, true));
        assertRefused(verification(true), "BIENVENUE", PricingErrorCode.PROMO_CODE_EXHAUSTED);

        PromoCode limited = code(100L, null, UNTIL, null, 1, 1, true);
        found(limited);
        when(redemptions.countApplied(limited.id(), PASSENGER, null)).thenReturn(1);
        assertRefused(verification(true), "BIENVENUE", PricingErrorCode.PROMO_CODE_PASSENGER_LIMIT_REACHED);
        // Un autre passager, ici le client d'un opérateur, garde son usage.
        assertThat(verification(true)
                        .verify("BIENVENUE", null, PhoneNumber.of("+221700000001"), 500, NOW)
                        .discountXof())
                .isEqualTo(100);
    }

    private void assertRefused(PromoCodeVerification verification, String value, PricingErrorCode expected) {
        assertThatThrownBy(() -> verification.verify(value, PASSENGER, null, 500, NOW))
                .isInstanceOfSatisfying(PricingException.class, e -> {
                    assertThat(e.code()).isEqualTo(expected);
                    assertThat(e.getMessage()).doesNotContain(value);
                });
    }

    private PromoCodeVerification verification(boolean enabled) {
        return new PromoCodeVerification(codes, redemptions, new PromoCodeProperties(enabled, Period.ofMonths(12), 3, Duration.ofMinutes(15)));
    }

    private void found(PromoCode code) {
        when(codes.findByCode("BIENVENUE")).thenReturn(Optional.of(new PromoCodeStore.Row(code, null)));
    }

    private static PromoCode fixed(long amount) {
        return code(amount, null, UNTIL, null, null, 0, true);
    }

    private static PromoCode percentage(int percent) {
        return code(null, percent, UNTIL, null, null, 0, true);
    }

    private static PromoCode code(
            Long amount, Integer percent, Instant until, Integer maxTotal, Integer maxEach, int used, boolean active) {
        return new PromoCode(
                UUID.randomUUID(),
                "BIENVENUE",
                null,
                amount != null ? PromoCodeRules.FIXED_AMOUNT : PromoCodeRules.PERCENTAGE,
                amount,
                percent,
                FROM,
                until,
                maxTotal,
                maxEach,
                used,
                active,
                null,
                FROM);
    }
}
