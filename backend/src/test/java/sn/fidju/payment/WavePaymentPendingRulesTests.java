package sn.fidju.payment;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * Paiement Wave « en attente » pour le refus de fermeture du service ({@link PaymentRules#isWavePaymentPending},
 * ADR 0061 décision 6, questions 45 et 58 de {@code docs/api/README.md}, contrat 3.8.1), sans base ni contexte Spring.
 * La règle ne reçoit que des courses {@code TERMINEE} au mode prévu {@code WAVE} sans paiement réussi.
 */
class WavePaymentPendingRulesTests {

    private static final Instant NOW = Instant.parse("2026-12-10T10:00:00Z");
    private static final Instant FUTURE = NOW.plusSeconds(120);

    @Test
    void anUnexpiredDeadlineWithNoMobilePaymentLaunchedIsPending() {
        assertThat(PaymentRules.isWavePaymentPending(FUTURE, NOW, null, null)).isTrue();
    }

    @Test
    void anUnexpiredDeadlineWithALastWavePaymentPendingIsPending() {
        assertThat(PaymentRules.isWavePaymentPending(FUTURE, NOW, PaymentMethod.WAVE, PaymentStatus.PENDING))
                .isTrue();
    }

    /** Question 58, réponse A du 10 décembre 2026 : sans échéance, pas d'attente, quel que soit le paiement. */
    @Test
    void aRideWithoutDeadlineIsNeverPending() {
        assertThat(PaymentRules.isWavePaymentPending(null, NOW, null, null)).isFalse();
        assertThat(PaymentRules.isWavePaymentPending(null, NOW, PaymentMethod.WAVE, PaymentStatus.PENDING))
                .isFalse();
    }

    @Test
    void anExpiredDeadlineIsNotPending() {
        assertThat(PaymentRules.isWavePaymentPending(NOW.minusSeconds(1), NOW, null, null)).isFalse();
        assertThat(PaymentRules.isWavePaymentPending(
                        NOW.minusSeconds(1), NOW, PaymentMethod.WAVE, PaymentStatus.PENDING))
                .isFalse();
    }

    /** L'heure du serveur doit être antérieure à l'échéance : à l'échéance même, l'attente est finie. */
    @Test
    void theDeadlineInstantItselfEndsTheWait() {
        assertThat(PaymentRules.isWavePaymentPending(NOW, NOW, null, null)).isFalse();
        assertThat(PaymentRules.isWavePaymentPending(NOW.plusMillis(1), NOW, null, null)).isTrue();
    }

    /** Question 45 : refusé, abandonné ou session expirée valent « plus en attente » même avant l'échéance. */
    @ParameterizedTest
    @EnumSource(value = PaymentStatus.class, names = {"FAILED", "CANCELLED", "EXPIRED", "SUCCEEDED"})
    void aLastWavePaymentThatIsNotPendingIsNotPending(PaymentStatus status) {
        assertThat(PaymentRules.isWavePaymentPending(FUTURE, NOW, PaymentMethod.WAVE, status)).isFalse();
    }

    /** Contrat 3.8.1 : un dernier paiement Orange Money ne bloque pas la fermeture, quel que soit son statut. */
    @ParameterizedTest
    @EnumSource(PaymentStatus.class)
    void aLastOrangeMoneyPaymentIsOutsideTheRule(PaymentStatus status) {
        assertThat(PaymentRules.isWavePaymentPending(FUTURE, NOW, PaymentMethod.ORANGE_MONEY, status)).isFalse();
    }
}
