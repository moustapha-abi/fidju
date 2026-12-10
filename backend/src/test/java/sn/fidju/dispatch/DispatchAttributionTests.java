package sn.fidju.dispatch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import sn.fidju.driver.AvailableDriver;
import sn.fidju.driver.DriverAvailability;
import sn.fidju.driver.ShiftPeriod;
import sn.fidju.driver.ShiftQueries;
import sn.fidju.ride.RideAssignment;
import sn.fidju.ride.RideQueries;
import sn.fidju.ride.RideQueries.RideSearch;
import sn.fidju.ride.RideStatus;
import sn.fidju.shared.GeoPoint;
import sn.fidju.shared.IdGenerator;
import sn.fidju.tracking.PositionQueries;
import sn.fidju.tracking.PositionQueries.ShiftOnVehicle;
import sn.fidju.tracking.PositionQueries.VehiclePosition;
import sn.fidju.tracking.RoutingService;
import sn.fidju.tracking.RoutingService.RouteEstimate;
import sn.fidju.tracking.RoutingUnavailableException;

/**
 * Attribution automatique (L1-DSP-01, partie 4a), sans base : paramètres, disponibilité, positions, itinéraires et
 * courses simulés, propositions en mémoire ({@link InMemoryDispatchOffers}). Le rayon est appliqué par PostGIS (éprouvé
 * par {@code PositionQueriesIntegrationTests}) : ici, le test vérifie qu'il est transmis tel que saisi. Les valeurs sont
 * celles du test, pas des valeurs de départ du produit : le contrat n'en fixe aucune. Positions fictives.
 */
class DispatchAttributionTests {

    private static final Instant T0 = Instant.parse("2026-11-19T10:00:00Z");
    private static final UUID RIDE = UUID.fromString("0190d0a0-0000-7000-8000-0000000000a1");
    private static final GeoPoint PICKUP = new GeoPoint(12.560123, -16.270456);
    private static final DispatchSettings SETTINGS = new DispatchSettings(1500, 20, 3);
    private static final Instant SHIFT_START = T0.minusSeconds(3600);

    private static final UUID DRIVER_A = UUID.fromString("0190d0a0-0000-7000-8000-00000000d00a");
    private static final UUID DRIVER_B = UUID.fromString("0190d0a0-0000-7000-8000-00000000d00b");
    private static final UUID DRIVER_C = UUID.fromString("0190d0a0-0000-7000-8000-00000000d00c");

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
    private final DispatchSettingsService settings = mock(DispatchSettingsService.class);
    private final DriverAvailability availability = mock(DriverAvailability.class);
    private final PositionQueries positions = mock(PositionQueries.class);
    private final ShiftQueries shiftQueries = mock(ShiftQueries.class);
    private final Set<UUID> closedShifts = new HashSet<>();
    private final RideQueries rideQueries = mock(RideQueries.class);
    private final List<UUID> handedOver = new ArrayList<>();
    private final RideAssignment rides = new RideAssignment() {
        @Override
        public boolean handOverToOperator(UUID rideId) {
            return handedOver.add(rideId);
        }

        @Override
        public DriverAssignment assign(UUID rideId, UUID driverId, UUID vehicleId, UUID shiftId, Instant occurredAt) {
            throw new UnsupportedOperationException("Hors périmètre de ces tests.");
        }
    };
    private final DispatchRealtime realtime = mock(DispatchRealtime.class);
    private final List<Object> published = new ArrayList<>();
    private final ApplicationEventPublisher events = published::add;

    /** Temps d'arrivée par véhicule, rendu par le faux service d'itinéraires selon la latitude de la position. */
    private final Map<Double, Integer> etaByLatitude = new LinkedHashMap<>();
    private final Map<UUID, VehiclePosition> positionByVehicle = new LinkedHashMap<>();
    private final List<AvailableDriver> available = new ArrayList<>();
    private boolean routingDown;

    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
    private final Logger attributionLogger = (Logger) LoggerFactory.getLogger(DispatchAttribution.class);

    private DispatchAttribution attribution;

    @AfterEach
    void detachLogs() {
        attributionLogger.detachAppender(logs);
    }

