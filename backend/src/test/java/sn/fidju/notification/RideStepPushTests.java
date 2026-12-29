package sn.fidju.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import sn.fidju.account.DirectoryUser;
import sn.fidju.account.Role;
import sn.fidju.account.UserDirectory;
import sn.fidju.notification.PushDeviceStore.Installation;
import sn.fidju.ride.RideOrigin;
import sn.fidju.ride.RideStatus;
import sn.fidju.ride.RideStatusChanged;
import sn.fidju.shared.PhoneNumber;

/**
 * Écouteur des étapes d'une course, sans base : registre de déduplication et installations simulés, faux fournisseur
 * réel. Les tests d'intégration ({@link RideStepPushIntegrationTests}) l'éprouvent sur la vraie base.
 *
 * <p><strong>Données de test fictives</strong> : jetons et identifiants inventés.
 */
@ExtendWith(OutputCaptureExtension.class)
class RideStepPushTests {

    private static final String TOKEN_1 = "jeton-fictif-111";
    private static final String TOKEN_2 = "jeton-fictif-222";

    private PushDeliveryLedger ledger;
    private PushDeviceStore devices;
    private FakePushSender sender;
    private RideStepSms smsFallback;
    private UserDirectory directory;
    private RideStepPush listener;
    private UUID passenger;
    private UUID ride;

    @BeforeEach
    void setUp() {
        ledger = mock(PushDeliveryLedger.class);
        devices = mock(PushDeviceStore.class);
        sender = new FakePushSender();
        smsFallback = mock(RideStepSms.class);
        directory = mock(UserDirectory.class);
        listener = new RideStepPush(ledger, devices, sender, new RideStepTexts(), smsFallback, directory);
        passenger = UUID.randomUUID();
        ride = UUID.randomUUID();
        when(ledger.firstTime(any(), anyLong())).thenReturn(true);
        when(devices.passengerInstallations(passenger))
                .thenReturn(List.of(new Installation(UUID.randomUUID(), TOKEN_1)));
    }

    private RideStatusChanged event(RideOrigin origin, RideStatus to, UUID passengerId, long version) {
        return new RideStatusChanged(
                ride, version, version, origin, null, to, null, passengerId, null, null, null, Instant.now());
    }

    @ParameterizedTest
    @EnumSource(
            value = RideStatus.class,
            names = {"ACCEPTEE", "SUR_PLACE", "TERMINEE"})
    void sendsOneMessageForEachNotifiedStatus(RideStatus status) {
        listener.on(event(RideOrigin.APP, status, passenger, 3));

        assertThat(sender.sent()).hasSize(1);
        PushMessage message = sender.sent().get(0);
        assertThat(message.token()).isEqualTo(TOKEN_1);
        assertThat(message.title()).isNotBlank();
        assertThat(message.body()).isNotBlank();
        assertThat(message.data()).isEqualTo(Map.of("rideId", ride.toString(), "status", status.name()));
        verify(ledger).firstTime(ride, 3);
    }

    @ParameterizedTest
    @EnumSource(
            value = RideStatus.class,
            names = {"ACCEPTEE", "SUR_PLACE", "TERMINEE"},
            mode = EnumSource.Mode.EXCLUDE)
    void sendsNothingForOtherStatuses(RideStatus status) {
        listener.on(event(RideOrigin.APP, status, passenger, 3));

        assertThat(sender.sent()).isEmpty();
        verifyNoInteractions(ledger, devices, smsFallback);
    }

    @ParameterizedTest
    @EnumSource(
            value = RideOrigin.class,
            names = {"OPERATEUR", "HELEE"})
    void sendsNothingForARideNotCreatedInTheApp(RideOrigin origin) {
        listener.on(event(origin, RideStatus.ACCEPTEE, passenger, 3));

        assertThat(sender.sent()).isEmpty();
        verifyNoInteractions(ledger, devices, smsFallback);
    }

