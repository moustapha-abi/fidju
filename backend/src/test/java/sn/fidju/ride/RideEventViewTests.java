package sn.fidju.ride;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import sn.fidju.account.Role;
import sn.fidju.driver.OpenShift;
import sn.fidju.pricing.CurrentFare;
import sn.fidju.ride.RideRepository.StoredRideEvent;
import sn.fidju.ride.RideViews.RideEventView;
import sn.fidju.shared.GeoPoint;

/**
 * Vue d'un événement du journal d'une course ({@code RideEvent}) selon le lecteur : identifiant du compte auteur, motif
 * d'annulation, heure de l'action, position. La règle du lecteur passager (aucun compte auteur) est éprouvée ici ;
 * son accès à ses courses l'est par {@code PassengerRideReadApiIntegrationTests}.
 */
class RideEventViewTests {

    private static final UUID DRIVER = UUID.fromString("0190d0a0-0000-7000-8000-00000000d001");
    private static final UUID OPERATOR = UUID.fromString("0190d0a0-0000-7000-8000-00000000d002");
    private static final UUID VEHICLE = UUID.fromString("0190d0a0-0000-7000-8000-00000000d003");
    private static final UUID SHIFT = UUID.fromString("0190d0a0-0000-7000-8000-00000000d004");
    private static final Instant NOW = Instant.parse("2026-10-30T08:00:00Z");
    private static final String REASON = "Motif fictif de la vue du journal";

    @ParameterizedTest(name = "{0}")
    @EnumSource(value = Role.class, names = {"DRIVER", "OPERATOR", "FLEET_MANAGER", "SUPPORT"})
    void theBackOfficeAndTheDriverSeeTheAccountOfTheAuthor(Role role) {
        RideEventView view = RideEventView.of(event(4, RideStatus.ACCEPTEE, OPERATOR, "OPERATOR", null), cancelled(),
                reader(role));

        assertThat(view.actor().userId()).isEqualTo(OPERATOR);
        assertThat(view.actor().role()).isEqualTo("OPERATOR");
        assertThat(view.actor().displayName()).isNull();
    }

    /** ADR 0069, décision 3 : le chauffeur ne reçoit jamais le compte d'un passager auteur ; le rôle reste. */
    @Test
    void aDriverDoesNotSeeTheAccountOfAPassengerAuthorButTheBackOfficeDoes() {
        UUID passenger = UUID.randomUUID();
        StoredRideEvent byPassenger = event(1, RideStatus.DEMANDEE, passenger, "PASSENGER", null);

        RideEventView seenByDriver = RideEventView.of(byPassenger, cancelled(), reader(Role.DRIVER));
        RideEventView seenByOperator = RideEventView.of(byPassenger, cancelled(), reader(Role.OPERATOR));

        assertThat(seenByDriver.actor().userId()).isNull();
        assertThat(seenByDriver.actor().role()).isEqualTo("PASSENGER");
        assertThat(seenByOperator.actor().userId()).isEqualTo(passenger);
    }

    /** Contrat muet pour le passager : lecture la plus restrictive, aucun identifiant de compte. */
    @Test
    void aPassengerSeesTheRoleOfTheAuthorButNotItsAccount() {
        RideEventView view = RideEventView.of(event(4, RideStatus.ACCEPTEE, OPERATOR, "OPERATOR", null), cancelled(),
                reader(Role.PASSENGER));

        assertThat(view.actor().userId()).isNull();
        assertThat(view.actor().role()).isEqualTo("OPERATOR");
        assertThat(view.actor().displayName()).isNull();
    }

    @Test
    void aSystemActionHasNoAccount() {
        RideEventView view = RideEventView.of(event(2, RideStatus.RECHERCHE, null, "SYSTEM", null), cancelled(),
                reader(Role.OPERATOR));

        assertThat(view.actor().userId()).isNull();
        assertThat(view.actor().role()).isEqualTo("SYSTEM");
    }

    @Test
    void theReasonIsOnTheCancellationEventOnly() {
        RideReader operator = reader(Role.OPERATOR);

        assertThat(RideEventView.of(event(5, RideStatus.ANNULEE, DRIVER, "DRIVER", null), cancelled(), operator)
                        .reason())
                .isEqualTo(REASON);
        assertThat(RideEventView.of(event(4, RideStatus.ACCEPTEE, OPERATOR, "OPERATOR", null), cancelled(), operator)
                        .reason())
                .isNull();
    }

    @Test
    void theDeviceTimeIsServedWhenGivenAndTheServerTimeOtherwise() {
        Instant device = NOW.minusSeconds(2);
        RideReader operator = reader(Role.OPERATOR);

        RideEventView fromDevice =
                RideEventView.of(event(5, RideStatus.ANNULEE, DRIVER, "DRIVER", device), cancelled(), operator);
        RideEventView fromServer =
                RideEventView.of(event(4, RideStatus.ACCEPTEE, OPERATOR, "OPERATOR", null), cancelled(), operator);

        assertThat(fromDevice.occurredAt()).isEqualTo(device);
        assertThat(fromDevice.recordedAt()).isEqualTo(NOW);
        assertThat(fromServer.occurredAt()).isEqualTo(NOW);
        assertThat(fromDevice.position()).isNull();
    }

    @Test
    void toStringDoesNotShowTheReason() {
        RideEventView view = RideEventView.of(event(5, RideStatus.ANNULEE, DRIVER, "DRIVER", null), cancelled(),
                reader(Role.OPERATOR));

        assertThat(view.toString()).doesNotContain(REASON).contains("motif masqué");
    }

    // ---------------------------------------------------------------- outils

    private static RideReader reader(Role role) {
        UUID caller = role == Role.DRIVER ? DRIVER : UUID.randomUUID();
        return new RideReader(caller, Set.of(role), role == Role.DRIVER ? VEHICLE : null);
    }

    private static StoredRideEvent event(
            long sequence, RideStatus toStatus, UUID actor, String actorRole, Instant occurredAt) {
        return new StoredRideEvent(
                UUID.randomUUID(), UUID.randomUUID(), sequence, RideStatus.DISPATCH_OPERATEUR, toStatus, actor,
                actorRole, occurredAt, NOW);
    }

    /** Course hélée du chauffeur, recopiée au statut {@code ANNULEE} avec son motif. */
    private static StoredRide cancelled() {
        StoredRide ride = StoredRide.hailed(
                UUID.randomUUID(),
                new OpenShift(SHIFT, DRIVER, VEHICLE, NOW, null),
                new GeoPoint(0.1, 0.2),
                null,
                new CurrentFare(UUID.randomUUID(), 500L),
                NOW);
        return new StoredRide(
                ride.id(), ride.origin(), RideStatus.ANNULEE, 5L, 5L, ride.driverId(), ride.vehicleId(),
                ride.shiftId(), ride.pickup(), ride.dropoff(), ride.fareId(), ride.announcedPriceXof(),
                ride.discountXof(), ride.amountDueXof(), ride.paymentMethod(), ride.customer(), ride.priceEstimateId(),
                ride.driverNote(), ride.createdAt(), ride.acceptedAt(), ride.arrivedAt(), ride.startedAt(),
                ride.completedAt(), new StoredRide.Cancellation(DRIVER, Role.DRIVER, REASON, RideStatus.ACCEPTEE, NOW));
    }
}
