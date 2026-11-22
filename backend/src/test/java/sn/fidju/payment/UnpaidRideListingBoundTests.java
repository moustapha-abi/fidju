package sn.fidju.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.bind.BindException;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import sn.fidju.driver.OpenShift;
import sn.fidju.driver.ShiftPeriod;
import sn.fidju.driver.ShiftQueries;
import sn.fidju.payment.UnpaidRideViews.UnpaidRideFilter;
import sn.fidju.payment.UnpaidRideViews.UnpaidRidePage;
import sn.fidju.ride.RideQueries;
import sn.fidju.ride.RideQueries.UnpaidRide;
import sn.fidju.ride.RideQueries.UnpaidRideCriteria;
import sn.fidju.ride.RideQueries.UnpaidRidePosition;

/**
 * Borne de séjour de {@code listUnpaidRides} (ADR 0061, décision 9) : une course est listée tant que l'heure du serveur
 * ne dépasse pas {@code fin de course + unpaidRideListingDays × 24 h}, avant les filtres et la pagination ; propriété
 * {@code fidju.payment.unpaid-ride-listing-days}. Courses simulées, sans base.
 */
class UnpaidRideListingBoundTests {

    private static final String PROPERTY = "fidju.payment.unpaid-ride-listing-days";
    private static final Instant NOW = Instant.parse("2026-11-16T12:00:00Z");
    private static final PaymentReader OPERATOR = new PaymentReader(UUID.randomUUID(), Set.of("ROLE_OPERATOR"));
    private static final UUID DRIVER = UUID.randomUUID();
    private static final UUID OTHER_DRIVER = UUID.randomUUID();
    private static final UUID CLOSED_SHIFT = UUID.randomUUID();
    private static final UUID OPEN_SHIFT = UUID.randomUUID();

    @Test
    void theDefaultIsNinetyDays() {
        assertThat(bind(Map.of()).unpaidRideListingDays()).isEqualTo(90);
        assertThat(bind(Map.of(PROPERTY, "30")).unpaidRideListingDays()).isEqualTo(30);
    }

    @Test
    void aValueOutsideOneToThreeHundredSixtyFourStopsTheCoreWithThePropertyName() {
        for (String value : new String[] {"0", "-1", "365", "1000"}) {
            assertThatThrownBy(() -> bind(Map.of(PROPERTY, value)))
                    .as(value)
                    .isInstanceOf(BindException.class)
                    .rootCause()
                    .hasMessageContaining(PROPERTY);
        }
        assertThat(bind(Map.of(PROPERTY, "1")).unpaidRideListingDays()).isEqualTo(1);
        assertThat(bind(Map.of(PROPERTY, "364")).unpaidRideListingDays()).isEqualTo(364);
    }

    @Test
    void aRideEndedEightyNineDaysTwentyThreeHoursAgoIsListedAndOneEndedNinetyDaysAndOneSecondAgoIsNot() {
        UnpaidRide inside = ride(NOW.minus(Duration.ofDays(89)).minus(Duration.ofHours(23)), DRIVER, OPEN_SHIFT);
        UnpaidRide onTheLimit = ride(NOW.minus(Duration.ofDays(90)), DRIVER, OPEN_SHIFT);
        UnpaidRide outside = ride(NOW.minus(Duration.ofDays(90)).minusSeconds(1), DRIVER, OPEN_SHIFT);

        assertThat(ids(service(90, inside, onTheLimit, outside).list(OPERATOR, filter(null, null, null, null), null, 20)))
                .containsExactly(onTheLimit.rideId(), inside.rideId());
    }

    @Test
    void noFilterBringsBackARideThatLeftTheList() {
        UnpaidRide gone = ride(NOW.minus(Duration.ofDays(90)).minusSeconds(1), DRIVER, CLOSED_SHIFT);
        UnpaidRide kept = ride(NOW.minus(Duration.ofDays(10)), DRIVER, CLOSED_SHIFT);
        UnpaidRideService service = service(90, gone, kept);
        Instant longAgo = NOW.minus(Duration.ofDays(400));

        List<UnpaidRideFilter> filters = List.of(
                filter(Boolean.TRUE, null, null, null),
                filter(null, DRIVER, null, null),
                filter(Boolean.TRUE, DRIVER, null, null),
                filter(null, null, longAgo, null),
                filter(null, null, longAgo, NOW),
                filter(null, null, null, NOW),
                filter(null, null, gone.endedAt(), kept.endedAt().plusSeconds(1)));
        for (UnpaidRideFilter filter : filters) {
            assertThat(ids(service.list(OPERATOR, filter, null, 20))).as(filter.toString()).containsExactly(kept.rideId());
        }
    }

