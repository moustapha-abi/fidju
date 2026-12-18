package sn.fidju.shared;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

/**
 * Numéro de téléphone du contrat, masquage et langue. Numéros fictifs : {@code +22177000xxxx}, et pour un numéro
 * étranger {@code +33000000000}, qu'aucun plan de numérotation n'attribue (aucun numéro français ne commence par 0
 * après l'indicatif).
 */
class PhoneNumberTests {

    @Test
    void acceptsTheContractFormat() {
        PhoneNumber phone = PhoneNumber.of("+221770000101");

        assertThat(phone.value()).isEqualTo("+221770000101");
        assertThat(phone).isEqualTo(PhoneNumber.of("+221770000101")).isNotEqualTo(PhoneNumber.of("+221770000102"));
        assertThat(phone.hashCode()).isEqualTo(PhoneNumber.of("+221770000101").hashCode());
    }

    @Test
    void refusesAnythingElseWithoutEchoingTheValue() {
        for (String value : new String[] {null, "", "770000101", "+33000000000", "+22177000010", "+2217700001011",
            "+221 770000101", "+221-770000101", "00221770000101", "+221770000101\n", "+22177000010a"}) {
            assertThat(PhoneNumber.isValid(value)).as("%s", value).isFalse();
            assertThatThrownBy(() -> PhoneNumber.of(value))
                    .isInstanceOf(IllegalArgumentException.class)
                    .satisfies(e -> {
                        if (value != null && !value.isEmpty()) {
                            assertThat(e.getMessage()).doesNotContain(value);
                        }
                    });
        }
    }

    @Test
    void maskKeepsOnlyCountryCodeAndLastTwoDigits() {
        for (String operatorDigits : new String[] {"70", "75", "76", "77", "78", "33"}) {
            PhoneNumber phone = PhoneNumber.of("+221" + operatorDigits + "0004567");

            assertThat(phone.masked()).isEqualTo("+221*******67");
            assertThat(phone.toString()).isEqualTo("+221*******67").doesNotContain("00045").doesNotContain("+221" + operatorDigits);
            assertThat("" + phone).doesNotContain(operatorDigits + "000");
        }
    }

    @Test
    void escalationAuditFormKeepsTheContractShapeWithOperatorPrefix() {
        PhoneNumber phone = PhoneNumber.of("+221770004567");

        assertThat(phone.escalationAuditMasked()).isEqualTo("+22177*****67");
        assertThat(phone.masked()).isNotEqualTo(phone.escalationAuditMasked());
    }

    @Test
    void languageCodesAreThoseOfTheContract() {
        assertThat(Language.FR.code()).isEqualTo("fr");
        assertThat(Language.WO.code()).isEqualTo("wo");
        assertThat(Language.fromCode("wo")).isEqualTo(Language.WO);
        assertThatThrownBy(() -> Language.fromCode("en")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Language.fromCode(null)).isInstanceOf(IllegalArgumentException.class);
    }
}
