package sn.fidju.ride;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import sn.fidju.fleet.FleetService;
import sn.fidju.shared.GeoPoint;
import sn.fidju.shared.PhoneNumber;

/**
 * Lecture publique du numéro du client d'une course saisie par l'opérateur
 * ({@link RideQueries#findOperatorCustomerPhone}), dépôt simulé.
 *
 * <p><strong>Données de test fictives</strong> : numéro et identifiants inventés.
 */
class OperatorCustomerPhoneQueryTests {

    private static final String NUMBER = "+221770000701";

    private RideRepository repository;
    private RideQueries queries;

    @BeforeEach
    void setUp() {
        repository = mock(RideRepository.class);
        queries = new RideUnpaidQueries(repository, mock(FleetService.class), new ObjectMapper(), mock(RideDrivers.class));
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
