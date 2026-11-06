package sn.fidju.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import sn.fidju.driver.ShiftCollections.CashCollection;

/**
 * Encaissements en espèces d'un service ({@link PaymentRules#cashCollection}, ADR 0012, L1-DRV-02), base du montant
 * attendu de la remise de caisse, sans base ni contexte Spring.
 */
class ShiftCashCollectionTests {

    @Test
    void aShiftWithoutPaymentHasNoCash() {
        assertThat(PaymentRules.cashCollection(List.of())).isEqualTo(CashCollection.NONE);
        assertThat(CashCollection.NONE).isEqualTo(new CashCollection(0, 0L, 0L));
    }

    @Test
    void eachCashRideCountsForItsAmountDue() {
        CashCollection cash = PaymentRules.cashCollection(List.of(
                cash(500, 500),
                // Prix annoncé 500, réduction 100 : 400 dus, 400 encaissés.
                cash(400, 400),
                cash(500, 500)));

        assertThat(cash.cashRideCount()).isEqualTo(3);
        assertThat(cash.expectedAmountXof()).isEqualTo(1_400L);
        assertThat(cash.declaredAmountXof()).isEqualTo(1_400L);
    }

    /** Écarts déclarés à l'encaissement : le montant attendu reste la somme des montants dus. */
    @Test
    void theDeclaredAmountKeepsTheDiscrepanciesDeclaredAtCollection() {
        CashCollection cash = PaymentRules.cashCollection(List.of(cash(450, 500), cash(600, 500), cash(0, 500)));

        assertThat(cash.cashRideCount()).isEqualTo(3);
        assertThat(cash.expectedAmountXof()).isEqualTo(1_500L);
        assertThat(cash.declaredAmountXof()).isEqualTo(1_050L);
    }

    /** Un paiement mobile, même réussi, n'est pas en espèces : rien à remettre. */
    @ParameterizedTest
    @EnumSource(value = PaymentMethod.class, names = {"WAVE", "ORANGE_MONEY"})
    void aMobilePaymentIsNotCash(PaymentMethod method) {
        CashCollection cash = PaymentRules.cashCollection(List.of(
                cash(500, 500), new ShiftPaymentLine(method, PaymentStatus.SUCCEEDED, 500, 500)));

        assertThat(cash).isEqualTo(new CashCollection(1, 500L, 500L));
    }

    /**
     * Une course terminée et non payée n'a aucun paiement réussi : un paiement en attente, échoué, annulé ou expiré
     * n'entre pas dans le montant attendu.
     */
    @ParameterizedTest
    @EnumSource(value = PaymentStatus.class, names = "SUCCEEDED", mode = EnumSource.Mode.EXCLUDE)
    void aPaymentThatDidNotSucceedIsNotCounted(PaymentStatus status) {
        CashCollection cash = PaymentRules.cashCollection(List.of(
                new ShiftPaymentLine(PaymentMethod.WAVE, status, 500, 500),
                new ShiftPaymentLine(PaymentMethod.CASH, status, 500, 500)));

        assertThat(cash).isEqualTo(CashCollection.NONE);
    }

    @Test
    void sumsNeverOverflowSilently() {
        assertThatThrownBy(() -> PaymentRules.cashCollection(List.of(
                        cash(1, Long.MAX_VALUE), cash(1, 1))))
                .isInstanceOf(ArithmeticException.class);
        assertThatThrownBy(() -> PaymentRules.cashCollection(List.of(
                        cash(Long.MAX_VALUE, 1), cash(1, 1))))
                .isInstanceOf(ArithmeticException.class);
    }

    @Test
    void aCollectionIsNeverNegative() {
        assertThatThrownBy(() -> new CashCollection(-1, 0L, 0L)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new CashCollection(0, -1L, 0L)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new CashCollection(0, 0L, -1L)).isInstanceOf(IllegalArgumentException.class);
    }

    private static ShiftPaymentLine cash(long amountXof, long amountDueXof) {
        return new ShiftPaymentLine(PaymentMethod.CASH, PaymentStatus.SUCCEEDED, amountXof, amountDueXof);
    }
}
