package sn.fidju.notification;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.EnumSet;
import java.util.Properties;
import java.util.Set;
import org.junit.jupiter.api.Test;
import sn.fidju.ride.RideStatus;

/**
 * Gabarits des SMS de secours (L1-NOT-01, partie 3 ; ADR 0062, décision 2) : deux étapes, français, sans lettre accentuée
 * ni caractère hors de l'alphabet GSM de base (contrôle de {@link SmsAlphabet}), 160 caractères au plus, aucune donnée
 * personnelle, pas de préfixe « FIDJU : » (expéditeur « Fidju »).
 */
class RideStepSmsTextsTests {

    private final RideStepSmsTexts texts = new RideStepSmsTexts();

    private static Properties fileContent() throws Exception {
        Properties properties = new Properties();
        try (InputStream stream = RideStepSmsTexts.class.getResourceAsStream(RideStepSmsTexts.RESOURCE);
                InputStreamReader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
            properties.load(reader);
        }
        return properties;
    }

    @Test
    void onlyAcceptedAndOnPlaceHaveASmsAndEveryOtherStatusHasNone() {
        Set<RideStatus> withSms = EnumSet.of(RideStatus.ACCEPTEE, RideStatus.SUR_PLACE);
        for (RideStatus status : RideStatus.values()) {
            assertThat(texts.forStatus(status).isPresent()).as(status.name()).isEqualTo(withSms.contains(status));
            assertThat(RideStepSmsTexts.sendsSms(status)).as(status.name()).isEqualTo(withSms.contains(status));
        }
    }

    @Test
    void theFileHoldsExactlyTheTwoRideTemplatesAndTheTwoEscalationTemplates() throws Exception {
        assertThat(fileContent().stringPropertyNames())
                .containsExactlyInAnyOrder("ride.ACCEPTEE", "ride.SUR_PLACE", "safety.escalation", "safety.escalation.fleet");
    }

    @Test
    void everyTemplateOfTheFileFollowsTheSmsAlphabetWithoutAccentAndFitsOneSms() throws Exception {
        Properties file = fileContent();
        for (String key : file.stringPropertyNames()) {
            // Le gabarit avec numéro de flotte garde son emplacement ; il est contrôlé avec un numéro d'un caractère.
            String text = file.getProperty(key).replace(RideStepSmsTexts.FLEET_NUMBER_PLACEHOLDER, "7");
            assertThat(SmsAlphabet.isSendable(text)).as(key).isTrue();
            assertThat(text.length()).as(key).isLessThanOrEqualTo(160);
            assertThat(text.chars()).as(key).allMatch(c -> c < 128);
        }
    }

    @Test
    void theCheckFailsOnAnyAccentedLetterAndAnyCharacterOutsideTheAlphabet() {
        for (String forbidden : new String[] {"é", "è", "à", "ù", "ì", "ò", "É", "Ç", "ê", "€", "[", "|", "~", "’"}) {
            String text = texts.forStatus(RideStatus.ACCEPTEE).orElseThrow() + forbidden;
            assertThat(SmsAlphabet.isSendable(text)).as("U+%04X", (int) forbidden.charAt(0)).isFalse();
        }
        assertThat(SmsAlphabet.isSendable("x".repeat(161))).isFalse();
    }

    @Test
    void theTemplatesAreTheProposedOnesWithoutPrefixAndWithoutPersonalData() {
        assertThat(texts.forStatus(RideStatus.ACCEPTEE).orElseThrow())
                .isEqualTo("Course acceptee. Votre chauffeur est en route.");
        assertThat(texts.forStatus(RideStatus.SUR_PLACE).orElseThrow())
                .isEqualTo("Votre tricycle est sur place. Rejoignez-le au point de prise en charge.");
        for (RideStatus status : EnumSet.of(RideStatus.ACCEPTEE, RideStatus.SUR_PLACE)) {
            String text = texts.forStatus(status).orElseThrow();
            assertThat(text).doesNotContainIgnoringCase("fidju").doesNotContainPattern("[0-9{}%$]");
        }
    }

