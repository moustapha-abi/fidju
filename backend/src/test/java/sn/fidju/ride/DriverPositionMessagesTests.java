package sn.fidju.ride;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static sn.fidju.ride.DriverPositionRulesTests.ride;
import static sn.fidju.ride.DriverPositionRulesTests.update;

import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import sn.fidju.shared.GeoPoint;
import sn.fidju.shared.RealtimeMessage;
import sn.fidju.shared.TestRealtimePublishers;
import sn.fidju.tracking.RoutingService;
import sn.fidju.tracking.RoutingService.RouteEstimate;
import sn.fidju.tracking.RoutingUnavailableException;
import sn.fidju.tracking.VehiclePositionUpdate;

/**
 * {@code DRIVER_POSITION} ({@code docs/api/websocket.md}, section 3.5), sans base ni réseau : course active lue par un
 * faux dépôt, itinéraire par un faux {@link RoutingService}, courtier simulé. Couvre la destination, le contenu minimal,
 * le temps d'arrivée (de {@code ACCEPTEE} à {@code SUR_PLACE} seulement, nul si l'itinéraire n'est pas calculable sans
 * retenir la position) et l'absence de publication hors course active. Données fictives.
 */
class DriverPositionMessagesTests {

    private static final Instant NOW = Instant.parse("2026-11-20T09:05:00Z");
    private static final UUID VEHICLE = UUID.fromString("0190d0a0-0000-7000-8000-0000000007a1");
    private static final UUID SHIFT = UUID.fromString("0190d0a0-0000-7000-8000-0000000007b1");
    private static final Instant ACCEPTED_AT = Instant.parse("2026-11-20T09:00:00Z");

    private final SimpMessagingTemplate broker = mock(SimpMessagingTemplate.class);
    private final RideRepository rides = mock(RideRepository.class);
    private final List<GeoPoint[]> routed = new ArrayList<>();
    private RoutingService routing = (from, to) -> {
        routed.add(new GeoPoint[] {from, to});
        return new RouteEstimate(120, 700);
    };

    private final ObjectMapper mapper = JsonMapper.builder()
            .addModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
            .build();

    private DriverPositionMessages messages() {
        return new DriverPositionMessages(
                rides,
                (from, to) -> routing.route(from, to),
                TestRealtimePublishers.of(broker, Clock.fixed(NOW, ZoneOffset.UTC)));
    }

    @ParameterizedTest
    @EnumSource(value = RideStatus.class, names = {"ACCEPTEE", "SUR_PLACE"})
    void thePositionCarriesThePickupEtaFromAcceptedToOnTheSpot(RideStatus status) throws Exception {
        StoredRide ride = ride(status, VEHICLE, SHIFT, ACCEPTED_AT);
        when(rides.findActiveOfShift(SHIFT)).thenReturn(Optional.of(ride));
        VehiclePositionUpdate update = update(VEHICLE, SHIFT, 30);

        messages().onVehiclePosition(update);

        JsonNode data = sentOn(ride.id());
        assertThat(data.get("pickupEtaSeconds").asInt()).isEqualTo(120);
        // Itinéraire de la position du véhicule au départ de la course.
        assertThat(routed).hasSize(1);
        assertThat(routed.get(0)[0]).isEqualTo(update.point());
        assertThat(routed.get(0)[1]).isEqualTo(ride.pickup().point());
    }

    @Test
    void theEtaIsNullAndNotComputedOnceTheRideIsUnderWay() throws Exception {
        StoredRide ride = ride(RideStatus.EN_COURSE, VEHICLE, SHIFT, ACCEPTED_AT);
        when(rides.findActiveOfShift(SHIFT)).thenReturn(Optional.of(ride));

        messages().onVehiclePosition(update(VEHICLE, SHIFT, 30));

        JsonNode data = sentOn(ride.id());
        assertThat(data.has("pickupEtaSeconds")).isTrue();
        assertThat(data.get("pickupEtaSeconds").isNull()).isTrue();
        assertThat(routed).isEmpty();
    }

    /** Course annulée pendant le calcul d'itinéraire : relue avant l'envoi, aucune position publiée. */
    @Test
    void nothingIsPublishedWhenTheRideEndsDuringTheRouteComputation() {
        StoredRide ride = ride(RideStatus.ACCEPTEE, VEHICLE, SHIFT, ACCEPTED_AT);
        when(rides.findActiveOfShift(SHIFT)).thenReturn(Optional.of(ride), Optional.empty());

        messages().onVehiclePosition(update(VEHICLE, SHIFT, 30));

        assertThat(routed).hasSize(1);
        verify(broker, never()).convertAndSend(anyString(), any(Object.class));
    }

