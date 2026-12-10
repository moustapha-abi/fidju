package sn.fidju.dispatch;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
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
 * Attribution automatique d'une course (L1-DSP-01, partie 4a ; dossier de conception, section 6, « Attribution d'une
 * course »).
 *
 * <ol>
 *   <li>Les chauffeurs disponibles ({@link DriverAvailability#availableDrivers} : en service, véhicule {@code ACTIVE},
 *       sans course active) dont la dernière position en service <em>de leur service ouvert</em> (jamais celle d'un service
 *       précédent du véhicule, ADR 0047, décision 2) est dans le rayon paramétré autour du départ
 *       ({@link PositionQueries#findOnDutyWithin}) sont retenus, et écartés quand le délai « tablette silencieuse » est
 *       fixé et que cette position a été reçue par le serveur il y a plus que ce délai (décision du 21 novembre 2026 ;
 *       filtre appliqué par le module Suivi, aucun délai par défaut) ; un chauffeur qui a déjà une proposition en attente, ou
 *       à qui cette course a déjà été proposée, ne l'est pas.
 *   <li>Ils sont classés par temps d'arrivée au départ calculé par le service d'itinéraires
 *       ({@link RoutingService}, OSRM), pas à vol d'oiseau ({@link Candidate#ORDER}). La note du chauffeur n'entre pas
 *       dans le classement (ADR 0033).
 *   <li>La course est proposée au premier, avec un délai de réponse ({@link DispatchSettings#offerTimeoutSeconds}) ; sans
 *       réponse dans ce délai, la proposition expire ({@link OfferExpiry}) et la course est proposée au suivant.
 *   <li>Faute de candidat, ou quand le nombre de propositions atteint {@link DispatchSettings#maxAttempts}, la course
 *       passe en {@code DISPATCH_OPERATEUR} ({@link RideAssignment#handOverToOperator}, transition journalisée avec
 *       l'auteur {@code SYSTEM}).
 * </ol>
 *
 * <p><strong>Paramètres jamais saisis</strong> (ADR 0063, décision 5) : aucune proposition, la course bascule aussitôt
 * chez l'opérateur. Aucune valeur par défaut n'est inventée pour le rayon, le délai ou le nombre de tentatives.
 *
 * <p><strong>Panne du service d'itinéraires</strong> : aucune règle du dossier de conception ni du contrat ne la fixe.
 * Une course ne doit pas rester bloquée : elle bascule chez l'opérateur, comme faute de candidat (question ouverte,
 * remontée dans la pull request). Le classement à vol d'oiseau, que le dossier écarte, n'est pas utilisé en repli.
 *
 * <p><strong>Concurrence</strong> : toute proposition, clôture ou retrait prend d'abord le verrou consultatif unique du
 * module ({@link DispatchOffers#lockProposals}), puis, juste avant d'insérer, le verrou du service du candidat
 * ({@link DriverAvailability#lockIfAvailable}, voir {@link #firstStillAvailable}), si bien que deux expirations, ou une expiration et une relecture
 * d'événement, passent l'une après l'autre ; les index uniques de la migration V34 (une proposition en attente par
 * course et par chauffeur, un rang par course) restent la dernière garde. Le verrou est tenu pendant les appels au
 * service d'itinéraires (délais bornés, {@code fidju.routing.osrm.*}) : au pilote, quelques courses par heure.
 *
 * <p><strong>Journaux</strong> : identifiants, rangs et nombres seulement ; ni position, ni nom, ni numéro.
 *
 * <p>Toutes les méthodes exigent une transaction en cours (celle de l'écouteur d'événement ou de la tâche
 * d'expiration) : la proposition, l'événement {@link DispatchOfferMade} et la bascule se valident ensemble.
 */
@Component
class DispatchAttribution {

    private static final Logger log = LoggerFactory.getLogger(DispatchAttribution.class);

    /** Motif d'une bascule chez l'opérateur, pour le journal applicatif. */
    enum HandoverReason {
        SETTINGS_NOT_SET,
        NO_CANDIDATE,
        ATTEMPTS_EXHAUSTED,
        ROUTING_UNAVAILABLE
    }

    private final DispatchSettingsService settings;
    private final DispatchOffers offers;
    private final DriverAvailability availability;
    private final PositionQueries positions;
    private final ShiftQueries shiftQueries;
    private final RoutingService routing;
    private final RideQueries rideQueries;
    private final RideAssignment rides;
    private final ApplicationEventPublisher events;
    private final DispatchRealtime realtime;
    private final IdGenerator ids;
    private final Clock clock;

    DispatchAttribution(
            DispatchSettingsService settings,
            DispatchOffers offers,
            DriverAvailability availability,
            PositionQueries positions,
            ShiftQueries shiftQueries,
            RoutingService routing,
            RideQueries rideQueries,
            RideAssignment rides,
            ApplicationEventPublisher events,
            DispatchRealtime realtime,
            IdGenerator ids,
            Clock clock) {
        this.settings = settings;
        this.offers = offers;
        this.availability = availability;
        this.positions = positions;
        this.shiftQueries = shiftQueries;
        this.routing = routing;
        this.rideQueries = rideQueries;
        this.rides = rides;
        this.events = events;
        this.realtime = realtime;
        this.ids = ids;
        this.clock = clock;
    }

    /**
     * Une course entre en {@code RECHERCHE} : première proposition, ou bascule chez l'opérateur. Idempotent : une course
     * qui a déjà reçu une proposition (livraison rejouée de l'événement) n'en reçoit pas une seconde.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void start(UUID rideId) {
        offers.lockProposals();
        if (offers.countForRide(rideId) > 0) {
            log.info("Course {} : attribution déjà engagée, rien à faire.", rideId);
            return;
        }
        Optional<DispatchSettings> current = settings.current();
        if (current.isEmpty()) {
            handOver(rideId, HandoverReason.SETTINGS_NOT_SET);
            return;
        }
        propose(rideId, current.get());
    }

    /**
     * Clôt la prochaine proposition échue ({@code EXPIRED}) et propose la course au candidat suivant, ou la bascule chez
     * l'opérateur.
     *
     * @return vrai si une proposition échue a été traitée, faux s'il n'y en a plus
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean expireNext() {
        offers.lockProposals();
        Instant now = clock.instant();
        Optional<DispatchOffers.DueOffer> due = offers.lockNextDue(now);
        if (due.isEmpty()) {
            return false;
        }
        DispatchOffers.DueOffer offer = due.get();
        if (offers.close(offer.id(), OfferStatus.EXPIRED, now)) {
            log.info("Proposition {} expirée : course {}, rang {}.", offer.id(), offer.rideId(), offer.attempt());
            realtime.offerClosed(offer.driverId(), offer.vehicleId(), offer.id(), offer.rideId(), OfferStatus.EXPIRED);
            proposeNext(offer.rideId());
        }
        return true;
    }

    /**
     * La course a quitté la recherche (annulée, attribuée à la main, basculée chez l'opérateur) : sa proposition en
     * attente est retirée ({@code WITHDRAWN}).
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void withdraw(UUID rideId) {
        offers.lockProposals();
        List<DispatchOffers.WithdrawnOffer> withdrawn = offers.withdrawPendingOfRide(rideId, clock.instant());
        for (DispatchOffers.WithdrawnOffer offer : withdrawn) {
            realtime.offerClosed(offer.driverId(), offer.vehicleId(), offer.id(), rideId, OfferStatus.WITHDRAWN);
        }
        if (!withdrawn.isEmpty()) {
            log.info("Course {} : {} proposition(s) en attente retirée(s).", rideId, withdrawn.size());
        }
    }

    /**
     * Le chauffeur vient de refuser sa proposition : la course est proposée au candidat suivant, ou basculée chez
     * l'opérateur. Le chauffeur qui a refusé n'est pas reproposé ({@link #rankedCandidates} écarte tout chauffeur à qui la
     * course a déjà été proposée, quelle qu'ait été l'issue). L'appelant a déjà pris le verrou du module
     * ({@link DispatchOffers#lockProposals}) et clos la proposition refusée.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void proposeNextAfterDecline(UUID rideId) {
        proposeNext(rideId);
    }

    private void proposeNext(UUID rideId) {
        Optional<DispatchSettings> current = settings.current();
        if (current.isEmpty()) {
            handOver(rideId, HandoverReason.SETTINGS_NOT_SET);
            return;
        }
        propose(rideId, current.get());
    }

    private void propose(UUID rideId, DispatchSettings current) {
        Optional<RideSearch> ride = rideQueries.findSearch(rideId);
        if (ride.isEmpty() || ride.get().status() != RideStatus.RECHERCHE) {
            log.info("Course {} : plus en recherche (statut {}), aucune proposition.", rideId,
                    ride.map(found -> found.status().name()).orElse("inconnue"));
            return;
        }
        if (offers.hasPending(rideId)) {
            log.info("Course {} : une proposition attend déjà une réponse.", rideId);
            return;
        }
        int made = offers.countForRide(rideId);
        if (made >= current.maxAttempts()) {
            handOver(rideId, HandoverReason.ATTEMPTS_EXHAUSTED);
            return;
        }
        List<Candidate> ranked;
        try {
            ranked = rankedCandidates(rideId, ride.get().pickup(), current);
        } catch (RoutingUnavailableException e) {
            handOver(rideId, HandoverReason.ROUTING_UNAVAILABLE);
            return;
        }
        if (ranked.isEmpty()) {
            handOver(rideId, HandoverReason.NO_CANDIDATE);
            return;
        }
        Optional<Candidate> chosen = firstStillAvailable(ranked);
        if (chosen.isEmpty()) {
            handOver(rideId, HandoverReason.NO_CANDIDATE);
            return;
        }
        offer(rideId, chosen.get(), made + 1, current);
    }

    /**
     * Premier candidat classé encore disponible, revérifié juste avant l'insertion : le classement a pu durer le temps
     * des appels au service d'itinéraires, pendant lesquels le chauffeur a pu fermer son service ou recevoir une
     * attribution manuelle. {@link DriverAvailability#lockIfAvailable} relit la disponibilité en verrouillant le service
     * ouvert du chauffeur, du même verrou que la fermeture du service ({@code ShiftService.close}) et l'attribution
     * manuelle ({@code RideService.assignByOperator}) : jusqu'à la fin de la transaction, le chauffeur ne peut plus ni
     * fermer ni être attribué à une autre course, et la proposition est insérée sur un état qui reste vrai. Un candidat
     * devenu indisponible, ou dont le service ouvert n'est plus celui de sa position, est écarté sans consommer de
     * tentative (le rang n'est pris qu'à l'insertion) ; les suivants sont essayés dans l'ordre du classement.
     *
     * <p>Ordre des verrous : verrou consultatif du module (pris en tête de {@link #start}, {@link #expireNext} et
     * {@link #withdraw}), puis lignes de service, un candidat à la fois dans l'ordre du classement. Les autres chemins
     * ({@code close}, attribution manuelle, course hélée) ne prennent jamais le verrou consultatif tant qu'ils tiennent
     * un verrou de service : l'écouteur {@link OperatorHandover} s'exécute après leur validation, dans sa propre
     * transaction. Aucun cycle n'est donc possible.
     */
    private Optional<Candidate> firstStillAvailable(List<Candidate> ranked) {
        for (Candidate candidate : ranked) {
            AvailableDriver ranking = candidate.driver();
            Optional<AvailableDriver> fresh = availability.lockIfAvailable(ranking.driverId());
            if (fresh.isPresent()
                    && fresh.get().shiftId().equals(ranking.shiftId())
                    && fresh.get().vehicleId().equals(ranking.vehicleId())) {
                return Optional.of(candidate);
            }
            log.info("Candidat au rang {} du classement devenu indisponible avant la proposition, suivant.",
                    ranked.indexOf(candidate) + 1);
        }
        return Optional.empty();
    }

    /** Candidats dans le rayon, classés par temps d'arrivée au départ. */
    private List<Candidate> rankedCandidates(UUID rideId, GeoPoint pickup, DispatchSettings current) {
        Set<UUID> excluded = new HashSet<>(offers.driversOfferedForRide(rideId));
        excluded.addAll(offers.driversWithPendingOffer());
        Map<UUID, AvailableDriver> byVehicle = new HashMap<>();
        List<ShiftOnVehicle> shifts = new ArrayList<>();
        for (AvailableDriver driver : availability.availableDrivers()) {
            if (excluded.contains(driver.driverId()) || byVehicle.containsKey(driver.vehicleId())) {
                continue;
            }
            // Seule la position du service ouvert de ce chauffeur compte, pas celle d'un service précédent du même
            // véhicule (ADR 0047, décision 2) : le début du service vient de l'API publique du module Chauffeurs.
            Optional<ShiftPeriod> shift = shiftQueries.findShift(driver.shiftId());
            if (shift.isPresent() && shift.get().isOpen()) {
                byVehicle.put(driver.vehicleId(), driver);
                shifts.add(new ShiftOnVehicle(driver.vehicleId(), driver.shiftId(), shift.get().startedAt()));
            }
        }
        if (byVehicle.isEmpty()) {
            return List.of();
        }
        List<Candidate> candidates = new ArrayList<>();
        for (VehiclePosition position : positions.findOnDutyWithin(shifts, pickup, current.searchRadiusMeters())) {
            RouteEstimate route = routing.route(position.point(), pickup);
            candidates.add(new Candidate(
                    byVehicle.get(position.vehicleId()), route.durationSeconds(), route.distanceMeters()));
        }
        return Candidate.ranked(candidates);
    }

    private void offer(UUID rideId, Candidate best, int attempt, DispatchSettings current) {
        Instant now = clock.instant();
        Instant expiresAt = now.plus(Duration.ofSeconds(current.offerTimeoutSeconds()));
        UUID offerId = ids.newId();
        AvailableDriver driver = best.driver();
        offers.insert(new DispatchOffers.NewOffer(
                offerId,
                rideId,
                driver.driverId(),
                driver.vehicleId(),
                driver.shiftId(),
                attempt,
                best.etaSeconds(),
                best.distanceMeters(),
                now,
                expiresAt));
        pushToDriver(driver, offerId, rideId, attempt, best, now, expiresAt);
        events.publishEvent(new DispatchOfferMade(offerId, rideId, driver.driverId(), attempt, expiresAt, now));
        log.info("Course {} : proposition {} au chauffeur {}, rang {}, échéance {}.", rideId, offerId,
                driver.driverId(), attempt, expiresAt);
    }

    /**
     * Pousse la proposition au chauffeur sur sa file personnelle ({@link DispatchRealtime}), après validation de la
     * transaction. La vue est celle de {@code getCurrentDispatchOffer}, construite sur la course relue dans cette
     * transaction (course vue du chauffeur : ni nom ni numéro du client).
     */
    private void pushToDriver(
            AvailableDriver driver, UUID offerId, UUID rideId, int attempt, Candidate best, Instant now, Instant expiresAt) {
        Optional<RideQueries.OfferedRide> ride = rideQueries.findOffered(rideId);
        if (ride.isEmpty()) {
            log.warn("Course {} introuvable pour la proposition {} : message temps réel non publié.", rideId, offerId);
            return;
        }
        DispatchOffers.StoredOffer stored = new DispatchOffers.StoredOffer(
                offerId,
                rideId,
                driver.driverId(),
                driver.vehicleId(),
                driver.shiftId(),
                attempt,
                OfferStatus.PENDING,
                best.etaSeconds(),
                best.distanceMeters(),
                now,
                expiresAt);
        realtime.offerMade(driver.driverId(), driver.vehicleId(), DispatchOfferView.of(stored, ride.get()));
    }

    private void handOver(UUID rideId, HandoverReason reason) {
        boolean handedOver = rides.handOverToOperator(rideId);
        log.info("Course {} : bascule chez l'opérateur ({}), effectuée : {}.", rideId, reason, handedOver);
    }
}