    // ---------------------------------------------------------------- SMS d'escalade et numéro de flotte

    private static final String ESCALATION_WITHOUT_FLEET =
            "Alerte de securite non prise en charge au back-office. Une personne a declenche l'alerte pendant une course."
                    + " Ouvrez le back-office tout de suite.";

    @Test
    void theEscalationTextWithoutFleetNumberIsTheOriginalOne() {
        assertThat(texts.safetyEscalation()).isEqualTo(ESCALATION_WITHOUT_FLEET);
        assertThat(texts.safetyEscalation(null)).isEqualTo(ESCALATION_WITHOUT_FLEET);
        assertThat(texts.safetyEscalation("")).isEqualTo(ESCALATION_WITHOUT_FLEET);
        assertThat(texts.safetyEscalation("   ")).isEqualTo(ESCALATION_WITHOUT_FLEET);
    }

    @Test
    void theEscalationTextCarriesTheFleetNumberOfTheTricycle() {
        String text = texts.safetyEscalation("07");

        assertThat(text)
                .isEqualTo("Alerte de securite non prise en charge au back-office. Une personne a declenche l'alerte"
                        + " pendant une course, tricycle 07. Ouvrez le back-office tout de suite.");
        assertThat(text.length()).isEqualTo(158);
        assertThat(SmsAlphabet.isSendable(text)).isTrue();
        assertThat(texts.safetyEscalationCarries("07")).isTrue();
    }

    @Test
    void theFleetNumberIsStrippedOfSurroundingSpaces() {
        assertThat(texts.safetyEscalation("  07 ")).contains("tricycle 07.");
    }

    @Test
    void aFleetNumberOfFourCharactersStillFitsInOneSmsButFiveDoNot() {
        String four = texts.safetyEscalation("A-12");
        assertThat(four).contains("tricycle A-12.");
        assertThat(four.length()).isEqualTo(160);
        assertThat(SmsAlphabet.isSendable(four)).isTrue();

        // Cinq caractères : 161 caractères, refusés par SmsAlphabet ; le texte part sans numéro.
        assertThat(texts.safetyEscalation("A-123")).isEqualTo(ESCALATION_WITHOUT_FLEET);
        assertThat(texts.safetyEscalation("0123456789")).isEqualTo(ESCALATION_WITHOUT_FLEET);
        assertThat(texts.safetyEscalationCarries("0123456789")).isFalse();
        assertThat(SmsAlphabet.isSendable(
                        "Alerte de securite non prise en charge au back-office. Une personne a declenche l'alerte"
                                + " pendant une course, tricycle 0123456789. Ouvrez le back-office tout de suite."))
                .isFalse();
    }

    @Test
    void aFleetNumberOutsideTheSmsAlphabetIsNeverWrittenInTheText() {
        for (String number : new String[] {"N\u00b07", "\u00e9t\u00e9", "7\u20ac", "[7]", "a|b", "1\n2", "\u0661"}) {
            assertThat(texts.safetyEscalation(number)).as(number).isEqualTo(ESCALATION_WITHOUT_FLEET);
            assertThat(texts.safetyEscalationCarries(number)).as(number).isFalse();
        }
    }

    @Test
    void theEscalationTextNeverHoldsAnAccentOrAnythingButTheFleetNumber() {
        for (String text : new String[] {texts.safetyEscalation(), texts.safetyEscalation("07"), texts.safetyEscalation("A-12")}) {
            assertThat(text.chars()).allMatch(c -> c < 128);
            assertThat(SmsAlphabet.isSendable(text)).isTrue();
            assertThat(text).doesNotContain("{", "}", "+221");
        }
        assertThat(texts.safetyEscalation("07").replace("07", ""))
                .isEqualTo(texts.safetyEscalation("A-12").replace("A-12", ""));
    }
}
