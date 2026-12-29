package sn.fidju.ride;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import sn.fidju.account.DirectoryUser;
import sn.fidju.account.Role;
import sn.fidju.account.UserDirectory;
import sn.fidju.fleet.FleetService;
import sn.fidju.shared.GeoPoint;
import sn.fidju.shared.PhoneNumber;

/**
 * Lecture publique du numéro du client d'une course saisie par l'opérateur
 * ({@link RideQueries#findOperatorCustomerPhone}) et du destinataire du reçu
 * ({@link RideQueries#findReceiptRecipient}), dépôt et annuaire simulés.
 *
 * <p><strong>Données de test fictives</strong> : numéro et identifiants inventés.
 */
class OperatorCustomerPhoneQueryTests {

    private static final String NUMBER = "+221770000701";

    private RideRepository repository;
    private UserDirectory users;
    private RideQueries queries;

    @BeforeEach
    void setUp() {
        repository = mock(RideRepository.class);
        users = mock(UserDirectory.class);
        queries = new RideUnpaidQueries(repository, mock(FleetService.class), new ObjectMapper(), mock(RideDrivers.class), users);
    }

    @Test
    void anOperatorRideGivesTheNumberTypedByTheOperator() {
        UUID id = UUID.randomUUID();
        when(repository.findById(id))
                .thenReturn(Optional.of(ride(
                        id, RideOrigin.OPERATEUR, new Customer(PhoneNumber.of(NUMBER), "Nom fictif", null), null)));

        assertThat(queries.findOperatorCustomerPhone(id)).contains(PhoneNumber.of(NUMBER));
    }

    @Test
    void anAppRideGivesNothing() {
        UUID id = UUID.randomUUID();
        when(repository.findById(id))
                .thenReturn(Optional.of(ride(id, RideOrigin.APP, null, UUID.randomUUID())));

        assertThat(queries.findOperatorCustomerPhone(id)).isEmpty();
    }

    @Test
    void aHailedRideGivesNothing() {
        UUID id = UUID.randomUUID();
        when(repository.findById(id)).thenReturn(Optional.of(ride(id, RideOrigin.HELEE, null, null)));

        assertThat(queries.findOperatorCustomerPhone(id)).isEmpty();
    }

    @Test
    void anOperatorRideWithoutCustomerGivesNothing() {
        UUID id = UUID.randomUUID();
        when(repository.findById(id)).thenReturn(Optional.of(ride(id, RideOrigin.OPERATEUR, null, null)));

        assertThat(queries.findOperatorCustomerPhone(id)).isEmpty();
    }

    @Test
    void anUnknownRideGivesNothing() {
        UUID id = UUID.randomUUID();
        when(repository.findById(id)).thenReturn(Optional.empty());

        assertThat(queries.findOperatorCustomerPhone(id)).isEmpty();
    }

    @Test
    void theReceiptOfAnOperatorRideGoesToTheTypedNumber() {
        UUID id = UUID.randomUUID();
        when(repository.findById(id))
                .thenReturn(Optional.of(ride(
                        id, RideOrigin.OPERATEUR, new Customer(PhoneNumber.of(NUMBER), "Nom fictif", null), null)));

        assertThat(queries.findReceiptRecipient(id)).contains(PhoneNumber.of(NUMBER));
    }

    @Test
    void theReceiptOfAnAppRideGoesToTheActiveAccountNumberOnly() {
        UUID id = UUID.randomUUID();
        UUID passenger = UUID.randomUUID();
        when(repository.findById(id)).thenReturn(Optional.of(ride(id, RideOrigin.APP, null, passenger)));

        assertThat(queries.findReceiptRecipient(id)).isEmpty();
        when(users.findById(passenger)).thenReturn(Optional.of(account(passenger, false)));
        assertThat(queries.findReceiptRecipient(id)).isEmpty();
        when(users.findById(passenger)).thenReturn(Optional.of(account(passenger, true)));
        assertThat(queries.findReceiptRecipient(id)).contains(PhoneNumber.of(NUMBER));
    }

    @Test
    void aHailedRideAndAnUnknownRideHaveNoReceiptRecipient() {
        UUID id = UUID.randomUUID();
        when(repository.findById(id)).thenReturn(Optional.of(ride(id, RideOrigin.HELEE, null, null)));

        assertThat(queries.findReceiptRecipient(id)).isEmpty();
        assertThat(queries.findReceiptRecipient(UUID.randomUUID())).isEmpty();
    }

    private static DirectoryUser account(UUID id, boolean enabled) {
        return new DirectoryUser(
                id, PhoneNumber.of(NUMBER), null, null, null, Set.of(Role.PASSENGER), enabled, null);
    }

    private static StoredRide ride(UUID id, RideOrigin origin, Customer customer, UUID passengerId) {
        Place pickup = new Place(new GeoPoint(0.1, 0.2), "Départ fictif de test", null);
        Place dropoff = new Place(new GeoPoint(0.3, 0.4), "Arrivée fictive de test", null);
        return new StoredRide(
                id,
                origin,
                RideStatus.ACCEPTEE,
                2L,
                2L,
                null,
                null,
                null,
                pickup,
                dropoff,
                UUID.randomUUID(),
                500L,
                0L,
                500L,
                PaymentMethod.CASH,
                customer,
                UUID.randomUUID(),
                null,
                Instant.now(),
                null,
                null,
                null,
                null,
                null,
                null,
                passengerId);
    }
}
