package sn.fidju.dispatch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import sn.fidju.dispatch.DispatchOffers.NewOffer;
import sn.fidju.ride.RideAssignment;
import sn.fidju.ride.RideAssignment.AssignmentResult;
import sn.fidju.ride.RideAssignment.DriverAssignment;
import sn.fidju.ride.RideQueries;
import sn.fidju.ride.RideQueries.OfferedPlace;
import sn.fidju.ride.RideQueries.OfferedRide;
import sn.fidju.ride.RideStatus;
import sn.fidju.shared.GeoPoint;

/**
 * Réponses du chauffeur à une proposition (L1-DSP-01, partie 4b), sans base : propositions en mémoire
 * ({@link InMemoryDispatchOffers}), module Courses et attribution simulés. Les verrous, la mise à jour conditionnelle et
 * la transition réelle de la course sont éprouvés par {@code DispatchOfferApiIntegrationTests}. Positions fictives.
 */
class DispatchOfferResponsesTests {

    private static final Instant T0 = Instant.parse("2026-11-22T10:00:00Z");
    private static final Duration TIMEOUT = Duration.ofSeconds(20);

    private static final UUID RIDE = UUID.fromString("0190d0a0-0000-7000-8000-0000000000a1");
    private static final UUID OFFER = UUID.fromString("0190d0a0-0000-7000-8000-0000000000b1");
    private static final UUID DRIVER = UUID.fromString("0190d0a0-0000-7000-8000-00000000d00a");
    private static final UUID OTHER_DRIVER = UUID.fromString("0190d0a0-0000-7000-8000-00000000d00b");
    private static final UUID VEHICLE = UUID.fromString("0190d0a0-0000-7000-8000-0000000007e1");
    private static final UUID OTHER_VEHICLE = UUID.fromString("0190d0a0-0000-7000-8000-0000000007e2");
    private static final UUID SHIFT = UUID.fromString("0190d0a0-0000-7000-8000-0000000005a1");

    /** Horloge réglable. */
    private static final class TestClock extends Clock {
        private Instant now = T0;

        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }

