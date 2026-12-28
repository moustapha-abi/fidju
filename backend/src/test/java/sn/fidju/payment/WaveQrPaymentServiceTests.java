package sn.fidju.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import sn.fidju.driver.CashHandovers;
import sn.fidju.ride.RidePaymentUpdates;
import sn.fidju.ride.RidePaymentUpdates.PayableRide;
import sn.fidju.ride.RidePaymentUpdates.PaymentVehicle;
import sn.fidju.ride.RidePaymentUpdates.SucceededPayment;
import sn.fidju.ride.RideStatus;
import sn.fidju.shared.CallingTablet;
import sn.fidju.shared.IdGenerator;
import sn.fidju.shared.WaveQrPaymentSetting;

/**
 * Ordre des contrôles et effets de {@code PaymentService#declareWaveQr} (L1-RID-03) avec des collaborateurs simulés :
 * accès, statut, montant, annulation des paiements Wave en attente, écriture, appel du module Courses, absence de tout
 * appel à la remise de caisse.
 */
class WaveQrPaymentServiceTests {

    private static final Instant NOW = Instant.parse("2026-12-06T09:00:00.987654Z");
    private static final Instant DECLARED = Instant.parse("2026-12-06T08:50:00.123Z");

    private final UUID driver = UUID.randomUUID();
    private final UUID otherDriver = UUID.randomUUID();
    private final UUID vehicle = UUID.randomUUID();
    private final UUID shift = UUID.randomUUID();
    private final UUID rideId = UUID.randomUUID();
    private final UUID key = UUID.randomUUID();
    private final CallingTablet tablet = new CallingTablet(UUID.randomUUID(), vehicle, NOW);

    private RidePaymentUpdates rides;
    private CashHandovers cashHandovers;
    private PaymentRepository payments;
    private PaymentService service;
    private PaymentReader reader;

    @BeforeEach
    void setUp() {
        rides = mock(RidePaymentUpdates.class);
        cashHandovers = mock(CashHandovers.class);
        payments = mock(PaymentRepository.class);
        service = new PaymentService(
                rides, cashHandovers, payments, new IdGenerator(), Clock.fixed(NOW, ZoneOffset.UTC),
                new WaveQrPaymentSetting("true"));
        reader = new PaymentReader(driver, Set.of("ROLE_DRIVER"));
        when(payments.cancelPendingWaveOfRide(rideId)).thenReturn(List.of());
        when(rides.applySucceededPayment(eq(rideId), any())).thenReturn(true);
    }

    private PayableRide ride(RideStatus status, UUID rideDriver, UUID rideVehicle) {
        return new PayableRide(
                rideId, status, rideDriver, rideVehicle, shift, 500L, 400L,
                new PaymentVehicle(rideVehicle, "ZG-0000-A", "3"));
    }

    private WaveQrPaymentOrder order(long amount) {
        return new WaveQrPaymentOrder(rideId, amount, DECLARED, key);
    }

    @Test
    void theNominalDeclarationWritesTheSucceededPaymentAndPaysTheRide() {
        when(rides.lockForPayment(rideId)).thenReturn(Optional.of(ride(RideStatus.TERMINEE, driver, vehicle)));

        PaymentView view = service.declareWaveQr(reader, tablet, order(400L));

        ArgumentCaptor<StoredPayment> written = ArgumentCaptor.forClass(StoredPayment.class);
        verify(payments).insert(written.capture());
        StoredPayment payment = written.getValue();
        assertThat(payment.method()).isEqualTo(PaymentMethod.WAVE);
        assertThat(payment.channel()).isEqualTo(PaymentChannel.MERCHANT_QR_DECLARATION);
        assertThat(payment.status()).isEqualTo(PaymentStatus.SUCCEEDED);
        assertThat(payment.amountXof()).isEqualTo(400L);
        assertThat(payment.recordedByUserId()).isEqualTo(driver);
        assertThat(payment.vehicleId()).isEqualTo(vehicle);
        // Heure de réception tronquée à la milliseconde, distincte de l'heure de la déclaration.
        assertThat(payment.createdAt()).isEqualTo(Instant.parse("2026-12-06T09:00:00.987Z"));
        assertThat(payment.completedAt()).isEqualTo(payment.createdAt());
        assertThat(payment.occurredAt()).isEqualTo(DECLARED);
        assertThat(payment.idempotencyKey()).isEqualTo(key);

        ArgumentCaptor<SucceededPayment> applied = ArgumentCaptor.forClass(SucceededPayment.class);
        verify(rides).applySucceededPayment(eq(rideId), applied.capture());
        assertThat(applied.getValue().paymentId()).isEqualTo(payment.id());
        assertThat(applied.getValue().amountXof()).isEqualTo(400L);
        assertThat(applied.getValue().recordedByDriverId()).isEqualTo(driver);
        assertThat(applied.getValue().occurredAt()).isEqualTo(DECLARED);
        assertThat(applied.getValue().cancelledPayments()).isEmpty();
        assertThat(applied.getValue().message().channel()).isEqualTo("MERCHANT_QR_DECLARATION");
        assertThat(view.id()).isEqualTo(payment.id());
        assertThat(view.channel()).isEqualTo(PaymentChannel.MERCHANT_QR_DECLARATION);
    }

