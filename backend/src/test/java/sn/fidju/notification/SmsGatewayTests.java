package sn.fidju.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import sn.fidju.account.LoginCode;
import sn.fidju.shared.Language;
import sn.fidju.shared.PhoneNumber;

/** Code transporté et faux fournisseur SMS : jamais le code, numéro masqué seulement ; sans contexte Spring. */
@ExtendWith(OutputCaptureExtension.class)
class SmsGatewayTests {

    @Test
    void loginCodeNeverShowsItsDigits() {
        LoginCode code = new LoginCode("90817263");

        assertThat(code.digits()).isEqualTo("90817263");
        assertThat(code.toString()).doesNotContain("90817263").isEqualTo("LoginCode[masqué]");
    }

    @Test
    void loginCodeFollowsTheContractPattern() {
        for (String digits : new String[] {"", "123", "123456789", "12a4", " 1234"}) {
            assertThatThrownBy(() -> new LoginCode(digits))
                    .isInstanceOf(IllegalArgumentException.class)
                    .satisfies(e -> {
                        if (!digits.isBlank()) {
                            assertThat(e.getMessage()).doesNotContain(digits);
                        }
                    });
        }
        assertThatThrownBy(() -> new LoginCode(null)).isInstanceOf(NullPointerException.class);
        assertThat(new LoginCode("0000").digits()).isEqualTo("0000");
    }

    @Test
    void fakeGatewaySendsNothingAndLogsOnlyTheMaskedNumber(CapturedOutput output) {
        new FakeSmsGateway()
                .sendLoginCode(PhoneNumber.of("+221770000301"), new LoginCode("90817263"), Language.WO);
        new FakeSmsGateway().sendLoginCode(PhoneNumber.of("+221770000301"), new LoginCode("53142768"), null);
        new FakeSmsGateway().sendReceipt(PhoneNumber.of("+221770000301"), "Texte fictif");

        assertThat(output.getAll())
                .contains("+221*******01")
                .doesNotContain("+22177")
                .doesNotContain("770000")
                .contains("langue wo")
                .contains("langue non précisée")
                .doesNotContain("90817263")
                .doesNotContain("53142768")
                .doesNotContain("+221770000301");
    }
}