    @BeforeEach
    void wire() {
        logs.start();
        attributionLogger.setLevel(Level.INFO);
        attributionLogger.addAppender(logs);
        when(settings.current()).thenReturn(Optional.of(SETTINGS));
        when(rideQueries.findSearch(RIDE)).thenReturn(Optional.of(new RideSearch(RIDE, RideStatus.RECHERCHE, PICKUP)));
        when(availability.availableDrivers()).thenAnswer(call -> List.copyOf(available));
        // Comme la base : un chauffeur est revérifié (et verrouillé) s'il est encore dans la liste des disponibles.
        when(availability.lockIfAvailable(any(UUID.class))).thenAnswer(call -> available.stream()
                .filter(driver -> driver.driverId().equals(call.getArgument(0)))
                .findFirst());
        // Comme PostGIS : seuls les véhicules demandés qui ont une position en service dans le rayon sortent.
        when(positions.findOnDutyWithin(anyCollection(), any(GeoPoint.class), anyInt()))
                .thenAnswer(call -> {
                    Collection<ShiftOnVehicle> asked = call.getArgument(0);
                    return asked.stream()
                            .map(shift -> positionByVehicle.get(shift.vehicleId()))
                            .filter(java.util.Objects::nonNull)
                            .toList();
                });
        // Service ouvert de chaque chauffeur disponible, ouvert une heure avant T0 ; un service inconnu ou fermé est rendu
        // tel que configuré par le test.
        when(shiftQueries.findShift(any(UUID.class))).thenAnswer(call -> {
            UUID shiftId = call.getArgument(0);
            if (closedShifts.contains(shiftId)) {
                return Optional.of(new ShiftPeriod(shiftId, UUID.randomUUID(), UUID.randomUUID(), SHIFT_START, T0));
            }
            return available.stream()
                    .filter(driver -> driver.shiftId().equals(shiftId))
                    .findFirst()
                    .map(driver -> new ShiftPeriod(shiftId, driver.driverId(), driver.vehicleId(), SHIFT_START, null));
        });
        RoutingService routing = (from, to) -> {
            if (routingDown) {
                throw new RoutingUnavailableException("Service d'itinéraires indisponible.");
            }
            return new RouteEstimate(etaByLatitude.get(from.lat()), etaByLatitude.get(from.lat()) * 5);
        };
        attribution = new DispatchAttribution(
                settings, offers, availability, positions, shiftQueries, routing, rideQueries, rides, events,
                realtime, new IdGenerator(), clock);
    }

    /** Chauffeur disponible, de véhicule et de service propres, avec sa dernière position (latitude = identifiant d'itinéraire). */
    private AvailableDriver driver(UUID driverId, double latitude, int etaSeconds) {
        AvailableDriver driver = new AvailableDriver(driverId, UUID.randomUUID(), UUID.randomUUID());
        available.add(driver);
        positionByVehicle.put(driver.vehicleId(), new VehiclePosition(driver.vehicleId(), new GeoPoint(latitude, -16.265789), T0));
        etaByLatitude.put(latitude, etaSeconds);
        return driver;
    }

    private InMemoryDispatchOffers.Stored onlyPending() {
        assertThat(offers.pending()).hasSize(1);
        return offers.pending().get(0);
    }

    // ---------------------------------------------------------------- classement et première proposition

    @Test
    void theRideIsOfferedToTheDriverWithTheShortestArrivalTimeNotTheFirstFound() {
        driver(DRIVER_A, 12.561111, 300);
        driver(DRIVER_B, 12.562222, 120);
        driver(DRIVER_C, 12.563333, 200);

        attribution.start(RIDE);

        InMemoryDispatchOffers.Stored offer = onlyPending();
        assertThat(offer.offer.driverId()).isEqualTo(DRIVER_B);
        assertThat(offer.offer.attempt()).isEqualTo(1);
        assertThat(offer.offer.pickupEtaSeconds()).isEqualTo(120);
        assertThat(offer.offer.pickupDistanceMeters()).isEqualTo(600);
        assertThat(handedOver).isEmpty();
    }

