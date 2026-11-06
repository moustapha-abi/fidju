package sn.fidju.driver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import sn.fidju.driver.CashHandoverViews.CashHandoverPayment;
import sn.fidju.driver.ShiftCollections.CashPaymentLine;
import sn.fidju.driver.ShiftCollections.CashPaymentPosition;

/**
 * Encaissements en espèces d'une remise de caisse (L1-DRV-02, partie 4a) sans base ni contexte Spring : vue
 * {@code CashHandoverPayment} du contrat, écart calculé, masquage du motif et curseur de la liste.
 */
class CashHandoverPaymentRulesTests {

    private static final UUID PAYMENT = UUID.randomUUID();
    private static final UUID RIDE = UUID.randomUUID();
    private static final Instant COLLECTED_AT = Instant.parse("2026-11-05T17:12:30.456Z");
    private static final String REASON = "Motif fictif 7Q";

    @Test
    void theViewFollowsTheContractSchemaWithTheComputedDiscrepancy() {
        CashPaymentLine line = new CashPaymentLine(PAYMENT, RIDE, COLLECTED_AT, 500L, 450L, REASON);

        assertThat(CashHandoverPayment.of(line))
                .isEqualTo(new CashHandoverPayment(PAYMENT, RIDE, COLLECTED_AT, 500L, 450L, -50L, REASON));
        assertThat(CashHandoverPayment.of(new CashPaymentLine(PAYMENT, RIDE, COLLECTED_AT, 400L, 450L, REASON))
                        .discrepancyXof())
                .isEqualTo(50L);
        CashHandoverPayment exact =
                CashHandoverPayment.of(new CashPaymentLine(PAYMENT, RIDE, COLLECTED_AT, 400L, 400L, null));
        assertThat(exact.discrepancyXof()).isZero();
        assertThat(exact.discrepancyReason()).isNull();
    }

    @Test
    void aLineRefusesNegativeAmountsAndMissingIdentifiers() {
        assertThatThrownBy(() -> new CashPaymentLine(PAYMENT, RIDE, COLLECTED_AT, -1L, 0L, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new CashPaymentLine(PAYMENT, RIDE, COLLECTED_AT, 0L, -1L, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new CashPaymentLine(null, RIDE, COLLECTED_AT, 0L, 0L, null))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new CashPaymentLine(PAYMENT, null, COLLECTED_AT, 0L, 0L, null))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new CashPaymentLine(PAYMENT, RIDE, null, 0L, 0L, null))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    void toStringNeverShowsTheDiscrepancyReason() {
        CashPaymentLine line = new CashPaymentLine(PAYMENT, RIDE, COLLECTED_AT, 500L, 450L, REASON);

        assertThat(line.toString()).doesNotContain(REASON).contains(PAYMENT.toString()).contains("masqué");
        assertThat(CashHandoverPayment.of(line).toString())
                .doesNotContain(REASON)
                .contains(PAYMENT.toString())
                .contains("masqué");
    }

    // ---------------------------------------------------------------- curseur

    @Test
    void theCursorRoundTrips() {
        CashPaymentPosition position = new CashPaymentPosition(COLLECTED_AT, PAYMENT);

        assertThat(CashHandoverPaymentCursor.read(CashHandoverPaymentCursor.of(position))).isEqualTo(position);
        assertThat(new CashPaymentLine(PAYMENT, RIDE, COLLECTED_AT, 0L, 0L, null).position()).isEqualTo(position);
        assertThat(CashHandoverPaymentCursor.read(null)).isNull();
        assertThat(CashHandoverPaymentCursor.read("")).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"pas un curseur !", "aDE6", "cA"})
    void anUnreadableCursorIsRefused(String cursor) {
        assertRefusedCursor(cursor);
    }

    @Test
    void aCursorOfAnotherListOrTooLongIsRefused() {
        assertRefusedCursor(CashHandoverCursor.of(COLLECTED_AT, UUID.randomUUID()));
        assertRefusedCursor(ShiftCursor.of(COLLECTED_AT, UUID.randomUUID()));
        assertRefusedCursor(encode("p1:" + UUID.randomUUID() + ":pas-une-date"));
        assertRefusedCursor(encode("p1:" + UUID.randomUUID().toString().toUpperCase() + ":" + COLLECTED_AT));
        assertRefusedCursor("a".repeat(ShiftCursor.MAX_LENGTH + 1));
    }

    private static void assertRefusedCursor(String cursor) {
        assertThatThrownBy(() -> CashHandoverPaymentCursor.read(cursor))
                .isInstanceOfSatisfying(DriverException.class, e -> {
                    assertThat(e.code()).isEqualTo(DriverErrorCode.VALIDATION_ERROR);
                    assertThat(e.field()).isEqualTo("cursor");
                });
    }

    private static String encode(String raw) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }
}
