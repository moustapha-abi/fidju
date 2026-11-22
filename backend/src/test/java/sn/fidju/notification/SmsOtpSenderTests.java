package sn.fidju.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import sn.fidju.account.LoginCode;
import sn.fidju.account.OtpSendException;
import sn.fidju.shared.Language;
import sn.fidju.shared.PhoneNumber;

/** Adaptateur {@link SmsOtpSender} de la SPI {@code OtpSender} : politique, passerelle, traduction des erreurs. */
class SmsOtpSenderTests {

    private static final PhoneNumber PHONE = PhoneNumber.of("+221770000301");

    private final List<String> calls = new ArrayList<>();

    @Test
    void authorizeDelegatesToThePolicyAndSendDelegatesToTheGateway() {
        SmsOtpSender sender = new SmsOtpSender(
                (recipient, code, language) -> calls.add("send " + recipient.value() + " " + language),
                recipient -> calls.add("authorize " + recipient.value()));

        sender.authorize(PHONE);
        sender.sendLoginCode(PHONE, new LoginCode("53142768"), Language.FR);

        assertThat(calls).containsExactly("authorize +221770000301", "send +221770000301 FR");
    }

    @Test
    void policyRefusalBecomesTheSingleSendErrorWithoutSendingAnything() {
        SmsOtpSender sender = new SmsOtpSender(
                (recipient, code, language) -> calls.add("send"),
                recipient -> {
                    throw new SmsDeliveryException();
                });

        assertThatThrownBy(() -> sender.authorize(PHONE))
                .isInstanceOf(OtpSendException.class)
                .hasMessage(OtpSendException.MESSAGE)
                .hasCauseInstanceOf(SmsDeliveryException.class);
        assertThat(calls).isEmpty();
    }

    @Test
    void providerFailureBecomesTheSameSendError() {
        SmsOtpSender sender = new SmsOtpSender(
                (recipient, code, language) -> {
                    throw new SmsDeliveryException(new IllegalStateException("panne"));
                },
                recipient -> {});

        assertThatThrownBy(() -> sender.sendLoginCode(PHONE, new LoginCode("53142768"), Language.FR))
                .isInstanceOf(OtpSendException.class)
                .hasMessage(OtpSendException.MESSAGE)
                .hasCauseInstanceOf(SmsDeliveryException.class);
    }

    @Test
    void anyOtherGatewayExceptionIsRethrownAsIs() {
        IllegalStateException failure = new IllegalStateException("inattendu");
        SmsOtpSender sender = new SmsOtpSender(
                (recipient, code, language) -> {
                    throw failure;
                },
                recipient -> {});

        assertThatThrownBy(() -> sender.sendLoginCode(PHONE, new LoginCode("53142768"), null))
                .isSameAs(failure);
    }

    @Test
    void fakeProviderWithUnrestrictedPolicyAcceptsAnyNumber() {
        SmsOtpSender sender = new SmsOtpSender(new FakeSmsGateway(), new UnrestrictedSmsSendPolicy());

        assertThatCode(() -> {
                    sender.authorize(PHONE);
                    sender.sendLoginCode(PHONE, new LoginCode("53142768"), null);
                })
                .doesNotThrowAnyException();
    }
}
