package sn.fidju.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Alphabet des SMS (ADR 0062, décision 2) : GSM de base, sans lettre accentuée, 160 caractères au plus. */
class SmsAlphabetTests {

    @Test
    void acceptsPlainTextDigitsAndPunctuation() {
        String text = "Votre code FIDJU : 123456. Ne le donnez a personne. (a+b)=c; 50% @fidju_sn $ #1 <ok> a/b - c? !\n\r";

        assertThat(SmsAlphabet.isSendable(text)).isTrue();
        SmsAlphabet.requireSendable(text);
    }

    /** Lettres accentuées qui font pourtant partie de l'alphabet GSM de base : refusées quand même (« sans accent »). */
    @ParameterizedTest
    @ValueSource(strings = {"é", "è", "à", "ù", "ì", "ò", "É", "Ç"})
    void rejectsAccentedLettersEvenWhenTheyAreInTheBasicGsmAlphabet(String letter) {
        String text = "Votre code " + letter + " 123456";

        assertThat(SmsAlphabet.isSendable(text)).isFalse();
        assertThatThrownBy(() -> SmsAlphabet.requireSendable(text))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("position 11")
                .hasMessageNotContaining("123456");
    }

    /** Autres lettres de l'alphabet GSM de base portant un signe ou une variante : refusées aussi. */
    @ParameterizedTest
    @ValueSource(strings = {"ä", "ö", "ñ", "ü", "Ä", "Ö", "Ñ", "Ü", "å", "Å", "ø", "Ø", "æ", "Æ", "ß"})
    void rejectsOtherAccentedOrVariantLetters(String letter) {
        assertThat(SmsAlphabet.isSendable("Code " + letter)).isFalse();
    }

    /** Caractères de l'extension GSM (comptent double) : refusés. */
    @ParameterizedTest
    @ValueSource(strings = {"[", "]", "{", "}", "\\", "^", "~", "|", "€"})
    void rejectsExtensionCharacters(String character) {
        assertThat(SmsAlphabet.isSendable("Code " + character)).isFalse();
    }

    /** Caractères hors GSM : Unicode, guillemets typographiques, accent grave isolé, emoji, espace insécable. */
    @ParameterizedTest
    @ValueSource(strings = {"œ", "«", "»", "’", "–", "`", " ", "\t", "😀"})
    void rejectsCharactersOutsideTheGsmAlphabet(String character) {
        assertThat(SmsAlphabet.isSendable("Code " + character)).isFalse();
    }

    @Test
    void acceptsExactlyOneHundredSixtyCharacters() {
        String text = "a".repeat(SmsAlphabet.MAX_LENGTH);

        assertThat(SmsAlphabet.isSendable(text)).isTrue();
    }

    @Test
    void rejectsMoreThanOneHundredSixtyCharacters() {
        String text = "a".repeat(SmsAlphabet.MAX_LENGTH + 1);

        assertThat(SmsAlphabet.isSendable(text)).isFalse();
        assertThatThrownBy(() -> SmsAlphabet.requireSendable(text))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("161");
    }

    @Test
    void rejectsEmptyAndNullTexts() {
        assertThat(SmsAlphabet.isSendable("")).isFalse();
        assertThatThrownBy(() -> SmsAlphabet.isSendable(null)).isInstanceOf(NullPointerException.class);
    }
}
