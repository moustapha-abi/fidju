package sn.fidju.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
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
        when(ledger.reserveAcceptance(any(), anyLong())).thenReturn(true);
        when(rides.findOperatorCustomerPhone(ride)).thenReturn(Optional.of(PhoneNumber.of(NUMBER)));
    }

    private RideStatusChanged event(RideOrigin origin, RideStatus to) {
        return event(origin, to, 3);
    }

    private RideStatusChanged event(RideOrigin origin, RideStatus to, long version) {
        return new RideStatusChanged(ride, version, version, origin, null, to, null, null, null, null, null, Instant.now());
    }

    private void verifyReserved(RideStatus status, long version) {
        if (status == RideStatus.ACCEPTEE) {
            verify(ledger).reserveAcceptance(ride, version);
        } else {
            verify(ledger).reserve(ride, status);
        }
    }

    @ParameterizedTest
    @EnumSource(
            value = RideStatus.class,
            names = {"ACCEPTEE", "SUR_PLACE"})
    void anOperatorRideSendsTheTemplateOfTheStepToTheTypedNumberAfterThePolicy(RideStatus status) {
        sms.on(event(RideOrigin.OPERATEUR, status));

        InOrder order = inOrder(ledger, policy, gateway);
        if (status == RideStatus.ACCEPTEE) {
            order.verify(ledger).reserveAcceptance(ride, 3);
        } else {
            order.verify(ledger).reserve(ride, status);
        }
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
        when(ledger.reserveAcceptance(ride, 3)).thenReturn(false);

        sms.on(event(RideOrigin.OPERATEUR, RideStatus.ACCEPTEE));

        verifyNoInteractions(rides, policy, gateway);
    }

    @Test
    void anAcceptanceIsReservedPerTransitionSoAReassignmentSendsASecondSms() {
        sms.on(event(RideOrigin.OPERATEUR, RideStatus.ACCEPTEE, 3));
        sms.on(event(RideOrigin.OPERATEUR, RideStatus.ACCEPTEE, 7));

        verify(ledger).reserveAcceptance(ride, 3);
        verify(ledger).reserveAcceptance(ride, 7);
        verify(ledger, never()).reserve(any(), any());
        verify(gateway, times(2)).sendRideStep(PhoneNumber.of(NUMBER), texts.forStatus(RideStatus.ACCEPTEE).orElseThrow());
    }

    @Test
    void theOnPlaceStepStaysReservedPerRideWhateverTheVersion() {
        when(ledger.reserve(ride, RideStatus.SUR_PLACE)).thenReturn(true, false);

        sms.on(event(RideOrigin.OPERATEUR, RideStatus.SUR_PLACE, 4));
        sms.on(event(RideOrigin.OPERATEUR, RideStatus.SUR_PLACE, 9));

        verify(ledger, times(2)).reserve(ride, RideStatus.SUR_PLACE);
        verify(ledger, never()).reserveAcceptance(any(), anyLong());
        verify(gateway, times(1)).sendRideStep(any(), any());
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
        verifyReserved(RideStatus.ACCEPTEE, 3);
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