    @Test
    void sendsNothingWithoutAPassenger() {
        listener.on(event(RideOrigin.APP, RideStatus.ACCEPTEE, null, 3));

        assertThat(sender.sent()).isEmpty();
        verifyNoInteractions(ledger, devices, smsFallback);
    }

    @Test
    void anEventDeliveredTwiceSendsOnce() {
        when(ledger.firstTime(ride, 3)).thenReturn(true, false);
        RideStatusChanged event = event(RideOrigin.APP, RideStatus.SUR_PLACE, passenger, 3);

        listener.on(event);
        listener.on(event);

        assertThat(sender.sent()).hasSize(1);
        // La seconde livraison s'arrête au registre : les installations ne sont pas relues.
        verify(devices).passengerInstallations(passenger);
    }

    @Test
    void sendsToEveryInstallationOfThePassenger() {
        when(devices.passengerInstallations(passenger))
                .thenReturn(List.of(
                        new Installation(UUID.randomUUID(), TOKEN_1), new Installation(UUID.randomUUID(), TOKEN_2)));

        listener.on(event(RideOrigin.APP, RideStatus.ACCEPTEE, passenger, 3));

        assertThat(sender.sent()).extracting(PushMessage::token).containsExactly(TOKEN_1, TOKEN_2);
    }

    @Test
    void aPassengerWithoutInstallationGetsNothing() {
        when(devices.passengerInstallations(passenger)).thenReturn(List.of());

        listener.on(event(RideOrigin.APP, RideStatus.ACCEPTEE, passenger, 3));

        assertThat(sender.sent()).isEmpty();
    }

    @Test
    void aTokenRefusedAsInvalidRemovesItsInstallationOnly() {
        UUID bad = UUID.randomUUID();
        UUID good = UUID.randomUUID();
        when(devices.passengerInstallations(passenger))
                .thenReturn(List.of(new Installation(bad, TOKEN_1), new Installation(good, TOKEN_2)));
        sender.rejectAsInvalid(TOKEN_1);

        listener.on(event(RideOrigin.APP, RideStatus.ACCEPTEE, passenger, 3));

        verify(devices).removeIfToken(bad, TOKEN_1);
        verify(devices, never()).removeIfToken(good, TOKEN_2);
        assertThat(sender.sent()).extracting(PushMessage::token).containsExactly(TOKEN_2);
    }

    @Test
    void aFailingSenderNeverRaisesToTheEventPublisher() {
        PushSender failing = message -> {
            throw new IllegalStateException("panne simulée " + message.token());
        };
        RideStepPush fragile = new RideStepPush(ledger, devices, failing, new RideStepTexts(), smsFallback, directory);

        fragile.on(event(RideOrigin.APP, RideStatus.ACCEPTEE, passenger, 3));

        verify(devices, never()).removeIfToken(any(), any());
    }

    @Test
    void aDisabledProviderSendsAndRemovesNothing() {
        RideStepPush disabled = new RideStepPush(ledger, devices, new DisabledPushSender(), new RideStepTexts(), smsFallback, directory);

        disabled.on(event(RideOrigin.APP, RideStatus.ACCEPTEE, passenger, 3));

        verify(devices, never()).removeIfToken(any(), any());
    }

    @Test
    void theMessageCarriesNoPersonalDataAndTheLogsNoTokenNoTextNoAccount(CapturedOutput output) {
        PushSender failing = message -> {
            throw new IllegalStateException("panne simulée " + message.token());
        };
        listener.on(event(RideOrigin.APP, RideStatus.TERMINEE, passenger, 5));
        new RideStepPush(ledger, devices, failing, new RideStepTexts(), smsFallback, directory)
                .on(event(RideOrigin.APP, RideStatus.ACCEPTEE, passenger, 6));

        PushMessage message = sender.sent().get(0);
        assertThat(message.data().keySet()).containsExactlyInAnyOrder("rideId", "status");
        assertThat(message.title() + message.body()).doesNotContain(passenger.toString());
        assertThat(output.getAll())
                .doesNotContain(TOKEN_1)
                .doesNotContain(message.title())
                .doesNotContain(message.body())
                .doesNotContain(passenger.toString());
        assertThat(message.toString()).doesNotContain(TOKEN_1);
    }