    /** La proposition est poussée au chauffeur retenu seul, dans la vue du contrat, sans donnée du client. */
    @Test
    void theNewOfferIsPushedToTheChosenDriverOnlyInTheContractView() {
        driver(DRIVER_A, 12.561111, 300);
        driver(DRIVER_B, 12.562222, 120);
        when(rideQueries.findOffered(RIDE))
                .thenReturn(Optional.of(new RideQueries.OfferedRide(
                        RIDE,
                        RideStatus.RECHERCHE,
                        new RideQueries.OfferedPlace(PICKUP, "Lyndiane", null),
                        null,
                        500,
                        500,
                        "CASH")));

        attribution.start(RIDE);

        org.mockito.ArgumentCaptor<DispatchOfferView> pushed = org.mockito.ArgumentCaptor.forClass(DispatchOfferView.class);
        verify(realtime).offerMade(eq(DRIVER_B), eq(onlyPending().offer.vehicleId()), pushed.capture());
        verify(realtime, org.mockito.Mockito.times(1)).offerMade(any(), any(), any());
        InMemoryDispatchOffers.Stored stored = onlyPending();
        DispatchOfferView view = pushed.getValue();
        assertThat(view.id()).isEqualTo(stored.offer.id());
        assertThat(view.rideId()).isEqualTo(RIDE);
        assertThat(view.status()).isEqualTo(OfferStatus.PENDING);
        assertThat(view.attempt()).isEqualTo(1);
        assertThat(view.pickupEtaSeconds()).isEqualTo(120);
        assertThat(view.offeredAt()).isEqualTo(T0);
        assertThat(view.expiresAt()).isEqualTo(T0.plusSeconds(SETTINGS.offerTimeoutSeconds()));
        assertThat(view.paymentMethod()).isEqualTo("CASH");
    }

    @Test
    void aRideHandedOverToTheOperatorPushesNoOffer() {
        attribution.start(RIDE);

        verifyNoInteractions(realtime);
    }

    @Test
    void theOfferCarriesTheConfiguredTimeoutAndThePublishedEventHoldsIdentifiersOnly() {
        driver(DRIVER_A, 12.561111, 300);

        attribution.start(RIDE);

        InMemoryDispatchOffers.Stored offer = onlyPending();
        assertThat(offer.offer.offeredAt()).isEqualTo(T0);
        assertThat(offer.offer.expiresAt()).isEqualTo(T0.plusSeconds(SETTINGS.offerTimeoutSeconds()));
        assertThat(published).containsExactly(new DispatchOfferMade(
                offer.offer.id(), RIDE, DRIVER_A, 1, T0.plusSeconds(20), T0));
    }

    @Test
    void theConfiguredRadiusAndTheRideDepartureAreUsedForTheSearch() {
        driver(DRIVER_A, 12.561111, 300);

        attribution.start(RIDE);

        verify(positions).findOnDutyWithin(anyCollection(), eq(PICKUP), eq(1500));
    }

    @Test
    void tiesOnArrivalTimeAreBrokenByRouteDistanceThenByDriverIdentifier() {
        List<Candidate> ranked = Candidate.ranked(List.of(
                new Candidate(new AvailableDriver(DRIVER_C, UUID.randomUUID(), UUID.randomUUID()), 100, 500),
                new Candidate(new AvailableDriver(DRIVER_B, UUID.randomUUID(), UUID.randomUUID()), 100, 400),
                new Candidate(new AvailableDriver(DRIVER_A, UUID.randomUUID(), UUID.randomUUID()), 100, 400),
                new Candidate(new AvailableDriver(DRIVER_A, UUID.randomUUID(), UUID.randomUUID()), 90, 900)));

        assertThat(ranked).extracting(candidate -> candidate.driver().driverId())
                .containsExactly(DRIVER_A, DRIVER_A, DRIVER_B, DRIVER_C);
        assertThat(ranked.get(0).etaSeconds()).isEqualTo(90);
    }

    // ---------------------------------------------------------------- exclusions