    @Test
    void theAmountDoesNotEnterTheCashHandover() {
        when(rides.lockForPayment(rideId)).thenReturn(Optional.of(ride(RideStatus.TERMINEE, driver, vehicle)));

        service.declareWaveQr(reader, tablet, order(400L));

        verifyNoInteractions(cashHandovers);
    }

    @Test
    void thePendingWavePaymentsAreCancelledAndHandedToTheRideModuleBeforeThePayment() {
        when(rides.lockForPayment(rideId)).thenReturn(Optional.of(ride(RideStatus.TERMINEE, driver, vehicle)));
        StoredPayment pending = new StoredPayment(
                UUID.randomUUID(), rideId, shift, PaymentMethod.WAVE, PaymentChannel.ONLINE_CHECKOUT,
                PaymentStatus.PENDING, 1L, 400L, 500L, 400L, null, UUID.randomUUID(), "PASSENGER", null, null, null,
                null, null, NOW, null);
        when(payments.cancelPendingWaveOfRide(rideId)).thenReturn(List.of(pending.cancelled()));

        service.declareWaveQr(reader, tablet, order(400L));

        ArgumentCaptor<SucceededPayment> applied = ArgumentCaptor.forClass(SucceededPayment.class);
        verify(rides).applySucceededPayment(eq(rideId), applied.capture());
        assertThat(applied.getValue().cancelledPayments()).hasSize(1);
        RidePaymentUpdates.PaymentMessage cancelled = applied.getValue().cancelledPayments().get(0);
        assertThat(cancelled.id()).isEqualTo(pending.id());
        assertThat(cancelled.status()).isEqualTo("CANCELLED");
        assertThat(cancelled.revision()).isEqualTo(2L);
        // L'identifiant du paiement réussi n'est pas celui du paiement annulé.
        assertThat(applied.getValue().paymentId()).isNotEqualTo(pending.id());
    }

    // ---------------------------------------------------------------- accès

    @Test
    void anUnknownRideIsNotFound() {
        when(rides.lockForPayment(rideId)).thenReturn(Optional.empty());

        assertRefused(PaymentErrorCode.RESOURCE_NOT_FOUND, order(400L));
    }

    @Test
    void aRideOfAnotherDriverIsNotFoundAndNothingIsWritten() {
        when(rides.lockForPayment(rideId)).thenReturn(Optional.of(ride(RideStatus.TERMINEE, otherDriver, vehicle)));

        assertRefused(PaymentErrorCode.RESOURCE_NOT_FOUND, order(400L));
    }

    @Test
    void aRideOfAnotherVehicleThanTheCallingTabletIsNotFound() {
        when(rides.lockForPayment(rideId))
                .thenReturn(Optional.of(ride(RideStatus.TERMINEE, driver, UUID.randomUUID())));

        assertRefused(PaymentErrorCode.RESOURCE_NOT_FOUND, order(400L));
    }

    // ---------------------------------------------------------------- ordre des contrôles

    @Test
    void anAlreadyPaidRideIsRefusedBeforeTheAmountIsChecked() {
        when(rides.lockForPayment(rideId)).thenReturn(Optional.of(ride(RideStatus.PAYEE, driver, vehicle)));

        // Montant faux ET course payée : c'est le refus de course payée qui prime.
        assertRefused(PaymentErrorCode.PAYMENT_ALREADY_COMPLETED, order(1L));
    }

    @Test
    void aRideThatIsNotFinishedIsRefusedBeforeTheAmountIsChecked() {
        for (RideStatus status : List.of(RideStatus.ACCEPTEE, RideStatus.SUR_PLACE, RideStatus.EN_COURSE, RideStatus.ANNULEE)) {
            when(rides.lockForPayment(rideId)).thenReturn(Optional.of(ride(status, driver, vehicle)));

            assertRefused(PaymentErrorCode.PAYMENT_NOT_ALLOWED_IN_STATUS, order(1L));
        }
    }

