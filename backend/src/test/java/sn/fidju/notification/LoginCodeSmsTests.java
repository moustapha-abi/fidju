package sn.fidju.notification;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import sn.fidju.account.LoginCode;

/** Texte du SMS du code de connexion : alphabet GSM de base sans accent, 160 caractères, sans préfixe. */
class LoginCodeSmsTests {

    @Test
    void templateRespectsTheSmsAlphabetWithTheLongestCode() {
        // Le gabarit est vérifié avec le code le plus long admis par LoginCode (8 chiffres).
        String text = LoginCodeSms.text(new LoginCode("12345678"));

        SmsAlphabet.requireSendable(text);
        assertThat(text).hasSizeLessThanOrEqualTo(SmsAlphabet.MAX_LENGTH);
    }

    @ParameterizedTest
    @ValueSource(strings = {"1234", "123456", "12345678"})
    void textIsSendableForEveryCodeLength(String digits) {
        assertThat(SmsAlphabet.isSendable(LoginCodeSms.text(new LoginCode(digits)))).isTrue();
    }

    @Test
    void textIsTheExpectedFrenchSentenceWithoutPrefixOrAccent() {
        String text = LoginCodeSms.text(new LoginCode("123456"));

        assertThat(text).isEqualTo("Votre code FIDJU : 123456. Ne le donnez a personne.");
        // L'expéditeur « Fidju » identifie le service : pas de préfixe « FIDJU : » en tête (ADR 0061, décision 2).
        assertThat(text).doesNotStartWith("FIDJU :");
        assertThat(LoginCodeSms.TEMPLATE).matches("[\\x20-\\x7E]+");
    }
}