    /** Un chauffeur occupé ou hors service n'est pas dans la lecture de disponibilité : il n'est jamais proposé. */
    @Test
    void aDriverWhoIsNotAvailableIsNeverOfferedEvenWithAPositionInTheRadius() {
        driver(DRIVER_A, 12.561111, 300);
        // Occupé ou hors service : une position en service existe, mais DriverAvailability ne le rend pas.
        UUID busyVehicle = UUID.randomUUID();
        positionByVehicle.put(busyVehicle, new VehiclePosition(busyVehicle, new GeoPoint(12.560222, -16.270999), T0));

        attribution.start(RIDE);

        assertThat(onlyPending().offer.driverId()).isEqualTo(DRIVER_A);
        // Seul le service ouvert du chauffeur disponible est demandé, avec son heure d'ouverture.
        AvailableDriver only = available.get(0);
        verify(positions).findOnDutyWithin(
                eq(List.of(new ShiftOnVehicle(only.vehicleId(), only.shiftId(), SHIFT_START))),
                any(GeoPoint.class),
                anyInt());
    }

    /** Un service fermé entre la lecture de disponibilité et celle du service : le chauffeur n'est pas candidat. */
    @Test
    void aDriverWhoseShiftIsNoLongerOpenIsNotACandidate() {
        AvailableDriver driver = driver(DRIVER_A, 12.561111, 300);
        closedShifts.add(driver.shiftId());

        attribution.start(RIDE);

        assertThat(offers.rows()).isEmpty();
        assertThat(handedOver).containsExactly(RIDE);
        verifyNoInteractions(positions);
    }

    /** Classement fait, puis le meilleur candidat ferme son service pendant les appels d'itinéraires : le suivant est proposé. */
    @Test
    void aCandidateWhoBecameUnavailableBeforeTheInsertionIsSkippedForTheNextRankedOne() {
        driver(DRIVER_A, 12.561111, 300);
        AvailableDriver best = driver(DRIVER_B, 12.562222, 120);
        driver(DRIVER_C, 12.563333, 200);
        // Le chauffeur B est classé premier, puis n'est plus disponible à la revérification sous verrou.
        when(availability.lockIfAvailable(DRIVER_B)).thenReturn(Optional.empty());

        attribution.start(RIDE);

        InMemoryDispatchOffers.Stored offer = onlyPending();
        assertThat(offer.offer.driverId()).isEqualTo(DRIVER_C);
        assertThat(offer.offer.attempt()).isEqualTo(1);
        assertThat(offer.offer.vehicleId()).isNotEqualTo(best.vehicleId());
        assertThat(handedOver).isEmpty();
        verify(availability).lockIfAvailable(DRIVER_B);
        verify(availability).lockIfAvailable(DRIVER_C);
        verify(availability, org.mockito.Mockito.never()).lockIfAvailable(DRIVER_A);
    }

    /** Un service fermé puis rouvert (autre service) depuis le classement : la position lue n'est plus la sienne. */
    @Test
    void aCandidateWhoseOpenShiftChangedSinceTheRankingIsSkipped() {
        driver(DRIVER_A, 12.561111, 300);
        AvailableDriver best = driver(DRIVER_B, 12.562222, 120);
        when(availability.lockIfAvailable(DRIVER_B))
                .thenReturn(Optional.of(new AvailableDriver(DRIVER_B, best.vehicleId(), UUID.randomUUID())));

        attribution.start(RIDE);

        assertThat(onlyPending().offer.driverId()).isEqualTo(DRIVER_A);
    }

    /** Tous les candidats classés sont devenus indisponibles : règle « faute de candidat », aucune proposition. */
    @Test
    void whenEveryRankedCandidateBecameUnavailableTheRideGoesToTheOperatorWithoutConsumingAnAttempt() {
        driver(DRIVER_A, 12.561111, 300);
        driver(DRIVER_B, 12.562222, 120);
        when(availability.lockIfAvailable(any(UUID.class))).thenReturn(Optional.empty());

        attribution.start(RIDE);

        assertThat(offers.rows()).isEmpty();
        assertThat(handedOver).containsExactly(RIDE);
        assertThat(published).isEmpty();
    }