    /** Course passée à EN_COURSE pendant le calcul d'itinéraire : la position part, sans temps d'arrivée. */
    @Test
    void theEtaIsDroppedWhenTheRideStartsDuringTheRouteComputation() throws Exception {
        StoredRide onTheSpot = ride(RideStatus.SUR_PLACE, VEHICLE, SHIFT, ACCEPTED_AT);
        StoredRide started = new StoredRide(
                onTheSpot.id(), onTheSpot.origin(), RideStatus.EN_COURSE, 5L, 5L, onTheSpot.driverId(),
                onTheSpot.vehicleId(), onTheSpot.shiftId(), onTheSpot.pickup(), onTheSpot.dropoff(), onTheSpot.fareId(),
                onTheSpot.announcedPriceXof(), onTheSpot.discountXof(), onTheSpot.amountDueXof(),
                onTheSpot.paymentMethod(), onTheSpot.customer(), onTheSpot.priceEstimateId(), onTheSpot.driverNote(),
                onTheSpot.createdAt(), onTheSpot.acceptedAt(), onTheSpot.arrivedAt(), ACCEPTED_AT.plusSeconds(20),
                onTheSpot.completedAt(), null, null, onTheSpot.passengerId());
        when(rides.findActiveOfShift(SHIFT)).thenReturn(Optional.of(onTheSpot), Optional.of(started));

        messages().onVehiclePosition(update(VEHICLE, SHIFT, 30));

        assertThat(routed).hasSize(1);
        JsonNode data = sentOn(started.id());
        assertThat(data.get("pickupEtaSeconds").isNull()).isTrue();
    }

    /** Minimisation : ni vitesse, ni précision, ni identifiant du service, du véhicule ou du chauffeur. */
    @Test
    void theMessageCarriesOnlyTheFieldsOfTheContract() throws Exception {
        StoredRide ride = ride(RideStatus.ACCEPTEE, VEHICLE, SHIFT, ACCEPTED_AT);
        when(rides.findActiveOfShift(SHIFT)).thenReturn(Optional.of(ride));
        VehiclePositionUpdate update = update(VEHICLE, SHIFT, 30);

        messages().onVehiclePosition(update);

        RealtimeMessage message = lastMessage(ride.id());
        assertThat(message.type()).isEqualTo("DRIVER_POSITION");
        assertThat(message.sentAt()).isEqualTo(NOW);
        JsonNode data = mapper.valueToTree(message.data());
        List<String> fields = new ArrayList<>();
        data.fieldNames().forEachRemaining(fields::add);
        assertThat(fields)
                .containsExactlyInAnyOrder("rideId", "point", "headingDegrees", "recordedAt", "pickupEtaSeconds");
        assertThat(data.get("rideId").asText()).isEqualTo(ride.id().toString());
        assertThat(data.get("point").get("lat").asDouble()).isEqualTo(update.point().lat());
        assertThat(data.get("point").get("lng").asDouble()).isEqualTo(update.point().lng());
        assertThat(data.get("headingDegrees").asDouble()).isEqualTo(95.0);
        assertThat(Instant.parse(data.get("recordedAt").asText())).isEqualTo(update.recordedAt());
        assertThat(mapper.writeValueAsString(message))
                .doesNotContain(SHIFT.toString())
                .doesNotContain(VEHICLE.toString())
                .doesNotContain(ride.driverId().toString())
                .doesNotContain("speed")
                .doesNotContain("accuracy");
    }

    /** Itinéraire non calculable : la position part quand même, sans temps d'arrivée. */
    @Test
    void thePositionIsPublishedWithoutEtaWhenTheRouteCannotBeComputed() throws Exception {
        StoredRide ride = ride(RideStatus.ACCEPTEE, VEHICLE, SHIFT, ACCEPTED_AT);
        when(rides.findActiveOfShift(SHIFT)).thenReturn(Optional.of(ride));
        routing = (from, to) -> {
            throw new RoutingUnavailableException("service d'itinéraires indisponible");
        };

        messages().onVehiclePosition(update(VEHICLE, SHIFT, 30));

        JsonNode data = sentOn(ride.id());
        assertThat(data.get("pickupEtaSeconds").isNull()).isTrue();
        assertThat(data.get("point").get("lat").asDouble()).isEqualTo(12.5620);
    }

    /** Journaux : l'échec de l'itinéraire ne montre que la classe, ni coordonnée ni message de l'exception. */
    @Test
    void theRouteFailureLogShowsNoCoordinatesNorExceptionMessage() {
        ch.qos.logback.classic.Logger logger = (ch.qos.logback.classic.Logger)
                org.slf4j.LoggerFactory.getLogger(DriverPositionMessages.class);
        ListAppender<ILoggingEvent> logs = new ListAppender<>();
        logs.start();
        logger.addAppender(logs);
        try {
            StoredRide ride = ride(RideStatus.ACCEPTEE, VEHICLE, SHIFT, ACCEPTED_AT);
            when(rides.findActiveOfShift(SHIFT)).thenReturn(Optional.of(ride));
            routing = (from, to) -> {
                throw new RoutingUnavailableException("échec pour 12.5620,-16.2712");
            };

            messages().onVehiclePosition(update(VEHICLE, SHIFT, 30));

            assertThat(logs.list).isNotEmpty();
            assertThat(logs.list).allSatisfy(event -> {
                assertThat(event.getFormattedMessage())
                        .contains("RoutingUnavailableException")
                        .doesNotContain("12.56")
                        .doesNotContain("16.27")
                        .doesNotContain(VEHICLE.toString())
                        .doesNotContain(SHIFT.toString());
                assertThat(event.getThrowableProxy()).isNull();
            });
        } finally {
            logger.detachAppender(logs);
        }
    }