    @Test
    void theBoundAppliesThroughThePagination() {
        List<UnpaidRide> all = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            // Six courses sorties (de 91 jours à un peu moins), six listées (la plus ancienne il y a 90 jours pile).
            Instant end = i < 6
                    ? NOW.minus(Duration.ofDays(91)).plusSeconds(i * 3600L).minusSeconds(1)
                    : NOW.minus(Duration.ofDays(90)).plusSeconds((i - 6) * 3600L);
            all.add(ride(end, DRIVER, OPEN_SHIFT));
        }
        UnpaidRideService service = service(90, all.toArray(UnpaidRide[]::new));
        List<UUID> expected = all.subList(6, 12).stream().map(UnpaidRide::rideId).toList();

        for (int limit : new int[] {1, 2, 4, 20}) {
            List<UUID> served = new ArrayList<>();
            String cursor = null;
            for (int guard = 0; guard < 50; guard++) {
                UnpaidRidePage page = service.list(OPERATOR, filter(null, null, null, null), cursor, limit);
                served.addAll(ids(page));
                cursor = page.nextCursor();
                if (cursor == null) {
                    break;
                }
            }
            assertThat(served).as("limite " + limit).containsExactlyElementsOf(expected);
        }
    }

    /** Un curseur posé avant la borne ne rend pas les courses sorties depuis : la borne est évaluée à chaque requête. */
    @Test
    void aCursorDoesNotBringBackRidesThatLeftTheListSinceThePreviousPage() {
        UnpaidRide first = ride(NOW.minus(Duration.ofDays(90)).plusSeconds(10), DRIVER, OPEN_SHIFT);
        UnpaidRide second = ride(NOW.minus(Duration.ofDays(90)).plusSeconds(20), DRIVER, OPEN_SHIFT);
        Instant[] now = {NOW};
        UnpaidRideService service = new UnpaidRideService(
                new FakeRides(List.of(first, second)),
                new FakeShifts(),
                noPayment(),
                new Clock() {
                    @Override
                    public Instant instant() {
                        return now[0];
                    }

                    @Override
                    public java.time.ZoneId getZone() {
                        return ZoneOffset.UTC;
                    }

                    @Override
                    public Clock withZone(java.time.ZoneId zone) {
                        return this;
                    }
                },
                new UnpaidRideListingProperties(90),
                mock(PaymentDiscrepancyReadTrace.class));

        UnpaidRidePage page = service.list(OPERATOR, filter(null, null, null, null), null, 1);
        assertThat(ids(page)).containsExactly(first.rideId());
        // Vingt-cinq secondes plus tard, la seconde course (fin il y a 90 jours moins 20 s) est sortie à son tour.
        now[0] = NOW.plusSeconds(25);
        assertThat(ids(service.list(OPERATOR, filter(null, null, null, null), page.nextCursor(), 1))).isEmpty();
    }

    @Test
    void aChangedValueIsTakenIntoAccount() {
        UnpaidRide fortyDaysOld = ride(NOW.minus(Duration.ofDays(40)), DRIVER, OPEN_SHIFT);
        UnpaidRide hundredDaysOld = ride(NOW.minus(Duration.ofDays(100)), DRIVER, OPEN_SHIFT);
        UnpaidRide threeSixtyDaysOld = ride(NOW.minus(Duration.ofDays(360)), DRIVER, OPEN_SHIFT);
        UnpaidRide[] rides = {fortyDaysOld, hundredDaysOld, threeSixtyDaysOld};
        UnpaidRideFilter none = filter(null, null, null, null);

        assertThat(ids(service(30, rides).list(OPERATOR, none, null, 20))).isEmpty();
        assertThat(ids(service(45, rides).list(OPERATOR, none, null, 20))).containsExactly(fortyDaysOld.rideId());
        assertThat(ids(service(364, rides).list(OPERATOR, none, null, 20)))
                .containsExactly(threeSixtyDaysOld.rideId(), hundredDaysOld.rideId(), fortyDaysOld.rideId());
    }

    @Test
    void aValueOtherThanNinetyIsWarnedAtStartupWithThePrivacyReminder() {
        assertThat(UnpaidRideListingProperties.warningFor(90)).isNull();
        String warning = UnpaidRideListingProperties.warningFor(30);
        assertThat(warning)
                .contains("fidju.payment.unpaid-ride-listing-days")
                .contains("30 jours")
                .contains("politique de confidentialité")
                .contains("registre des traitements");

        Logger logger = (Logger) LoggerFactory.getLogger(UnpaidRideService.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            service(90);
            assertThat(appender.list).isEmpty();
            service(30);
            assertThat(appender.list).hasSize(1);
            assertThat(appender.list.get(0).getLevel()).isEqualTo(Level.WARN);
            assertThat(appender.list.get(0).getFormattedMessage()).isEqualTo(warning);
        } finally {
            logger.detachAppender(appender);
        }
    }

    // ---------------------------------------------------------------- outils

    private static UnpaidRideListingProperties bind(Map<String, String> values) {
        return new Binder(new MapConfigurationPropertySource(values))
                .bindOrCreate("fidju.payment", Bindable.of(UnpaidRideListingProperties.class));
    }

    private static UnpaidRideService service(int days, UnpaidRide... rides) {
        return new UnpaidRideService(
                new FakeRides(List.of(rides)),
                new FakeShifts(),
                noPayment(),
                Clock.fixed(NOW, ZoneOffset.UTC),
                new UnpaidRideListingProperties(days),
                mock(PaymentDiscrepancyReadTrace.class));
    }

    private static PaymentRepository noPayment() {
        return new PaymentRepository(null) {
            @Override
            Map<UUID, StoredPayment> findLastOfRides(Collection<UUID> rideIds) {
                return Map.of();
            }
        };
    }

    private static UnpaidRideFilter filter(Boolean overdue, UUID driverId, Instant from, Instant to) {
        return new UnpaidRideFilter(overdue, driverId, null, null, from, to);
    }

    private static List<UUID> ids(UnpaidRidePage page) {
        return page.items().stream()
                .map(item -> UUID.fromString(item.ride().get("id").asText()))
                .toList();
    }

    private static UnpaidRide ride(Instant endedAt, UUID driver, UUID shift) {
        UUID id = UUID.randomUUID();
        return new UnpaidRide(
                id, "CASH", shift, endedAt, null, JsonNodeFactory.instance.objectNode().put("id", id.toString()));
    }

    /** Courses simulées : les critères {@code from} (inclus) et {@code to} (exclu) et la position sont appliqués. */
    private record FakeRides(List<UnpaidRide> all) implements RideQueries {

        @Override
        public List<UnpaidRide> findUnpaidRides(UnpaidRideCriteria criteria, UnpaidRidePosition after, int limit) {
            Comparator<UnpaidRidePosition> order = Comparator.comparing(UnpaidRidePosition::endedAt)
                    .thenComparing(p -> p.rideId().toString());
            return all.stream()
                    .filter(r -> criteria.from() == null || !r.endedAt().isBefore(criteria.from()))
                    .filter(r -> criteria.to() == null || r.endedAt().isBefore(criteria.to()))
                    .filter(r -> after == null || order.compare(r.position(), after) > 0)
                    .sorted(Comparator.comparing(UnpaidRide::position, order))
                    .limit(limit)
                    .toList();
        }

        @Override
        public Optional<RideSearch> findSearch(UUID rideId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<RideParties> findParties(UUID rideId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<OfferedRide> findOffered(UUID rideId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<JsonNode> findForDriver(UUID rideId, UUID driverId, UUID vehicleId) {
            throw new UnsupportedOperationException();
        }
    }

    /** Un service ouvert et un service fermé, les deux du chauffeur {@link #DRIVER}. */
    private static final class FakeShifts implements ShiftQueries {

        @Override
        public Optional<ShiftPeriod> findShift(UUID shiftId) {
            Instant end = shiftId.equals(CLOSED_SHIFT) ? Instant.parse("2026-01-01T18:00:00Z") : null;
            return Optional.of(new ShiftPeriod(
                    shiftId, DRIVER, UUID.randomUUID(), Instant.parse("2026-01-01T06:00:00Z"), end));
        }

        @Override
        public List<ShiftPeriod> openShifts() {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<OpenShift> lockOpenShiftOfDriver(UUID driverId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<ShiftPeriod> lockShift(UUID shiftId) {
            throw new UnsupportedOperationException();
        }
    }
}