    /** Un candidat écarté à l'insertion ne consomme pas de tentative : le rang de la proposition suivante reste le bon. */
    @Test
    void aCandidateSkippedAtInsertionDoesNotConsumeAnAttempt() {
        driver(DRIVER_A, 12.561111, 300);
        driver(DRIVER_B, 12.562222, 120);
        when(availability.lockIfAvailable(DRIVER_B)).thenReturn(Optional.empty());
        // Un seul essai permis : la proposition faite au deuxième du classement est bien la première.
        when(settings.current()).thenReturn(Optional.of(new DispatchSettings(1500, 20, 1)));

        attribution.start(RIDE);

        assertThat(onlyPending().offer.driverId()).isEqualTo(DRIVER_A);
        assertThat(handedOver).isEmpty();
    }

    @Test
    void anAvailableDriverWithoutPositionInTheRadiusIsNotACandidate() {
        AvailableDriver outside = new AvailableDriver(DRIVER_A, UUID.randomUUID(), UUID.randomUUID());
        available.add(outside);

        attribution.start(RIDE);

        assertThat(offers.rows()).isEmpty();
        assertThat(handedOver).containsExactly(RIDE);
    }

    @Test
    void aDriverWhoAlreadyHasAPendingOfferForAnotherRideIsSkipped() {
        driver(DRIVER_A, 12.561111, 100);
        driver(DRIVER_B, 12.562222, 200);
        UUID otherRide = UUID.randomUUID();
        offers.insert(new DispatchOffers.NewOffer(UUID.randomUUID(), otherRide, DRIVER_A, UUID.randomUUID(),
                UUID.randomUUID(), 1, 50, 250, T0, T0.plusSeconds(20)));

        attribution.start(RIDE);

        assertThat(offers.forRide(RIDE)).hasSize(1);
        assertThat(offers.forRide(RIDE).get(0).offer.driverId()).isEqualTo(DRIVER_B);
    }

    // ---------------------------------------------------------------- délai, suivant, tentatives

    @Test
    void withoutAnswerWithinTheTimeoutTheOfferExpiresAndTheRideGoesToTheNextCandidate() {
        driver(DRIVER_A, 12.561111, 300);
        driver(DRIVER_B, 12.562222, 120);
        driver(DRIVER_C, 12.563333, 200);
        attribution.start(RIDE);
        InMemoryDispatchOffers.Stored first = onlyPending();

        clock.advance(Duration.ofSeconds(SETTINGS.offerTimeoutSeconds()));
        boolean handled = attribution.expireNext();

        assertThat(handled).isTrue();
        assertThat(first.status).isEqualTo(OfferStatus.EXPIRED);
        assertThat(first.closedAt).isEqualTo(T0.plusSeconds(20));
        verify(realtime).offerClosed(DRIVER_B, first.offer.vehicleId(), first.offer.id(), RIDE, OfferStatus.EXPIRED);
        InMemoryDispatchOffers.Stored second = onlyPending();
        assertThat(second.offer.driverId()).isEqualTo(DRIVER_C);
        assertThat(second.offer.attempt()).isEqualTo(2);
        assertThat(second.offer.expiresAt()).isEqualTo(T0.plusSeconds(40));
        assertThat(handedOver).isEmpty();
    }

    @Test
    void anOfferBeforeItsDeadlineIsLeftAlone() {
        driver(DRIVER_A, 12.561111, 300);
        attribution.start(RIDE);

        clock.advance(Duration.ofSeconds(SETTINGS.offerTimeoutSeconds() - 1));

        assertThat(attribution.expireNext()).isFalse();
        assertThat(onlyPending().offer.attempt()).isEqualTo(1);
    }

    /** Deux expirations de suite sur la même échéance : la seconde ne trouve rien et ne propose pas une troisième fois. */
    @Test
    void twoExpiryRunsOnTheSameDeadlineProduceASingleNextOffer() {
        driver(DRIVER_A, 12.561111, 100);
        driver(DRIVER_B, 12.562222, 200);
        driver(DRIVER_C, 12.563333, 300);
        attribution.start(RIDE);
        clock.advance(Duration.ofSeconds(SETTINGS.offerTimeoutSeconds()));

        boolean first = attribution.expireNext();
        boolean second = attribution.expireNext();

        assertThat(first).isTrue();
        assertThat(second).isFalse();
        assertThat(offers.forRide(RIDE)).hasSize(2);
        assertThat(offers.pending()).hasSize(1);
    }

