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

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.InOrder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import sn.fidju.ride.RideOrigin;
import sn.fidju.ride.RideQueries;
import sn.fidju.ride.RideStatus;
import sn.fidju.ride.RideStatusChanged;
import sn.fidju.shared.PhoneNumber;

/**
 * SMS des étapes au client d'une course saisie par l'opérateur, sans base : registre, lecture des courses, politique et
 * passerelle simulés.
 *
 * <p><strong>Données de test fictives</strong> : numéro et identifiants inventés.
 */
@ExtendWith(OutputCaptureExtension.class)
class RideCustomerSmsTests {

    private static final String NUMBER = "+221770000702";

    private SmsFallbackLedger ledger;
    private RideQueries rides;
    private SmsSendPolicy policy;
    private SmsGateway gateway;
    private RideStepSmsTexts texts;
    private RideCustomerSms sms;
    private UUID ride;

    @BeforeEach
    void setUp() {
        ledger = mock(SmsFallbackLedger.class);
        rides = mock(RideQueries.class);
        policy = mock(SmsSendPolicy.class);
        gateway = mock(SmsGateway.class);
        texts = new RideStepSmsTexts();
        sms = new RideCustomerSms(texts, ledger, rides, policy, gateway);
        ride = UUID.randomUUID();
        when(ledger.reserve(any(), any())).thenReturn(true);
        when(rides.findOperatorCustomerPhone(ride)).thenReturn(Optional.of(PhoneNumber.of(NUMBER)));
    }

    private RideStatusChanged event(RideOrigin origin, RideStatus to) {
        return new RideStatusChanged(ride, 3, 3, origin, null, to, null, null, null, null, null, Instant.now());
    }

    @ParameterizedTest
    @EnumSource(
            value = RideStatus.class,
            names = {"ACCEPTEE", "SUR_PLACE"})
    void anOperatorRideSendsTheTemplateOfTheStepToTheTypedNumberAfterThePolicy(RideStatus status) {
        sms.on(event(RideOrigin.OPERATEUR, status));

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
    void anOperatorRideInAnyOtherStepSendsNothingEnRouteAndFinishedIncluded(RideStatus status) {
        sms.on(event(RideOrigin.OPERATEUR, status));

        verifyNoInteractions(ledger, rides, policy, gateway);
    }

    @ParameterizedTest
    @EnumSource(
            value = RideOrigin.class,
            names = {"APP", "HELEE"})
    void anAppOrHailedRideSendsNothingHere(RideOrigin origin) {
        sms.on(event(origin, RideStatus.ACCEPTEE));
        sms.on(event(origin, RideStatus.SUR_PLACE));

        verifyNoInteractions(ledger, rides, policy, gateway);
    }

    @Test
    void aStepAlreadyReservedSendsNothing() {
        when(ledger.reserve(ride, RideStatus.ACCEPTEE)).thenReturn(false);

        sms.on(event(RideOrigin.OPERATEUR, RideStatus.ACCEPTEE));

        verifyNoInteractions(rides, policy, gateway);
    }

    @Test
    void aRideWithoutNumberSendsNothing() {
        when(rides.findOperatorCustomerPhone(ride)).thenReturn(Optional.empty());

        sms.on(event(RideOrigin.OPERATEUR, RideStatus.ACCEPTEE));

        verifyNoInteractions(policy, gateway);
    }

    @Test
    void aRefusalOfThePolicyNeverReachesTheGatewayNorTheCallerAndIsLoggedWithoutTheNumber(CapturedOutput output) {
        doThrow(new SmsDeliveryException()).when(policy).authorize(any());

        sms.on(event(RideOrigin.OPERATEUR, RideStatus.SUR_PLACE));

        verify(gateway, never()).sendRideStep(any(), any());
        assertThat(output.getAll())
                .contains("non envoyé (refus ou panne)")
                .doesNotContain(NUMBER)
                .doesNotContain("770000702");
    }

    @Test
    void aProviderFailureNeverRaisesToTheCallerAndIsNotRetried() {
        doThrow(new SmsDeliveryException()).when(gateway).sendRideStep(any(), any());

        sms.on(event(RideOrigin.OPERATEUR, RideStatus.ACCEPTEE));

        verify(gateway).sendRideStep(any(), any());
        verify(ledger).reserve(ride, RideStatus.ACCEPTEE);
    }

    @Test
    void anUnexpectedErrorNeverRaisesAndTheLogsHoldNeitherTheNumberNorTheText(CapturedOutput output) {
        String text = texts.forStatus(RideStatus.ACCEPTEE).orElseThrow();
        doThrow(new IllegalStateException("panne " + NUMBER + " " + text)).when(gateway).sendRideStep(any(), any());

        sms.on(event(RideOrigin.OPERATEUR, RideStatus.ACCEPTEE));

        assertThat(output.getAll()).doesNotContain(NUMBER).doesNotContain("770000702").doesNotContain(text);
    }

    @Test
    void theLogsOfASuccessHoldNeitherTheNumberNorTheText(CapturedOutput output) {
        sms.on(event(RideOrigin.OPERATEUR, RideStatus.SUR_PLACE));

        assertThat(output.getAll())
                .doesNotContain(NUMBER)
                .doesNotContain("770000702")
                .doesNotContain(texts.forStatus(RideStatus.SUR_PLACE).orElseThrow());
    }
}
