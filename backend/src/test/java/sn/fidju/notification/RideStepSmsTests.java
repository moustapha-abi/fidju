package sn.fidju.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.InOrder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import sn.fidju.account.DirectoryUser;
import sn.fidju.account.Role;
import sn.fidju.account.UserDirectory;
import sn.fidju.ride.RideStatus;
import sn.fidju.shared.PhoneNumber;

/**
 * SMS de secours d'une étape, sans base : registre, annuaire, politique et passerelle simulés.
 *
 * <p><strong>Données de test fictives</strong> : numéro et identifiants inventés.
 */
@ExtendWith(OutputCaptureExtension.class)
class RideStepSmsTests {

    private static final String NUMBER = "+221770000501";

    private SmsFallbackLedger ledger;
    private UserDirectory directory;
    private SmsSendPolicy policy;
    private SmsGateway gateway;
    private RideStepSmsTexts texts;
    private RideStepSms sms;
    private UUID passenger;
    private UUID ride;

    @BeforeEach
    void setUp() {
        ledger = mock(SmsFallbackLedger.class);
        directory = mock(UserDirectory.class);
        policy = mock(SmsSendPolicy.class);
        gateway = mock(SmsGateway.class);
        texts = new RideStepSmsTexts();
        sms = new RideStepSms(texts, ledger, directory, policy, gateway);
        passenger = UUID.randomUUID();
        ride = UUID.randomUUID();
        when(ledger.reserve(any(), any())).thenReturn(true);
        when(directory.findById(passenger))
                .thenReturn(Optional.of(new DirectoryUser(
                        passenger, PhoneNumber.of(NUMBER), "Prénom", "Nom", null, Set.of(Role.PASSENGER), true, null)));
    }

    @ParameterizedTest
    @EnumSource(
            value = RideStatus.class,
            names = {"ACCEPTEE", "SUR_PLACE"})
    void sendsTheTemplateOfTheStepAfterThePolicyApproved(RideStatus status) {
        sms.sendFallback(ride, passenger, status);

        InOrder order = inOrder(ledger, policy, gateway);
        order.verify(ledger).reserve(ride, status);
        order.verify(policy).authorize(PhoneNumber.of(NUMBER));
        order.verify(gateway).sendRideStep(PhoneNumber.of(NUMBER), texts.forStatus(status).orElseThrow());
    }

    @ParameterizedTest
    @EnumSource(
            value = RideStatus.class,
            names = {"ACCEPTEE", "SUR_PLACE"},
            mode = EnumSource.Mode.EXCLUDE)
    void sendsNothingForAnyOtherStatusTerminatedIncluded(RideStatus status) {
        sms.sendFallback(ride, passenger, status);

        verifyNoInteractions(ledger, directory, policy, gateway);
    }

    @Test
    void aStepAlreadyReservedSendsNothing() {
        when(ledger.reserve(ride, RideStatus.ACCEPTEE)).thenReturn(false);

        sms.sendFallback(ride, passenger, RideStatus.ACCEPTEE);

        verifyNoInteractions(directory, policy, gateway);
    }

    @Test
    void anUnknownAccountSendsNothing() {
        sms.sendFallback(ride, UUID.randomUUID(), RideStatus.ACCEPTEE);

        verifyNoInteractions(policy, gateway);
    }

    @Test
    void aRefusalOfThePolicyNeverReachesTheGatewayNorTheCaller(CapturedOutput output) {
        doThrow(new SmsDeliveryException()).when(policy).authorize(any());

        sms.sendFallback(ride, passenger, RideStatus.SUR_PLACE);

        verify(gateway, never()).sendRideStep(any(), any());
        assertThat(output.getAll()).doesNotContain(NUMBER).doesNotContain("770000501");
    }

    @Test
    void aProviderFailureNeverRaisesToTheCallerAndIsNotRetried() {
        doThrow(new SmsDeliveryException()).when(gateway).sendRideStep(any(), any());

        sms.sendFallback(ride, passenger, RideStatus.ACCEPTEE);

        verify(gateway).sendRideStep(any(), any());
        verify(ledger).reserve(ride, RideStatus.ACCEPTEE);
    }

    @Test
    void anUnexpectedErrorNeverRaisesAndTheLogsHoldNeitherTheNumberNorTheText(CapturedOutput output) {
        String text = texts.forStatus(RideStatus.ACCEPTEE).orElseThrow();
        doThrow(new IllegalStateException("panne " + NUMBER + " " + text)).when(gateway).sendRideStep(any(), any());

        sms.sendFallback(ride, passenger, RideStatus.ACCEPTEE);

        assertThat(output.getAll())
                .doesNotContain(NUMBER)
                .doesNotContain("770000501")
                .doesNotContain(text)
                .doesNotContain(passenger.toString());
    }

    @Test
    void theLogsOfASuccessHoldNeitherTheNumberNorTheText(CapturedOutput output) {
        sms.sendFallback(ride, passenger, RideStatus.SUR_PLACE);

        assertThat(output.getAll())
                .doesNotContain(NUMBER)
                .doesNotContain(texts.forStatus(RideStatus.SUR_PLACE).orElseThrow())
                .doesNotContain(passenger.toString());
    }

    @Test
    void aDisabledAccountReceivesNothingAndTheLogsHoldNoPersonalData(CapturedOutput output) {
        UUID disabled = UUID.randomUUID();
        when(directory.findById(disabled))
                .thenReturn(Optional.of(new DirectoryUser(
                        disabled, PhoneNumber.of(NUMBER), "Prénom", "Nom", null, Set.of(Role.PASSENGER), false, null)));

        sms.sendFallback(ride, disabled, RideStatus.ACCEPTEE);

        verifyNoInteractions(policy, gateway);
        assertThat(output.getAll())
                .doesNotContain(NUMBER)
                .doesNotContain("770000501")
                .doesNotContain(disabled.toString())
                .doesNotContain("Prénom");
    }
}