    @Test
    void anOfferAlreadyClosedByAnotherRunIsNotExpiredAgainNorFollowedByASecondOffer() {
        driver(DRIVER_A, 12.561111, 100);
        driver(DRIVER_B, 12.562222, 200);
        attribution.start(RIDE);
        InMemoryDispatchOffers.Stored first = onlyPending();
        clock.advance(Duration.ofSeconds(SETTINGS.offerTimeoutSeconds()));
        // Une autre exécution a clos la proposition entre la lecture de l'échéance et sa clôture.
        offers.close(first.offer.id(), OfferStatus.DECLINED, clock.instant());

        assertThat(attribution.expireNext()).isFalse();
        assertThat(first.status).isEqualTo(OfferStatus.DECLINED);
        assertThat(offers.forRide(RIDE)).hasSize(1);
    }

    @Test
    void whenTheAttemptsAreUsedUpTheRideGoesToTheOperatorInsteadOfANewOffer() {
        driver(DRIVER_A, 12.561111, 100);
        driver(DRIVER_B, 12.562222, 200);
        driver(DRIVER_C, 12.563333, 300);
        attribution.start(RIDE);
        for (int attempt = 1; attempt <= SETTINGS.maxAttempts(); attempt++) {
            assertThat(onlyPending().offer.attempt()).isEqualTo(attempt);
            clock.advance(Duration.ofSeconds(SETTINGS.offerTimeoutSeconds()));
            attribution.expireNext();
        }

        assertThat(offers.forRide(RIDE)).hasSize(SETTINGS.maxAttempts());
        assertThat(offers.pending()).isEmpty();
        assertThat(handedOver).containsExactly(RIDE);
    }

    @Test
    void whenNoOtherCandidateIsLeftTheRideGoesToTheOperatorBeforeTheAttemptsAreUsedUp() {
        driver(DRIVER_A, 12.561111, 100);
        attribution.start(RIDE);
        clock.advance(Duration.ofSeconds(SETTINGS.offerTimeoutSeconds()));

        attribution.expireNext();

        assertThat(offers.forRide(RIDE)).hasSize(1);
        assertThat(offers.pending()).isEmpty();
        assertThat(handedOver).containsExactly(RIDE);
    }

    // ---------------------------------------------------------------- refus du chauffeur (partie 4b)

    /** Refus : proposition close, course proposée au suivant au rang suivant, sans reproposer le chauffeur qui a refusé. */
    @Test
    void afterADeclineTheRideIsOfferedToTheNextCandidateAndNeverToTheDriverWhoDeclined() {
        driver(DRIVER_A, 12.561111, 100);
        driver(DRIVER_B, 12.562222, 200);
        attribution.start(RIDE);
        InMemoryDispatchOffers.Stored first = onlyPending();
        assertThat(first.offer.driverId()).isEqualTo(DRIVER_A);
        offers.close(first.offer.id(), OfferStatus.DECLINED, clock.instant());

        attribution.proposeNextAfterDecline(RIDE);

        InMemoryDispatchOffers.Stored second = onlyPending();
        assertThat(second.offer.driverId()).isEqualTo(DRIVER_B);
        assertThat(second.offer.attempt()).isEqualTo(2);
        assertThat(handedOver).isEmpty();
        assertThat(published).hasSize(2);
    }

    /** Candidats épuisés : le chauffeur qui a refusé n'est pas reproposé, la course passe chez l'opérateur. */
    @Test
    void afterADeclineWithNoOtherCandidateTheRideGoesToTheOperatorAndTheDeclinerIsNotOfferedAgain() {
        driver(DRIVER_A, 12.561111, 100);
        attribution.start(RIDE);
        offers.close(onlyPending().offer.id(), OfferStatus.DECLINED, clock.instant());

        attribution.proposeNextAfterDecline(RIDE);

        assertThat(offers.forRide(RIDE)).hasSize(1);
        assertThat(offers.pending()).isEmpty();
        assertThat(handedOver).containsExactly(RIDE);
    }

