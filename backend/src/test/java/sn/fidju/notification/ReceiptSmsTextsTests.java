package sn.fidju.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import sn.fidju.payment.ReceiptQueries.SmsReceipt;

/**
 * Textes saisis du SMS de reçu (L1-PAY-04). <strong>Textes et montants fictifs</strong> : aucun texte n'est décidé.
 */
class ReceiptSmsTextsTests {

    private static final SmsReceipt CASH = new SmsReceipt("R-1", Instant.parse("2026-12-28T09:05:00Z"), 400L, "CASH");

    @Test
    void withoutTextEveryMethodIsClosed() {
        ReceiptSmsTexts texts = new ReceiptSmsTexts(new ReceiptSmsProperties("", null));

        assertThat(texts.isOpen("CASH")).isFalse();
        assertThat(texts.isOpen("WAVE")).isFalse();
        assertThat(texts.isOpen("ORANGE_MONEY")).isFalse();
        assertThat(texts.forReceipt(CASH)).isEmpty();
    }

    @Test
    void theTextOfTheMethodIsFilledInDakarTime() {
        ReceiptSmsTexts texts = new ReceiptSmsTexts(
                new ReceiptSmsProperties("Essai {receiptNumber} {date} {time} {amountXof}", null));

        assertThat(texts.isOpen("CASH")).isTrue();
        assertThat(texts.isOpen("WAVE")).isFalse();
        assertThat(texts.forReceipt(CASH)).contains("Essai R-1 28/12/2026 09:05 400");
    }

    @ParameterizedTest
    @ValueSource(strings = {"Essai payé", "Essai {inconnu}"})
    void aTextOutsideTheSmsAlphabetStopsTheStartup(String text) {
        assertThatThrownBy(() -> new ReceiptSmsTexts(new ReceiptSmsProperties(null, text)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("text-wave")
                .hasMessageNotContaining("Essai");
    }

    @Test
    void aTextTooLongOnceFilledStopsTheStartup() {
        String text = "x".repeat(130) + "{receiptNumber}";

        assertThatThrownBy(() -> new ReceiptSmsTexts(new ReceiptSmsProperties(text, null)))
                .isInstanceOf(IllegalStateException.class);
    }
}
