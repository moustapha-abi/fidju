package sn.fidju.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import sn.fidju.account.OtpRequestController.OtpRequestBody;
import sn.fidju.shared.Language;
import sn.fidju.shared.PhoneNumber;

/** Corps et appelant d'idempotence de {@code requestOtp}, sans contexte Spring. */
class OtpRequestControllerTests {

    private static final String PHONE = "+221770000501";

    @Test
    void theCallerOfAnIdempotencyKeyIsDerivedFromThePhoneNumber() {
        assertThat(OtpRequestController.callerOf(PhoneNumber.of(PHONE)))
                .isEqualTo(OtpRequestController.callerOf(PhoneNumber.of(PHONE)))
                .isNotEqualTo(OtpRequestController.callerOf(PhoneNumber.of("+221770000502")));
    }

    @Test
    void aValidBodyGivesTheNumberAndTheLanguage() {
        OtpRequestBody body = new OtpRequestBody(PHONE, "wo");

        assertThat(body.phone().value()).isEqualTo(PHONE);
        assertThat(body.parsedLanguage()).isEqualTo(Language.WO);
        assertThat(new OtpRequestBody(PHONE, null).parsedLanguage()).isNull();
    }

    @Test
    void anInvalidNumberIsRefusedWithoutRepeatingIt() {
        for (String invalid : new String[] {null, "", "770000501", "+22177000050", "+2217700005011", "+33612345678"}) {
            assertThatThrownBy(() -> new OtpRequestBody(invalid, null).phone())
                    .isInstanceOfSatisfying(OtpException.class, e -> {
                        assertThat(e.code()).isEqualTo(OtpErrorCode.VALIDATION_ERROR);
                        assertThat(e.field()).isEqualTo("phoneNumber");
                        assertThat(e.getMessage()).doesNotContain("7700005");
                    });
        }
    }

    @Test
    void anUnknownLanguageIsRefused() {
        assertThatThrownBy(() -> new OtpRequestBody(PHONE, "en").parsedLanguage())
                .isInstanceOfSatisfying(OtpException.class, e -> {
                    assertThat(e.code()).isEqualTo(OtpErrorCode.VALIDATION_ERROR);
                    assertThat(e.field()).isEqualTo("language");
                });
    }

    @Test
    void theBodyNeverShowsTheNumberInItsStringForm() {
        assertThat(new OtpRequestBody(PHONE, "fr").toString()).doesNotContain("770000501");
    }
}