    /** Tentatives épuisées par des refus : bascule chez l'opérateur, pas de nouvelle proposition. */
    @Test
    void afterTheLastAllowedAttemptIsDeclinedTheRideGoesToTheOperator() {
        driver(DRIVER_A, 12.561111, 100);
        driver(DRIVER_B, 12.562222, 200);
        driver(DRIVER_C, 12.563333, 300);
        attribution.start(RIDE);
        for (int attempt = 1; attempt <= SETTINGS.maxAttempts(); attempt++) {
            assertThat(onlyPending().offer.attempt()).isEqualTo(attempt);
            offers.close(onlyPending().offer.id(), OfferStatus.DECLINED, clock.instant());
            attribution.proposeNextAfterDecline(RIDE);
        }

        assertThat(offers.forRide(RIDE)).hasSize(SETTINGS.maxAttempts());
        assertThat(offers.pending()).isEmpty();
        assertThat(handedOver).containsExactly(RIDE);
    }

    /** Les paramètres ont disparu entre-temps : règle de l'ADR 0063, décision 5, comme à l'expiration. */
    @Test
    void afterADeclineWithoutSettingsTheRideGoesToTheOperator() {
        driver(DRIVER_A, 12.561111, 100);
        attribution.start(RIDE);
        offers.close(onlyPending().offer.id(), OfferStatus.DECLINED, clock.instant());
        when(settings.current()).thenReturn(Optional.empty());

        attribution.proposeNextAfterDecline(RIDE);

        assertThat(offers.pending()).isEmpty();
        assertThat(handedOver).containsExactly(RIDE);
    }

    @Test
    void withNoCandidateAtAllTheRideGoesToTheOperatorAtOnce() {
        attribution.start(RIDE);

        assertThat(offers.rows()).isEmpty();
        assertThat(handedOver).containsExactly(RIDE);
    }

    // ---------------------------------------------------------------- paramètres jamais saisis, panne OSRM

    @Test
    void settingsNeverSavedHandTheRideOverAtOnceWithoutLookingForADriver() {
        when(settings.current()).thenReturn(Optional.empty());
        driver(DRIVER_A, 12.561111, 100);

        attribution.start(RIDE);

        assertThat(handedOver).containsExactly(RIDE);
        assertThat(offers.rows()).isEmpty();
        verifyNoInteractions(availability, positions);
    }

    @Test
    void afterTheFirstSavingOfTheSettingsTheAutomaticAttributionApplies() {
        when(settings.current()).thenReturn(Optional.empty());
        driver(DRIVER_A, 12.561111, 100);
        attribution.start(RIDE);
        assertThat(handedOver).containsExactly(RIDE);
        handedOver.clear();

        when(settings.current()).thenReturn(Optional.of(SETTINGS));
        UUID nextRide = UUID.fromString("0190d0a0-0000-7000-8000-0000000000a2");
        when(rideQueries.findSearch(nextRide))
                .thenReturn(Optional.of(new RideSearch(nextRide, RideStatus.RECHERCHE, PICKUP)));
        attribution.start(nextRide);

        assertThat(handedOver).isEmpty();
        assertThat(onlyPending().offer.rideId()).isEqualTo(nextRide);
    }

    /** Aucune règle du dossier ni du contrat ne fixe la panne d'OSRM : la course ne reste pas bloquée (question ouverte). */
    @Test
    void whenTheRoutingServiceIsDownTheRideGoesToTheOperatorNotToACrowFliesRanking() {
        driver(DRIVER_A, 12.561111, 100);
        driver(DRIVER_B, 12.562222, 200);
        routingDown = true;

        attribution.start(RIDE);

        assertThat(offers.rows()).isEmpty();
        assertThat(handedOver).containsExactly(RIDE);
    }

