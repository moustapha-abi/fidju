package sn.fidju.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import sn.fidju.ride.RideQueries;
import sn.fidju.ride.RideQueries.ReceiptRide;
import sn.fidju.ride.RideQueries.Settlement;
import sn.fidju.ride.RideStatus;

/** Règles du reçu ({@code getRideReceipt}, L1-PAY-04) : périmètre, ordre des contrôles, contenu. */
class PaymentReceiptTests {

    private static final UUID RIDE = UUID.randomUUID();
    private static final UUID PASSENGER = UUID.randomUUID();
    private static final Instant PAID_AT = Instant.parse("2026-12-28T10:42:00Z");

    private final RideQueries rides = mock(RideQueries.class);
    private final PaymentRepository payments = mock(PaymentRepository.class);
    private final PaymentReceiptService service = new PaymentReceiptService(rides, payments);

    @ParameterizedTest
    @ValueSource(strings = {"ROLE_OPERATOR", "ROLE_SUPPORT"})
    void operatorAndSupportSeeEveryReceipt(String authority) {
        assertThat(reader(UUID.randomUUID(), authority).canSeeReceiptOf(null)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"ROLE_PASSENGER", "ROLE_DRIVER", "ROLE_FLEET_MANAGER", "ROLE_ADMIN", "ROLE_TABLET"})
    void othersSeeNoReceiptOfAnotherPassenger(String authority) {
        assertThat(reader(UUID.randomUUID(), authority).canSeeReceiptOf(PASSENGER)).isFalse();
        assertThat(reader(UUID.randomUUID(), authority).canSeeReceiptOf(null)).isFalse();
    }

    @Test
    void theOwnershipOnlyCountsForThePassengerRole() {
        assertThat(reader(PASSENGER, "ROLE_PASSENGER").canSeeReceiptOf(PASSENGER)).isTrue();
        assertThat(reader(PASSENGER, "ROLE_DRIVER").canSeeReceiptOf(PASSENGER)).isFalse();
    }

    @Test
    void anUnknownRideIsNotFound() {
        when(rides.findReceiptRide(RIDE)).thenReturn(Optional.empty());

        assertRefused(reader(PASSENGER, "ROLE_PASSENGER"), PaymentErrorCode.RESOURCE_NOT_FOUND);
    }

    /** Le périmètre passe avant le statut : un tiers n'apprend pas qu'une course est impayée. */
    @Test
    void anotherPassengerGetsNotFoundEvenForAnUnpaidRide() {
        ride(RideStatus.TERMINEE, null);

        assertRefused(reader(UUID.randomUUID(), "ROLE_PASSENGER"), PaymentErrorCode.RESOURCE_NOT_FOUND);
        verifyNoInteractions(payments);
    }

    @ParameterizedTest
    @ValueSource(strings = {"DEMANDEE", "EN_COURSE", "TERMINEE", "ANNULEE"})
    void aRideThatIsNotPaidHasNoReceipt(String status) {
        ride(RideStatus.valueOf(status), null);

        assertRefused(reader(PASSENGER, "ROLE_PASSENGER"), PaymentErrorCode.RIDE_NOT_PAID);
        verifyNoInteractions(payments);
    }

    /** Montant dû nul : aucun paiement ; mode prévu à la commande, 0 payé. */
    @Test
    void aRideSettledWithoutPaymentShowsTheIntendedMethod() {
        ride(RideStatus.PAYEE, new Settlement(null, 0, PAID_AT));

        PaymentReceiptView receipt = service.get(reader(PASSENGER, "ROLE_PASSENGER"), RIDE);

        assertThat(receipt.paymentMethod()).isEqualTo(PaymentMethod.WAVE);
        assertThat(receipt.amountPaidXof()).isZero();
        assertThat(receipt.providerReference()).isNull();
        assertThat(receipt.receiptNumber()).isEqualTo(RIDE.toString());
        assertThat(receipt.issuedAt()).isEqualTo(PAID_AT);
        assertThat(receipt.paidAt()).isEqualTo(PAID_AT);
        assertThat(receipt.refunds()).isEmpty();
        assertThat(receipt.refundedAmountXof()).isZero();
        verifyNoInteractions(payments);
    }

    private void assertRefused(PaymentReader reader, PaymentErrorCode code) {
        assertThatThrownBy(() -> service.get(reader, RIDE))
                .isInstanceOfSatisfying(PaymentException.class, e -> assertThat(e.code()).isEqualTo(code));
    }

    private void ride(RideStatus status, Settlement settlement) {
        when(rides.findReceiptRide(RIDE))
                .thenReturn(Optional.of(new ReceiptRide(
                        RIDE, status, PASSENGER, null, null, null, null, 500, 500, "WAVE", settlement)));
    }

    private static PaymentReader reader(UUID user, String authority) {
        return new PaymentReader(user, Set.of(authority));
    }
}
