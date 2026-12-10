package sn.fidju.driver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.ObjectProvider;
import sn.fidju.driver.ShiftCollections.CashCollection;
import sn.fidju.driver.ShiftRideStatistics.ShiftRideCounts;
import sn.fidju.driver.ShiftViews.RidesByOrigin;
import sn.fidju.driver.ShiftViews.Shift;
import sn.fidju.driver.ShiftViews.ShiftSummary;
import sn.fidju.driver.ShiftViews.VehicleSummary;
import sn.fidju.fleet.FleetService;
import sn.fidju.fleet.Vehicle;
import sn.fidju.fleet.VehicleStatus;

/**
 * Récapitulatif d'un service ({@code ShiftSummary}, L1-DRV-01) sans base ni contexte Spring : calcul des compteurs et
 * des montants, espèces à remettre égales au montant attendu de la remise (ADR 0012), périmètre du lecteur
 * ({@code getShiftSummary}). Les SPI des modules Courses et Paiement sont simulées.
 */
class ShiftSummariesTests {

    private static final UUID SHIFT = UUID.fromString("0190d0a0-0000-7000-8000-00000000b501");
    private static final UUID DRIVER = UUID.fromString("5d1f0a8e-0000-4000-8000-00000000b502");
    private static final UUID OTHER_DRIVER = UUID.fromString("5d1f0a8e-0000-4000-8000-00000000b503");
    private static final UUID VEHICLE = UUID.fromString("0190d0a0-0000-7000-8000-00000000b504");
    private static final UUID OTHER_VEHICLE = UUID.fromString("0190d0a0-0000-7000-8000-00000000b505");
    private static final UUID RIDE = UUID.fromString("0190d0a0-0000-7000-8000-00000000b507");
    private static final UUID HANDOVER = UUID.fromString("0190d0a0-0000-7000-8000-00000000b506");
    private static final Instant STARTED_AT = Instant.parse("2026-11-05T06:00:00Z");
    private static final Instant CLOSED_AT = Instant.parse("2026-11-05T18:00:00.123Z");

    private ShiftRepository shifts;
    private CashHandoverRepository handovers;
    private ShiftRideStatistics rides;
    private ShiftCollections collections;
    private ShiftSummaries summaries;
    private Map<UUID, UUID> activeRides = Map.of();

    @BeforeEach
    void summaries() {
        shifts = mock(ShiftRepository.class);
        handovers = mock(CashHandoverRepository.class);
        rides = mock(ShiftRideStatistics.class);
        collections = mock(ShiftCollections.class);
        FleetService fleet = mock(FleetService.class);
        when(fleet.getVehicle(VEHICLE)).thenReturn(new Vehicle(
                VEHICLE, "ZG-001", "T01", "Modèle fictif", 3, 1_000L, VehicleStatus.ACTIVE, null, STARTED_AT));
        activeRides = Map.of();
        DriverRideActivity activity = new DriverRideActivity() {
            @Override
            public boolean hasActiveRide(UUID driverId) {
                return activeRides.containsKey(driverId);
            }

            @Override
            public Map<UUID, UUID> activeRides(Collection<UUID> driverIds) {
                return activeRides;
            }
        };
        @SuppressWarnings("unchecked")
        ObjectProvider<DriverRideActivity> activities = mock(ObjectProvider.class);
        when(activities.orderedStream()).thenAnswer(invocation -> Stream.of(activity));
        summaries = new ShiftSummaries(
                shifts, handovers, rides, collections, fleet, new ShiftCurrentRides(activities));
    }

    // ---------------------------------------------------------------- calcul

    /** {@code rideCount} est la somme des trois origines ; chaque compteur est repris tel quel. */
    @Test
    void theSummaryAddsTheThreeOriginsAndKeepsEachCounter() {
        Shift shift = shiftView();

        ShiftSummary summary = ShiftSummary.of(shift, new ShiftRideCounts(2, 3, 4, 1, 2), 1_400L, 500L, HANDOVER);

        assertThat(summary).isEqualTo(new ShiftSummary(
                shift, 9, new RidesByOrigin(2, 3, 4), 1, 1_400L, 500L, 2, HANDOVER));
    }

    @Test
    void aShiftWithoutRideHasEveryCounterAtZero() {
        ShiftSummary summary = ShiftSummary.of(shiftView(), ShiftRideCounts.NONE, 0L, 0L, null);

        assertThat(summary.rideCount()).isZero();
        assertThat(summary.ridesByOrigin()).isEqualTo(new RidesByOrigin(0, 0, 0));
        assertThat(summary.cancelledRideCount()).isZero();
        assertThat(summary.unpaidRideCount()).isZero();
        assertThat(summary.cashCollectedXof()).isZero();
        assertThat(summary.mobileMoneyCollectedXof()).isZero();
        assertThat(summary.cashHandoverId()).isNull();
    }