    @ParameterizedTest
    @EnumSource(
            value = RideStatus.class,
            names = {"ACCEPTEE", "SUR_PLACE", "TERMINEE"})
    void aDisabledAccountGetsNeitherPushNorSms(RideStatus status) {
        // Suppression demandée (L1-ACC-03) : même avec une installation encore en base, rien ne part.
        when(directory.findById(passenger))
                .thenReturn(Optional.of(new DirectoryUser(
                        passenger,
                        PhoneNumber.of("+221770000000"),
                        null,
                        null,
                        null,
                        Set.of(Role.PASSENGER),
                        false,
                        null)));

        listener.on(event(RideOrigin.APP, status, passenger, 3));

        assertThat(sender.sent()).isEmpty();
        verifyNoInteractions(devices, smsFallback);
    }

    // --- SMS de secours (L1-NOT-01, partie 3) : appareil non joignable = aucun envoi push accepté.

    @Test
    void noSmsWhenAPushWasAccepted() {
        listener.on(event(RideOrigin.APP, RideStatus.ACCEPTEE, passenger, 3));

        verifyNoInteractions(smsFallback);
    }

    @Test
    void noSmsWhenAtLeastOneOfSeveralInstallationsWasReached() {
        UUID bad = UUID.randomUUID();
        when(devices.passengerInstallations(passenger))
                .thenReturn(List.of(new Installation(bad, TOKEN_1), new Installation(UUID.randomUUID(), TOKEN_2)));
        sender.rejectAsInvalid(TOKEN_1);

        listener.on(event(RideOrigin.APP, RideStatus.SUR_PLACE, passenger, 3));

        verifyNoInteractions(smsFallback);
    }

    @ParameterizedTest
    @EnumSource(
            value = RideStatus.class,
            names = {"ACCEPTEE", "SUR_PLACE"})
    void aSmsIsAskedForAPassengerWithoutActiveInstallation(RideStatus status) {
        when(devices.passengerInstallations(passenger)).thenReturn(List.of());

        listener.on(event(RideOrigin.APP, status, passenger, 3));

        verify(smsFallback).sendFallback(ride, passenger, status);
    }

    @Test
    void aSmsIsAskedAfterADefinitiveFailureOfThePush() {
        sender.rejectAsInvalid(TOKEN_1);

        listener.on(event(RideOrigin.APP, RideStatus.ACCEPTEE, passenger, 3));

        verify(smsFallback).sendFallback(ride, passenger, RideStatus.ACCEPTEE);
    }

    @Test
    void aSmsIsAskedWhenEveryAttemptOfThePushFailed() {
        PushSender failing = message -> PushOutcome.FAILED;

        new RideStepPush(ledger, devices, failing, new RideStepTexts(), smsFallback, directory)
                .on(event(RideOrigin.APP, RideStatus.SUR_PLACE, passenger, 3));

        verify(smsFallback).sendFallback(ride, passenger, RideStatus.SUR_PLACE);
    }

    @Test
    void aSmsIsAskedWhenTheSenderRaisesUnexpectedly() {
        PushSender failing = message -> {
            throw new IllegalStateException("panne simulée");
        };

        new RideStepPush(ledger, devices, failing, new RideStepTexts(), smsFallback, directory)
                .on(event(RideOrigin.APP, RideStatus.ACCEPTEE, passenger, 3));

        verify(smsFallback).sendFallback(ride, passenger, RideStatus.ACCEPTEE);
    }

    @Test
    void aReplayedEventAsksForNoSecondSms() {
        when(ledger.firstTime(ride, 3)).thenReturn(true, false);
        when(devices.passengerInstallations(passenger)).thenReturn(List.of());
        RideStatusChanged event = event(RideOrigin.APP, RideStatus.ACCEPTEE, passenger, 3);

        listener.on(event);
        listener.on(event);

        verify(smsFallback).sendFallback(ride, passenger, RideStatus.ACCEPTEE);
    }
}