        void advance(Duration duration) {
            now = now.plus(duration);
        }
    }

    private final TestClock clock = new TestClock();
    private final InMemoryDispatchOffers offers = new InMemoryDispatchOffers();
    private final DispatchAttribution attribution = mock(DispatchAttribution.class);
    private final RideAssignment assignment = mock(RideAssignment.class);
    private final RideQueries rideQueries = mock(RideQueries.class);
    private final DispatchRealtime realtime = mock(DispatchRealtime.class);
    private final JsonNode acceptedRide = JsonNodeFactory.instance.objectNode().put("status", "ACCEPTEE");

    private DispatchOfferResponses responses;

    @BeforeEach
    void wire() {
        responses = new DispatchOfferResponses(offers, attribution, assignment, rideQueries, realtime, clock);
        offers.insert(new NewOffer(OFFER, RIDE, DRIVER, VEHICLE, SHIFT, 1, 240, 900, T0, T0.plus(TIMEOUT)));
        when(rideQueries.findOffered(RIDE))
                .thenReturn(Optional.of(new OfferedRide(
                        RIDE,
                        RideStatus.RECHERCHE,
                        new OfferedPlace(new GeoPoint(12.560123, -16.270456), "Lyndiane", null),
                        null,
                        1500,
                        1200,
                        "CASH")));
        when(assignment.assign(eq(RIDE), eq(DRIVER), eq(VEHICLE), eq(SHIFT), any()))
                .thenReturn(DriverAssignment.assigned(acceptedRide));
    }

    private InMemoryDispatchOffers.Stored stored() {
        return offers.rows().get(0);
    }

    // ---------------------------------------------------------------- consultation

    @Test
    void theCurrentOfferIsTheDriversPendingOfferWithTheRideDetailsAndNoCustomerData() {
        clock.advance(Duration.ofSeconds(5));

        DispatchOfferView view = responses.current(DRIVER, VEHICLE).orElseThrow();

        assertThat(view.id()).isEqualTo(OFFER);
        assertThat(view.rideId()).isEqualTo(RIDE);
        assertThat(view.status()).isEqualTo(OfferStatus.PENDING);
        assertThat(view.attempt()).isEqualTo(1);
        assertThat(view.pickup().label()).isEqualTo("Lyndiane");
        assertThat(view.dropoff()).isNull();
        assertThat(view.announcedPriceXof()).isEqualTo(1500L);
        assertThat(view.amountDueXof()).isEqualTo(1200L);
        assertThat(view.paymentMethod()).isEqualTo("CASH");
        assertThat(view.pickupEtaSeconds()).isEqualTo(240);
        assertThat(view.pickupDistanceMeters()).isEqualTo(900);
        assertThat(view.offeredAt()).isEqualTo(T0);
        assertThat(view.expiresAt()).isEqualTo(T0.plus(TIMEOUT));
        assertThat(view.toString()).doesNotContain("Lyndiane").doesNotContain("12.56");
    }

    @Test
    void noCurrentOfferWhenTheDriverHasNoPendingOffer() {
        assertThat(responses.current(OTHER_DRIVER, VEHICLE)).isEmpty();
    }

    @Test
    void anOfferAlreadyClosedIsNotTheCurrentOne() {
        offers.close(OFFER, OfferStatus.DECLINED, T0);

        assertThat(responses.current(DRIVER, VEHICLE)).isEmpty();
    }

    @Test
    void anOfferWhoseDeadlineIsReachedIsNoLongerOffered() {
        clock.advance(TIMEOUT);

        assertThat(responses.current(DRIVER, VEHICLE)).isEmpty();
    }

    @Test
    void anOfferOnAnotherVehicleThanTheCallingTabletIsNotShown() {
        assertThat(responses.current(DRIVER, OTHER_VEHICLE)).isEmpty();
        assertThat(responses.current(DRIVER, null)).isEmpty();
    }

    // ---------------------------------------------------------------- acceptation

    @Test
    void acceptingWithinTheDelayAssignsTheRideToTheDriverAndClosesTheOfferAsAccepted() {
        clock.advance(Duration.ofSeconds(19));
        Instant gesture = T0.plusSeconds(18);

        JsonNode ride = responses.accept(DRIVER, VEHICLE, OFFER, gesture);

        assertThat(ride).isSameAs(acceptedRide);
        verify(assignment).assign(RIDE, DRIVER, VEHICLE, SHIFT, gesture);
        assertThat(stored().status).isEqualTo(OfferStatus.ACCEPTED);
        assertThat(stored().closedAt).isEqualTo(T0.plusSeconds(19));
        assertThat(offers.lockCalls).isEqualTo(1);
        // La course n'est pas proposée à un autre chauffeur.
        verifyNoInteractions(attribution);
        verify(realtime).offerClosed(DRIVER, VEHICLE, OFFER, RIDE, OfferStatus.ACCEPTED);
    }

    @Test
    void acceptingAtTheDeadlineOrAfterIsRefusedAsExpiredAndNothingIsAssigned() {
        clock.advance(TIMEOUT);

        assertThatThrownBy(() -> responses.accept(DRIVER, VEHICLE, OFFER, null))
                .isInstanceOfSatisfying(DispatchException.class, e -> assertThat(e.code())
                        .isEqualTo(DispatchErrorCode.OFFER_EXPIRED));

        verifyNoInteractions(assignment);
        // Laissée en attente : la tâche d'expiration la clôt et propose la course au suivant.
        assertThat(stored().status).isEqualTo(OfferStatus.PENDING);
    }

    @Test
    void acceptingAnOfferTheExpiryTaskAlreadyClosedIsRefusedAsExpired() {
        offers.close(OFFER, OfferStatus.EXPIRED, T0.plus(TIMEOUT));
        clock.advance(TIMEOUT.plusSeconds(1));

        assertThatThrownBy(() -> responses.accept(DRIVER, VEHICLE, OFFER, null))
                .isInstanceOfSatisfying(DispatchException.class, e -> assertThat(e.code())
                        .isEqualTo(DispatchErrorCode.OFFER_EXPIRED));

        verifyNoInteractions(assignment);
    }

    @Test
    void anOfferAlreadyAcceptedDeclinedOrWithdrawnIsAlreadyAnswered() {
        for (OfferStatus status : new OfferStatus[] {OfferStatus.ACCEPTED, OfferStatus.DECLINED, OfferStatus.WITHDRAWN}) {
            InMemoryDispatchOffers local = new InMemoryDispatchOffers();
            local.insert(new NewOffer(OFFER, RIDE, DRIVER, VEHICLE, SHIFT, 1, 240, 900, T0, T0.plus(TIMEOUT)));
            local.close(OFFER, status, T0);
            DispatchOfferResponses answered =
                    new DispatchOfferResponses(local, attribution, assignment, rideQueries, realtime, clock);

            assertThatThrownBy(() -> answered.accept(DRIVER, VEHICLE, OFFER, null))
                    .as("accept sur une proposition %s", status)
                    .isInstanceOfSatisfying(DispatchException.class, e -> assertThat(e.code())
                            .isEqualTo(DispatchErrorCode.OFFER_ALREADY_ANSWERED));
            assertThatThrownBy(() -> answered.decline(DRIVER, VEHICLE, OFFER))
                    .as("decline sur une proposition %s", status)
                    .isInstanceOfSatisfying(DispatchException.class, e -> assertThat(e.code())
                            .isEqualTo(DispatchErrorCode.OFFER_ALREADY_ANSWERED));
        }
        verifyNoInteractions(assignment);
        verifyNoInteractions(attribution);
    }

    @Test
    void anotherDriversOfferIsUnknownForTheCaller() {
        assertThatThrownBy(() -> responses.accept(OTHER_DRIVER, VEHICLE, OFFER, null))
                .isInstanceOfSatisfying(DispatchException.class, e -> assertThat(e.code())
                        .isEqualTo(DispatchErrorCode.RESOURCE_NOT_FOUND));
        assertThatThrownBy(() -> responses.decline(OTHER_DRIVER, VEHICLE, OFFER))
                .isInstanceOfSatisfying(DispatchException.class, e -> assertThat(e.code())
                        .isEqualTo(DispatchErrorCode.RESOURCE_NOT_FOUND));

        verifyNoInteractions(assignment);
        verifyNoInteractions(attribution);
        assertThat(stored().status).isEqualTo(OfferStatus.PENDING);
    }

    @Test
    void anUnknownOfferAndAnOfferOnAnotherVehicleGiveTheSameRefusal() {
        assertThatThrownBy(() -> responses.accept(DRIVER, VEHICLE, UUID.randomUUID(), null))
                .isInstanceOfSatisfying(DispatchException.class, e -> assertThat(e.code())
                        .isEqualTo(DispatchErrorCode.RESOURCE_NOT_FOUND));
        assertThatThrownBy(() -> responses.accept(DRIVER, OTHER_VEHICLE, OFFER, null))
                .isInstanceOfSatisfying(DispatchException.class, e -> assertThat(e.code())
                        .isEqualTo(DispatchErrorCode.RESOURCE_NOT_FOUND));
    }

    @Test
    void whenTheRideIsNoLongerSearchingTheOfferIsWithdrawnAndTheAnswerIsAlreadyAnswered() {
        when(assignment.assign(eq(RIDE), eq(DRIVER), eq(VEHICLE), eq(SHIFT), any()))
                .thenReturn(DriverAssignment.refused(AssignmentResult.RIDE_NOT_SEARCHING));

        assertThatThrownBy(() -> responses.accept(DRIVER, VEHICLE, OFFER, null))
                .isInstanceOfSatisfying(DispatchException.class, e -> assertThat(e.code())
                        .isEqualTo(DispatchErrorCode.OFFER_ALREADY_ANSWERED));

        assertThat(stored().status).isEqualTo(OfferStatus.WITHDRAWN);
        verify(realtime).offerClosed(DRIVER, VEHICLE, OFFER, RIDE, OfferStatus.WITHDRAWN);
    }

    @Test
    void whenTheDriverIsNoLongerAvailableTheAnswerIsConflictAndTheOfferStaysPending() {
        when(assignment.assign(eq(RIDE), eq(DRIVER), eq(VEHICLE), eq(SHIFT), any()))
                .thenReturn(DriverAssignment.refused(AssignmentResult.DRIVER_NOT_AVAILABLE));

        assertThatThrownBy(() -> responses.accept(DRIVER, VEHICLE, OFFER, null))
                .isInstanceOfSatisfying(DispatchException.class, e -> {
                    assertThat(e.code()).isEqualTo(DispatchErrorCode.DRIVER_NOT_AVAILABLE);
                    assertThat(e.code().httpStatus()).isEqualTo(409);
                });

        assertThat(stored().status).isEqualTo(OfferStatus.PENDING);
    }

    // ---------------------------------------------------------------- refus

    @Test
    void decliningClosesTheOfferAndProposesTheRideToTheNextCandidate() {
        clock.advance(Duration.ofSeconds(3));

        DispatchOfferView view = responses.decline(DRIVER, VEHICLE, OFFER);

        assertThat(stored().status).isEqualTo(OfferStatus.DECLINED);
        assertThat(stored().closedAt).isEqualTo(T0.plusSeconds(3));
        verify(attribution).proposeNextAfterDecline(RIDE);
        verify(realtime).offerClosed(DRIVER, VEHICLE, OFFER, RIDE, OfferStatus.DECLINED);
        // La course n'est ni attribuée ni modifiée par le refus lui-même.
        verifyNoInteractions(assignment);
        assertThat(view.id()).isEqualTo(OFFER);
        assertThat(view.status()).isEqualTo(OfferStatus.DECLINED);
        assertThat(view.attempt()).isEqualTo(1);
    }

    @Test
    void decliningAfterTheDeadlineIsRefusedAsExpiredAndTheOfferStaysForTheExpiryTask() {
        clock.advance(TIMEOUT);

        assertThatThrownBy(() -> responses.decline(DRIVER, VEHICLE, OFFER))
                .isInstanceOfSatisfying(DispatchException.class, e -> assertThat(e.code())
                        .isEqualTo(DispatchErrorCode.OFFER_EXPIRED));

        assertThat(stored().status).isEqualTo(OfferStatus.PENDING);
        verify(attribution, never()).proposeNextAfterDecline(any());
    }

    // ---------------------------------------------------------------- rejeu d'une acceptation

    @Test
    void aReplayedAcceptanceReadsTheRideInItsCurrentStateAsSeenByTheDriver() {
        JsonNode current = JsonNodeFactory.instance.objectNode().put("status", "EN_COURSE");
        when(rideQueries.findForDriver(RIDE, DRIVER, VEHICLE)).thenReturn(Optional.of(current));

        assertThat(responses.replayedAcceptance(DRIVER, VEHICLE, OFFER)).isSameAs(current);
    }

    @Test
    void aReplayedAcceptanceIsRefusedWhenTheRideIsNoLongerTheDriversOnThisVehicle() {
        when(rideQueries.findForDriver(RIDE, DRIVER, OTHER_VEHICLE)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> responses.replayedAcceptance(DRIVER, OTHER_VEHICLE, OFFER))
                .isInstanceOfSatisfying(DispatchException.class, e -> assertThat(e.code())
                        .isEqualTo(DispatchErrorCode.RESOURCE_NOT_FOUND));
    }
}