    @Test
    void negativeAmountsOrCountersAreRefused() {
        assertThatThrownBy(() -> ShiftSummary.of(shiftView(), ShiftRideCounts.NONE, -1L, 0L, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ShiftSummary.of(shiftView(), ShiftRideCounts.NONE, 0L, -1L, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ShiftRideCounts(-1, 0, 0, 0, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ShiftRideCounts(0, -1, 0, 0, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ShiftRideCounts(0, 0, -1, 0, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ShiftRideCounts(0, 0, 0, -1, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ShiftRideCounts(0, 0, 0, 0, -1)).isInstanceOf(IllegalArgumentException.class);
    }

    /** Jamais de troncature silencieuse d'un compteur. */
    @Test
    void anOverflowingRideCountFails() {
        assertThatThrownBy(() -> new ShiftRideCounts(Integer.MAX_VALUE, 1, 0, 0, 0).completedRideCount())
                .isInstanceOf(ArithmeticException.class);
    }

    // ---------------------------------------------------------------- espèces à remettre (ADR 0012)

    /**
     * Avec une remise, les espèces à remettre sont son montant attendu, recalculé à chaque encaissement tant qu'elle
     * attend sa validation : aucun second calcul.
     */
    @Test
    void withAHandoverTheCashToHandOverIsItsExpectedAmount() {
        CashHandoverEntity handover = handover(new CashCollection(2, 900L, 850L));

        assertThat(summaries.cashToHandOver(SHIFT, handover)).isEqualTo(900L);
        verify(collections, never()).cashOf(any());
    }

    /** Service ouvert, sans remise : le même calcul que celui qui fixera le montant attendu à la fermeture. */
    @Test
    void withoutAHandoverTheCashToHandOverIsTheExpectedAmountOfTheSameCalculation() {
        when(collections.cashOf(SHIFT)).thenReturn(new CashCollection(3, 1_400L, 1_350L));

        assertThat(summaries.cashToHandOver(SHIFT, null)).isEqualTo(1_400L);
    }

    @Test
    void theClosingSummaryGivesTheHandoverItsCashTheRidesAndTheMobileMoney() {
        ShiftEntity shift = openShift(DRIVER, VEHICLE);
        shift.close(CLOSED_AT, 1_010L, null);
        CashHandoverEntity handover = handover(new CashCollection(1, 400L, 400L));
        when(rides.countsOf(SHIFT)).thenReturn(new ShiftRideCounts(0, 1, 2, 1, 1));
        when(collections.mobileMoneyOf(SHIFT)).thenReturn(500L);

        ShiftSummary summary = summaries.summaryOf(shift, handover);

        assertThat(summary.shift().id()).isEqualTo(SHIFT);
        assertThat(summary.shift().status()).isEqualTo(ShiftStatus.CLOSED);
        assertThat(summary.shift().vehicle()).isEqualTo(new VehicleSummary(VEHICLE, "ZG-001", "T01"));
        assertThat(summary.rideCount()).isEqualTo(3);
        assertThat(summary.ridesByOrigin()).isEqualTo(new RidesByOrigin(0, 1, 2));
        assertThat(summary.cancelledRideCount()).isEqualTo(1);
        assertThat(summary.unpaidRideCount()).isEqualTo(1);
        assertThat(summary.cashCollectedXof()).isEqualTo(400L);
        assertThat(summary.mobileMoneyCollectedXof()).isEqualTo(500L);
        assertThat(summary.cashHandoverId()).isEqualTo(HANDOVER);
    }

    @Test
    void theClosingSummaryNeverDesignatesARideEvenIfTheDriverStillHasOne() {
        ShiftEntity shift = openShift(DRIVER, VEHICLE);
        shift.close(CLOSED_AT, 1_010L, null);
        activeRides = Map.of(DRIVER, RIDE);
        when(rides.countsOf(SHIFT)).thenReturn(ShiftRideCounts.NONE);

        ShiftSummary summary = summaries.summaryOf(shift, handover(CashCollection.NONE));

        assertThat(summary.shift().currentRideId()).isNull();
    }

    // ---------------------------------------------------------------- lecture (getShiftSummary)

    @Test
    void anOpenShiftSummaryFollowsTheRuleOfTheCurrentShift() {
        when(shifts.findById(SHIFT)).thenReturn(Optional.of(openShift(DRIVER, VEHICLE)));
        when(handovers.findByShiftId(SHIFT)).thenReturn(Optional.empty());
        when(rides.countsOf(SHIFT)).thenReturn(ShiftRideCounts.NONE);
        when(collections.cashOf(SHIFT)).thenReturn(CashCollection.NONE);
        activeRides = Map.of(DRIVER, RIDE);

        ShiftSummary summary = summaries.find(SHIFT, driver(DRIVER, VEHICLE)).orElseThrow();

        assertThat(summary.shift().currentRideId()).isEqualTo(RIDE);
    }

    @Test
    void anOpenShiftSummaryWithoutActiveRideHasNoCurrentRide() {
        when(shifts.findById(SHIFT)).thenReturn(Optional.of(openShift(DRIVER, VEHICLE)));
        when(handovers.findByShiftId(SHIFT)).thenReturn(Optional.empty());
        when(rides.countsOf(SHIFT)).thenReturn(ShiftRideCounts.NONE);
        when(collections.cashOf(SHIFT)).thenReturn(CashCollection.NONE);

        ShiftSummary summary = summaries.find(SHIFT, driver(DRIVER, VEHICLE)).orElseThrow();

        assertThat(summary.shift().currentRideId()).isNull();
    }

    @Test
    void anOpenShiftHasNoHandover() {
        when(shifts.findById(SHIFT)).thenReturn(Optional.of(openShift(DRIVER, VEHICLE)));
        when(handovers.findByShiftId(SHIFT)).thenReturn(Optional.empty());
        when(rides.countsOf(SHIFT)).thenReturn(ShiftRideCounts.NONE);
        when(collections.cashOf(SHIFT)).thenReturn(new CashCollection(1, 500L, 500L));

        ShiftSummary summary = summaries.find(SHIFT, driver(DRIVER, VEHICLE)).orElseThrow();

        assertThat(summary.shift().status()).isEqualTo(ShiftStatus.OPEN);
        assertThat(summary.cashHandoverId()).isNull();
        assertThat(summary.cashCollectedXof()).isEqualTo(500L);
    }

    @Test
    void anUnknownShiftIsNotFound() {
        when(shifts.findById(SHIFT)).thenReturn(Optional.empty());

        assertThat(summaries.find(SHIFT, backOffice("ROLE_ADMIN"))).isEmpty();
        verifyNoInteractions(rides, collections, handovers);
    }

    /** Service d'un autre chauffeur : même réponse qu'un service inconnu, rien n'est lu. */
    @Test
    void aDriverDoesNotSeeTheShiftOfAnotherDriver() {
        when(shifts.findById(SHIFT)).thenReturn(Optional.of(openShift(OTHER_DRIVER, VEHICLE)));

        assertThat(summaries.find(SHIFT, driver(DRIVER, VEHICLE))).isEmpty();
        verifyNoInteractions(rides, collections, handovers);
    }

    /** Règle « Tablette appelante » : son propre service, mais sur un autre véhicule, ou depuis une tablette libre. */
    @Test
    void aDriverOnlySeesHisShiftFromTheTabletOfItsVehicle() {
        when(shifts.findById(SHIFT)).thenReturn(Optional.of(openShift(DRIVER, VEHICLE)));

        assertThat(summaries.find(SHIFT, driver(DRIVER, OTHER_VEHICLE))).isEmpty();
        assertThat(summaries.find(SHIFT, driver(DRIVER, null))).isEmpty();
        verifyNoInteractions(rides, collections, handovers);
    }

    @ParameterizedTest
    @ValueSource(strings = {"ROLE_FLEET_MANAGER", "ROLE_ADMIN"})
    void theBackOfficeSeesEveryShift(String authority) {
        when(shifts.findById(SHIFT)).thenReturn(Optional.of(openShift(OTHER_DRIVER, VEHICLE)));
        when(handovers.findByShiftId(SHIFT)).thenReturn(Optional.empty());
        when(rides.countsOf(SHIFT)).thenReturn(ShiftRideCounts.NONE);
        when(collections.cashOf(SHIFT)).thenReturn(CashCollection.NONE);

        assertThat(summaries.find(SHIFT, backOffice(authority))).isPresent();
    }

    @Test
    void theReaderPerimeterOfAShift() {
        assertThat(driver(DRIVER, VEHICLE).canReadShift(DRIVER, VEHICLE)).isTrue();
        assertThat(driver(DRIVER, VEHICLE).canReadShift(OTHER_DRIVER, VEHICLE)).isFalse();
        assertThat(driver(DRIVER, VEHICLE).canReadShift(DRIVER, OTHER_VEHICLE)).isFalse();
        assertThat(driver(DRIVER, null).canReadShift(DRIVER, VEHICLE)).isFalse();
        assertThat(backOffice("ROLE_FLEET_MANAGER").canReadShift(OTHER_DRIVER, OTHER_VEHICLE)).isTrue();
    }

    // ---------------------------------------------------------------- outils

    private static ShiftEntity openShift(UUID driver, UUID vehicle) {
        return ShiftEntity.of(SHIFT, driver, vehicle, STARTED_AT, 1_000L, null);
    }

    private static CashHandoverEntity handover(CashCollection cash) {
        return CashHandoverEntity.pending(HANDOVER, SHIFT, DRIVER, cash, CLOSED_AT);
    }

    private static Shift shiftView() {
        return new Shift(SHIFT, DRIVER, new VehicleSummary(VEHICLE, "ZG-001", null), ShiftStatus.CLOSED, STARTED_AT,
                CLOSED_AT, 1_000L, 1_010L, null, false, null);
    }

    private static CashHandoverReader driver(UUID driver, UUID callingVehicle) {
        return CashHandoverReader.of(driver, Set.of("ROLE_DRIVER"), callingVehicle);
    }

    private static CashHandoverReader backOffice(String authority) {
        return CashHandoverReader.of(UUID.randomUUID(), Set.of(authority), null);
    }
}