    /**
     * Appelé par l'exécuteur de {@code tracking}, donc sans transaction ni connexion tenue par la requête : la
     * publication part aussitôt, sans attendre une validation qui n'existe pas.
     */
    @Test
    void thePositionIsPublishedAtOnceFromAThreadWithoutTransaction() throws Exception {
        StoredRide ride = ride(RideStatus.ACCEPTEE, VEHICLE, SHIFT, ACCEPTED_AT);
        when(rides.findActiveOfShift(SHIFT)).thenReturn(Optional.of(ride));
        VehiclePositionUpdate update = update(VEHICLE, SHIFT, 30);
        java.util.concurrent.ExecutorService worker = java.util.concurrent.Executors.newSingleThreadExecutor();
        try {
            worker.submit(() -> messages().onVehiclePosition(update)).get();
        } finally {
            worker.shutdownNow();
        }

        assertThat(sentOn(ride.id()).get("pickupEtaSeconds").asInt()).isEqualTo(120);
    }

    @Test
    void aMissingHeadingIsNull() throws Exception {
        StoredRide ride = ride(RideStatus.EN_COURSE, VEHICLE, SHIFT, ACCEPTED_AT);
        when(rides.findActiveOfShift(SHIFT)).thenReturn(Optional.of(ride));
        VehiclePositionUpdate update = new VehiclePositionUpdate(
                VEHICLE, SHIFT, ACCEPTED_AT.plusSeconds(30), new GeoPoint(12.5620, -16.2712), null);

        messages().onVehiclePosition(update);

        assertThat(sentOn(ride.id()).get("headingDegrees").isNull()).isTrue();
    }

    @Test
    void nothingIsPublishedWithoutAnActiveRideOnTheShift() {
        when(rides.findActiveOfShift(SHIFT)).thenReturn(Optional.empty());

        messages().onVehiclePosition(update(VEHICLE, SHIFT, 30));

        verify(broker, never()).convertAndSend(anyString(), any(Object.class));
        assertThat(routed).isEmpty();
    }

    @Test
    void nothingIsPublishedForAPointMeasuredBeforeTheAcceptance() {
        when(rides.findActiveOfShift(SHIFT))
                .thenReturn(Optional.of(ride(RideStatus.ACCEPTEE, VEHICLE, SHIFT, ACCEPTED_AT)));

        messages().onVehiclePosition(update(VEHICLE, SHIFT, -30));

        verify(broker, never()).convertAndSend(anyString(), any(Object.class));
    }

    @Test
    void nothingIsPublishedForAnotherVehicleThanTheOneOfTheRide() {
        when(rides.findActiveOfShift(SHIFT))
                .thenReturn(Optional.of(ride(RideStatus.ACCEPTEE, VEHICLE, SHIFT, ACCEPTED_AT)));

        messages().onVehiclePosition(update(UUID.randomUUID(), SHIFT, 30));

        verify(broker, never()).convertAndSend(anyString(), any(Object.class));
    }

    @Test
    void theDestinationIsTheDriverPositionTopicOfTheRide() {
        UUID id = UUID.fromString("0192b6f0-7777-7000-8000-000000000007");

        assertThat(DriverPositionMessages.destination(id))
                .isEqualTo("/topic/rides/0192b6f0-7777-7000-8000-000000000007/driver-position");
    }

    /** Aucune coordonnée ni cap dans un journal : le {@code toString} du contenu les masque. */
    @Test
    void theContentNeverShowsTheCoordinatesInItsTextForm() {
        StoredRide ride = ride(RideStatus.ACCEPTEE, VEHICLE, SHIFT, ACCEPTED_AT);
        VehiclePositionUpdate update = update(VEHICLE, SHIFT, 30);

        String text = DriverPositionMessages.data(ride, update, 120).toString();

        assertThat(text).doesNotContain("12.56").doesNotContain("16.27").doesNotContain("95.0");
        assertThat(update.toString()).doesNotContain("12.56").doesNotContain("16.27").doesNotContain("95.0");
    }

    private JsonNode sentOn(UUID rideId) {
        return mapper.valueToTree(lastMessage(rideId).data());
    }

    private RealtimeMessage lastMessage(UUID rideId) {
        ArgumentCaptor<Object> captured = ArgumentCaptor.forClass(Object.class);
        verify(broker).convertAndSend(eq(DriverPositionMessages.destination(rideId)), captured.capture());
        return (RealtimeMessage) captured.getValue();
    }
}
