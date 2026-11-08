package sn.fidju.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * Paiements mobiles réussis d'un service ({@link PaymentRules#mobileMoneyCollected},
 * {@code ShiftSummary.mobileMoneyCollectedXof}), sans base ni contexte Spring.
 */
class ShiftMobileMoneyTests {

    @Test
    void aShiftWithoutPaymentHasNoMobileMoney() {
        assertThat(PaymentRules.mobileMoneyCollected(List.of())).isZero();
    }

    /** Les espèces n'en font pas partie : elles sont dans les espèces à remettre. */
    @Test
    void cashIsNotMobileMoney() {
        assertThat(PaymentRules.mobileMoneyCollected(List.of(
                        new ShiftPaymentLine(PaymentMethod.CASH, PaymentStatus.SUCCEEDED, 500, 500))))
                .isZero();
    }

    @Test
    void succeededMobilePaymentsAreAddedUp() {
        assertThat(PaymentRules.mobileMoneyCollected(List.of(
                        mobile(PaymentMethod.WAVE, PaymentStatus.SUCCEEDED, 500),
                        mobile(PaymentMethod.ORANGE_MONEY, PaymentStatus.SUCCEEDED, 400),
                        new ShiftPaymentLine(PaymentMethod.CASH, PaymentStatus.SUCCEEDED, 300, 300))))
                .isEqualTo(900L);
    }

    @ParameterizedTest
    @EnumSource(value = PaymentStatus.class, names = "SUCCEEDED", mode = EnumSource.Mode.EXCLUDE)
    void aMobilePaymentThatDidNotSucceedIsNotCounted(PaymentStatus status) {
        assertThat(PaymentRules.mobileMoneyCollected(List.of(mobile(PaymentMethod.WAVE, status, 500)))).isZero();
    }

    @Test
    void theSumNeverOverflowsSilently() {
        assertThatThrownBy(() -> PaymentRules.mobileMoneyCollected(List.of(
                        mobile(PaymentMethod.WAVE, PaymentStatus.SUCCEEDED, Long.MAX_VALUE),
                        mobile(PaymentMethod.WAVE, PaymentStatus.SUCCEEDED, 1))))
                .isInstanceOf(ArithmeticException.class);
    }

    private static ShiftPaymentLine mobile(PaymentMethod method, PaymentStatus status, long amountXof) {
        return new ShiftPaymentLine(method, status, amountXof, amountXof);
    }
}