    @Test
    void anAmountDifferentFromTheAmountDueIsRefusedWhetherLowerOrHigher() {
        when(rides.lockForPayment(rideId)).thenReturn(Optional.of(ride(RideStatus.TERMINEE, driver, vehicle)));

        assertRefused(PaymentErrorCode.PAYMENT_AMOUNT_MISMATCH, order(399L));
        assertRefused(PaymentErrorCode.PAYMENT_AMOUNT_MISMATCH, order(401L));
        assertRefused(PaymentErrorCode.PAYMENT_AMOUNT_MISMATCH, order(0L));
        // Le prix annoncé (500) n'est pas le montant dû (400).
        assertRefused(PaymentErrorCode.PAYMENT_AMOUNT_MISMATCH, order(500L));
    }

    // ---------------------------------------------------------------- réglage inactif (ADR 0089)

    private void withSetting(String value) {
        service = new PaymentService(
                rides, cashHandovers, payments, new IdGenerator(), Clock.fixed(NOW, ZoneOffset.UTC),
                new WaveQrPaymentSetting(value));
    }

    @Test
    void anInactiveSettingRefusesTheDeclarationAndWritesNothing() {
        for (String value : List.of("false", "", "  ", "FALSE")) {
            withSetting(value);
            when(rides.lockForPayment(rideId)).thenReturn(Optional.of(ride(RideStatus.TERMINEE, driver, vehicle)));

            assertRefused(PaymentErrorCode.PAYMENT_PROVIDER_NOT_AVAILABLE, order(400L));
        }
    }

    @Test
    void anInactiveSettingDoesNotCancelThePendingWavePaymentNorTouchTheCashHandover() {
        withSetting("false");
        when(rides.lockForPayment(rideId)).thenReturn(Optional.of(ride(RideStatus.TERMINEE, driver, vehicle)));

        assertRefused(PaymentErrorCode.PAYMENT_PROVIDER_NOT_AVAILABLE, order(400L));

        verify(payments, never()).cancelPendingWaveOfRide(any());
        verifyNoInteractions(cashHandovers);
    }

    @Test
    void anInactiveSettingIsCheckedAfterTheAccessChecks() {
        withSetting("false");
        when(rides.lockForPayment(rideId)).thenReturn(Optional.empty());
        assertRefused(PaymentErrorCode.RESOURCE_NOT_FOUND, order(400L));

        when(rides.lockForPayment(rideId)).thenReturn(Optional.of(ride(RideStatus.TERMINEE, otherDriver, vehicle)));
        assertRefused(PaymentErrorCode.RESOURCE_NOT_FOUND, order(400L));

        when(rides.lockForPayment(rideId))
                .thenReturn(Optional.of(ride(RideStatus.TERMINEE, driver, UUID.randomUUID())));
        assertRefused(PaymentErrorCode.RESOURCE_NOT_FOUND, order(400L));
    }

    @Test
    void anInactiveSettingIsCheckedAfterAlreadyPaidAndTheStatus() {
        withSetting("false");
        when(rides.lockForPayment(rideId)).thenReturn(Optional.of(ride(RideStatus.PAYEE, driver, vehicle)));
        assertRefused(PaymentErrorCode.PAYMENT_ALREADY_COMPLETED, order(400L));

        for (RideStatus status : List.of(RideStatus.ACCEPTEE, RideStatus.SUR_PLACE, RideStatus.EN_COURSE, RideStatus.ANNULEE)) {
            when(rides.lockForPayment(rideId)).thenReturn(Optional.of(ride(status, driver, vehicle)));
            assertRefused(PaymentErrorCode.PAYMENT_NOT_ALLOWED_IN_STATUS, order(400L));
        }
    }

    @Test
    void anInactiveSettingIsCheckedBeforeTheAmount() {
        withSetting("false");
        when(rides.lockForPayment(rideId)).thenReturn(Optional.of(ride(RideStatus.TERMINEE, driver, vehicle)));

        // Montant faux ET réglage inactif : c'est le refus du moyen de paiement qui prime.
        assertRefused(PaymentErrorCode.PAYMENT_PROVIDER_NOT_AVAILABLE, order(1L));
    }

    @Test
    void anActiveSettingStillChecksTheAmount() {
        withSetting("true");
        when(rides.lockForPayment(rideId)).thenReturn(Optional.of(ride(RideStatus.TERMINEE, driver, vehicle)));

        assertRefused(PaymentErrorCode.PAYMENT_AMOUNT_MISMATCH, order(1L));
    }

    /** Un refus n'écrit rien, n'annule rien et n'appelle ni le module Courses (écriture) ni la remise de caisse. */
    private void assertRefused(PaymentErrorCode code, WaveQrPaymentOrder order) {
        assertThatThrownBy(() -> service.declareWaveQr(reader, tablet, order))
                .isInstanceOfSatisfying(PaymentException.class, e -> assertThat(e.code()).isEqualTo(code));
        verify(payments, never()).insert(any());
        verify(payments, never()).cancelPendingWaveOfRide(any());
        verify(rides, never()).applySucceededPayment(any(), any());
        verifyNoInteractions(cashHandovers);
    }
}
