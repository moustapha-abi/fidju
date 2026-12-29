package sn.fidju.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import java.time.Clock;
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
import sn.fidju.driver.OpenShift;
import sn.fidju.driver.ShiftPeriod;
import sn.fidju.driver.ShiftQueries;
import sn.fidju.payment.UnpaidRideViews.UnpaidRideFilter;
import sn.fidju.payment.UnpaidRideViews.UnpaidRidePage;
import sn.fidju.payment.UnpaidRideViews.UnpaidRideView;
import sn.fidju.ride.RideQueries;
import sn.fidju.ride.RideQueries.UnpaidRide;
import sn.fidju.ride.RideQueries.UnpaidRideCriteria;
import sn.fidju.ride.RideQueries.UnpaidRidePosition;
import sn.fidju.shared.PhoneNumber;

/**
 * Pagination de {@code listUnpaidRides} quand le filtre {@code overdue} écarte des courses après leur lecture : lectures
 * par lots, curseur posé sur la dernière course servie, aucune course perdue ni servie deux fois, service lu une fois
 * par page. Courses, services et paiements simulés, sans base.
 */
class UnpaidRideServiceTests {

    private static final Instant T0 = Instant.parse("2026-11-05T09:00:00Z");
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-11-06T09:00:00Z"), ZoneOffset.UTC);
    private static final PaymentReader OPERATOR = new PaymentReader(UUID.randomUUID(), Set.of("ROLE_OPERATOR"));

    private static final UUID OPEN_SHIFT = UUID.randomUUID();
    private static final UUID CLOSED_SHIFT = UUID.randomUUID();

    /** 250 courses en espèces ; une sur sept est sur le service fermé, donc en retard. */
    private final List<UnpaidRide> all = new ArrayList<>();

    private final FakeRides rides = new FakeRides();
    private final FakeShifts shifts = new FakeShifts();
    private final UnpaidRideService service;

    UnpaidRideServiceTests() {
        for (int i = 0; i < 250; i++) {
            UUID id = UUID.randomUUID();
            all.add(new UnpaidRide(
                    id,
                    "CASH",
                    i % 7 == 0 ? CLOSED_SHIFT : OPEN_SHIFT,
                    T0.plusSeconds(i),
                    null,
                    JsonNodeFactory.instance.objectNode().put("id", id.toString())));
        }
        PaymentRepository noPayment = new PaymentRepository(null) {
            @Override
            Map<UUID, StoredPayment> findLastOfRides(Collection<UUID> rideIds) {
                return Map.of();
            }
        };
        service = new UnpaidRideService(
                rides,
                shifts,
                noPayment,
                CLOCK,
                UnpaidRideListingBoundTests.listingDays(90),
                mock(PaymentDiscrepancyReadTrace.class));
    }

    @Test
    void overdueRidesArePaginatedAcrossSeveralReadsWithoutGapNorDuplicate() {
        List<UUID> expected = all.stream()
                .filter(r -> CLOSED_SHIFT.equals(r.shiftId()))
                .map(UnpaidRide::rideId)
                .toList();

        List<UUID> served = readAll(Boolean.TRUE, 3);

        assertThat(served).containsExactlyElementsOf(expected);
        // Lots de 100 courses : la page qui traverse un lot en lit un second.
        assertThat(rides.limits).allMatch(limit -> limit == UnpaidRideService.SCAN_BATCH);
    }

    @Test
    void ridesWithinTheDelayArePaginatedToo() {
        List<UUID> expected = all.stream()
                .filter(r -> OPEN_SHIFT.equals(r.shiftId()))
                .map(UnpaidRide::rideId)
                .toList();

        assertThat(readAll(Boolean.FALSE, 50)).containsExactlyElementsOf(expected);
    }

    /** Sans filtre overdue, une seule lecture de la taille de la page plus une course, pour savoir s'il y a une suite. */
    @Test
    void withoutTheOverdueFilterEachPageIsASingleRead() {
        List<UUID> served = readAll(null, 20);

        assertThat(served).containsExactlyElementsOf(all.stream().map(UnpaidRide::rideId).toList());
        assertThat(rides.limits).allMatch(limit -> limit == 21);
        assertThat(rides.limits).hasSize(13);
    }

    /** Le service d'une course en espèces est lu une fois par page, quel que soit le nombre de ses courses. */
    @Test
    void eachShiftIsReadOncePerPage() {
        UnpaidRidePage page = service.list(OPERATOR, filter(null), null, 100);

        assertThat(page.items()).hasSize(100);
        assertThat(page.items().stream().filter(UnpaidRideView::overdue)).hasSize(15);
        assertThat(shifts.reads).isEqualTo(2);
    }

    @Test
    void anInvalidLimitIsRefusedBeforeAnyRead() {
        assertThatThrownBy(() -> service.list(OPERATOR, filter(null), null, 0))
                .isInstanceOf(PaymentException.class)
                .extracting(e -> ((PaymentException) e).field())
                .isEqualTo("limit");
        assertThat(rides.limits).isEmpty();
    }

    private List<UUID> readAll(Boolean overdue, int limit) {
        List<UUID> served = new ArrayList<>();
        String cursor = null;
        for (int guard = 0; guard < 1000; guard++) {
            UnpaidRidePage page = service.list(OPERATOR, filter(overdue), cursor, limit);
            assertThat(page.items()).hasSizeLessThanOrEqualTo(limit);
            page.items().forEach(item -> {
                if (overdue != null) {
                    assertThat(item.overdue()).isEqualTo(overdue);
                }
                served.add(UUID.fromString(item.ride().get("id").asText()));
            });
            if (page.nextCursor() == null) {
                return served;
            }
            assertThat(page.items()).hasSize(limit);
            cursor = page.nextCursor();
        }
        throw new AssertionError("Pagination sans fin.");
    }

    private static UnpaidRideFilter filter(Boolean overdue) {
        return new UnpaidRideFilter(overdue, null, null, null, null, null);
    }

    /** Courses non payées simulées, triées par heure de fin puis identifiant, comme le module Courses. */
    private final class FakeRides implements RideQueries {

        private final List<Integer> limits = new ArrayList<>();

        private final Comparator<UnpaidRidePosition> order = Comparator.comparing(UnpaidRidePosition::endedAt)
                .thenComparing(p -> p.rideId().toString());

        @Override
        public List<UnpaidRide> findUnpaidRides(UnpaidRideCriteria criteria, UnpaidRidePosition after, int limit) {
            limits.add(limit);
            return all.stream()
                    .sorted(Comparator.comparing(UnpaidRide::position, order))
                    .filter(r -> after == null || order.compare(r.position(), after) > 0)
                    .limit(limit)
                    .toList();
        }

        @Override
        public Optional<ReceiptRide> findReceiptRide(UUID rideId) {
            throw new UnsupportedOperationException();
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
        public Optional<PhoneNumber> findReceiptRecipient(UUID rideId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<PhoneNumber> findOperatorCustomerPhone(UUID rideId) {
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

    /** Un service ouvert et un service fermé. */
    private static final class FakeShifts implements ShiftQueries {

        private int reads;

        @Override
        public Optional<ShiftPeriod> findShift(UUID shiftId) {
            reads++;
            Instant end = shiftId.equals(CLOSED_SHIFT) ? Instant.parse("2026-11-05T18:00:00Z") : null;
            return Optional.of(new ShiftPeriod(
                    shiftId, UUID.randomUUID(), UUID.randomUUID(), Instant.parse("2026-11-05T06:00:00Z"), end));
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