    @Test
    void whenTheRoutingServiceFailsAtTheNextStepTheRideGoesToTheOperator() {
        driver(DRIVER_A, 12.561111, 100);
        driver(DRIVER_B, 12.562222, 200);
        attribution.start(RIDE);
        routingDown = true;
        clock.advance(Duration.ofSeconds(SETTINGS.offerTimeoutSeconds()));

        attribution.expireNext();

        assertThat(offers.pending()).isEmpty();
        assertThat(handedOver).containsExactly(RIDE);
    }

    // ---------------------------------------------------------------- rejeu, retrait, course qui n'est plus en recherche

    @Test
    void aReplayedStartDoesNotMakeASecondOffer() {
        driver(DRIVER_A, 12.561111, 100);
        driver(DRIVER_B, 12.562222, 200);

        attribution.start(RIDE);
        attribution.start(RIDE);

        assertThat(offers.forRide(RIDE)).hasSize(1);
        assertThat(published).hasSize(1);
    }

    @Test
    void aRideThatIsNoLongerSearchingGetsNoOfferAndNoHandOver() {
        driver(DRIVER_A, 12.561111, 100);
        when(rideQueries.findSearch(RIDE))
                .thenReturn(Optional.of(new RideSearch(RIDE, RideStatus.ANNULEE, PICKUP)));

        attribution.start(RIDE);

        assertThat(offers.rows()).isEmpty();
        assertThat(handedOver).isEmpty();
    }

    @Test
    void anUnknownRideGetsNoOffer() {
        when(rideQueries.findSearch(RIDE)).thenReturn(Optional.empty());

        attribution.start(RIDE);

        assertThat(offers.rows()).isEmpty();
        assertThat(handedOver).isEmpty();
    }

    @Test
    void whenTheRideLeavesTheSearchItsPendingOfferIsWithdrawnAndNeverFollowedByAnother() {
        driver(DRIVER_A, 12.561111, 100);
        driver(DRIVER_B, 12.562222, 200);
        attribution.start(RIDE);
        InMemoryDispatchOffers.Stored first = onlyPending();

        attribution.withdraw(RIDE);

        assertThat(first.status).isEqualTo(OfferStatus.WITHDRAWN);
        assertThat(first.closedAt).isEqualTo(T0);
        verify(realtime).offerClosed(DRIVER_A, first.offer.vehicleId(), first.offer.id(), RIDE, OfferStatus.WITHDRAWN);
        clock.advance(Duration.ofSeconds(SETTINGS.offerTimeoutSeconds()));
        assertThat(attribution.expireNext()).isFalse();
        assertThat(offers.forRide(RIDE)).hasSize(1);
        assertThat(handedOver).isEmpty();
    }

    @Test
    void everyProposalStepTakesTheModuleLock() {
        driver(DRIVER_A, 12.561111, 100);

        attribution.start(RIDE);
        attribution.withdraw(RIDE);
        attribution.expireNext();

        assertThat(offers.lockCalls).isEqualTo(3);
    }

    // ---------------------------------------------------------------- journal et données personnelles

    @Test
    void theLogsHoldNoCoordinateAndTheToStringsHideThem() {
        driver(DRIVER_A, 12.561111, 100);
        driver(DRIVER_B, 12.562222, 200);

        attribution.start(RIDE);
        clock.advance(Duration.ofSeconds(SETTINGS.offerTimeoutSeconds()));
        attribution.expireNext();
        clock.advance(Duration.ofSeconds(SETTINGS.offerTimeoutSeconds()));
        attribution.expireNext();

        String journal = String.join("\n", logs.list.stream().map(ILoggingEvent::getFormattedMessage).toList());
        assertThat(journal).contains(RIDE.toString());
        for (String coordinate : List.of("12.560123", "16.270456", "12.561111", "12.562222", "16.265789")) {
            assertThat(journal).doesNotContain(coordinate);
        }
        VehiclePosition position = new VehiclePosition(UUID.randomUUID(), PICKUP, T0);
        assertThat(position.toString()).doesNotContain("12.560123").doesNotContain("16.270456");
        assertThat(new RideSearch(RIDE, RideStatus.RECHERCHE, PICKUP).toString())
                .doesNotContain("12.560123")
                .doesNotContain("16.270456");
        assertThat(PICKUP.toString()).doesNotContain("12.560123");
    }
}
