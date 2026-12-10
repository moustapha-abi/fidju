package sn.fidju.dispatch;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import sn.fidju.dispatch.DispatchOffers.StoredOffer;
import sn.fidju.ride.RideAssignment;
import sn.fidju.ride.RideAssignment.DriverAssignment;
import sn.fidju.ride.RideQueries;
import sn.fidju.ride.RideQueries.OfferedRide;
import sn.fidju.shared.PassengerAccountMask;

/**
 * Réponses du chauffeur à une proposition de course (L1-DSP-01, partie 4b) : consultation de la proposition en attente
 * ({@code getCurrentDispatchOffer}), acceptation ({@code acceptDispatchOffer}) et refus ({@code declineDispatchOffer}).
 *
 * <p>Une proposition n'est visible et répondable que par son chauffeur, depuis la tablette du véhicule de la proposition
 * (contrat, section « Sécurité et rôles », règle « Tablette appelante » : « propositions d'attribution »). Une
 * proposition d'un autre chauffeur ou d'un autre véhicule est traitée comme inconnue ({@code 404 RESOURCE_NOT_FOUND}),
 * sans révéler son existence.
 *
 * <p><strong>Concurrence</strong> : acceptation, refus, expiration ({@link OfferExpiry}) et retrait prennent d'abord le
 * verrou consultatif unique du module ({@link DispatchOffers#lockProposals}), puis relisent la proposition : une seule
 * issue l'emporte, les autres voient le statut final qu'elle a écrit. La clôture reste une mise à jour conditionnelle
 * ({@code WHERE status = 'PENDING'}), dernière garde. L'ordre des verrous est celui de la partie 4a : verrou du module,
 * puis course, puis service du chauffeur ({@link RideAssignment#assign}).
 *
 * <p><strong>Délai</strong> : l'échéance ({@code expires_at}) est celle écrite à la proposition. Une réponse reçue à
 * l'échéance ou après reçoit {@code 409 OFFER_EXPIRED}, que la tâche d'expiration ait déjà clos la proposition ou non
 * (elle la clôt à sa prochaine pause) : la proposition reste alors {@code PENDING} et c'est elle qui propose la course
 * au suivant. Il en va de même d'un refus tardif.
 *
 * <p><strong>Refus</strong> : la proposition est close ({@code DECLINED}) et la course est proposée au candidat suivant ou
 * basculée chez l'opérateur ({@link DispatchAttribution#proposeNextAfterDecline}), comme après une expiration ; le
 * chauffeur qui refuse n'est pas reproposé pour cette course (décision du 21 novembre 2026). Le statut de la course ne
 * change pas. Le motif, texte libre facultatif, est contrôlé (500 caractères au plus) mais n'est conservé nulle part : ni
 * colonne, ni journal.
 *
 * <p>Journaux : identifiants, rangs et statuts seulement ; ni position, ni motif, ni numéro.
 */
@Component
class DispatchOfferResponses {

    private static final Logger log = LoggerFactory.getLogger(DispatchOfferResponses.class);

    private final DispatchOffers offers;
    private final DispatchAttribution attribution;
    private final RideAssignment assignment;
    private final RideQueries rideQueries;
    private final DispatchRealtime realtime;
    private final Clock clock;

    DispatchOfferResponses(
            DispatchOffers offers,
            DispatchAttribution attribution,
            RideAssignment assignment,
            RideQueries rideQueries,
            DispatchRealtime realtime,
            Clock clock) {
        this.offers = offers;
        this.attribution = attribution;
        this.assignment = assignment;
        this.rideQueries = rideQueries;
        this.realtime = realtime;
        this.clock = clock;
    }

    /**
     * Proposition en attente du chauffeur, pour la tablette de ce véhicule ; vide s'il n'en a pas, si son échéance est
     * atteinte (plus répondable, la tâche d'expiration va la clore), ou si elle est sur un autre véhicule.
     */
    @Transactional(readOnly = true)
    public Optional<DispatchOfferView> current(UUID driverId, UUID callingVehicleId) {
        Instant now = clock.instant();
        return offers.findPendingOfDriver(driverId)
                .filter(offer -> callingVehicleId != null && callingVehicleId.equals(offer.vehicleId()))
                .filter(offer -> !offer.isDueAt(now))
                .flatMap(offer -> rideQueries.findOffered(offer.rideId()).map(ride -> DispatchOfferView.of(offer, ride)));
    }

    /**
     * Acceptation : dans le délai, la course passe de {@code RECHERCHE} à {@code ACCEPTEE}, attribuée au chauffeur, à son
     * véhicule et à son service ouvert, par le module Courses ({@link RideAssignment#assign}, transition journalisée, auteur
     * le chauffeur) ; la proposition est close {@code ACCEPTED}. Réponse : la course (schéma {@code Ride}).
     *
     * <ul>
     *   <li>inconnue, d'un autre chauffeur ou d'un autre véhicule : {@code 404 RESOURCE_NOT_FOUND} ;
     *   <li>échéance atteinte, ou déjà expirée : {@code 409 OFFER_EXPIRED} ;
     *   <li>déjà acceptée, refusée ou retirée : {@code 409 OFFER_ALREADY_ANSWERED} ;
     *   <li>course plus en {@code RECHERCHE} (annulée, attribuée à la main entre-temps) : proposition retirée
     *       ({@code WITHDRAWN}, écrite malgré le refus) et {@code 409 OFFER_ALREADY_ANSWERED} ;
     *   <li>chauffeur plus disponible (service fermé, autre service, course en cours) : {@code 409 DRIVER_NOT_AVAILABLE},
     *       la proposition reste en attente et expire.
     * </ul>
     *
     * @param occurredAt heure du geste sur l'appareil, ou {@code null} ; information seulement (ADR 0015, point 6)
     */
    @Transactional(propagation = Propagation.MANDATORY, noRollbackFor = DispatchException.class)
    public JsonNode accept(UUID driverId, UUID callingVehicleId, UUID offerId, Instant occurredAt) {
        offers.lockProposals();
        Instant now = clock.instant();
        StoredOffer offer = answerable(driverId, callingVehicleId, offerId, now);

        DriverAssignment assigned =
                assignment.assign(offer.rideId(), driverId, offer.vehicleId(), offer.shiftId(), occurredAt);
        switch (assigned.result()) {
            case ASSIGNED -> {
                closeOrFail(offerId, OfferStatus.ACCEPTED, now);
                realtime.offerClosed(driverId, offer.vehicleId(), offerId, offer.rideId(), OfferStatus.ACCEPTED);
                log.info("Proposition {} acceptée : course {}, rang {}.", offerId, offer.rideId(), offer.attempt());
                // Vue du chauffeur : l'identifiant du compte passager est masqué (ADR 0069, décision 3).
                return PassengerAccountMask.applyTo(assigned.ride());
            }
            case RIDE_NOT_SEARCHING -> {
                closeOrFail(offerId, OfferStatus.WITHDRAWN, now);
                realtime.offerClosed(driverId, offer.vehicleId(), offerId, offer.rideId(), OfferStatus.WITHDRAWN);
                log.info("Proposition {} retirée à l'acceptation : la course {} n'est plus en recherche.", offerId,
                        offer.rideId());
                throw DispatchException.offerAlreadyAnswered();
            }
            case DRIVER_NOT_AVAILABLE -> {
                log.info("Proposition {} non acceptée : le chauffeur {} n'est plus disponible.", offerId, driverId);
                throw DispatchException.driverNotAvailable();
            }
        }
        throw new IllegalStateException("Issue d'attribution inconnue.");
    }

    /**
     * Refus : la proposition est close {@code DECLINED} et la course est proposée au candidat suivant, ou passe en
     * {@code DISPATCH_OPERATEUR} si les candidats ou les tentatives sont épuisés ; le statut de la course ne change pas
     * sur le refus lui-même. Mêmes refus que {@link #accept} pour une proposition inconnue ({@code 404}), échue
     * ({@code 409 OFFER_EXPIRED}) ou déjà traitée ({@code 409 OFFER_ALREADY_ANSWERED}). Réponse : la proposition, au
     * statut {@code DECLINED}.
     */
    @Transactional(propagation = Propagation.MANDATORY, noRollbackFor = DispatchException.class)
    public DispatchOfferView decline(UUID driverId, UUID callingVehicleId, UUID offerId) {
        offers.lockProposals();
        Instant now = clock.instant();
        StoredOffer offer = answerable(driverId, callingVehicleId, offerId, now);

        closeOrFail(offerId, OfferStatus.DECLINED, now);
        realtime.offerClosed(driverId, offer.vehicleId(), offerId, offer.rideId(), OfferStatus.DECLINED);
        log.info("Proposition {} refusée : course {}, rang {}.", offerId, offer.rideId(), offer.attempt());
        attribution.proposeNextAfterDecline(offer.rideId());

        OfferedRide ride = rideQueries.findOffered(offer.rideId()).orElseThrow(
                () -> new IllegalStateException("Course de la proposition " + offerId + " introuvable."));
        return DispatchOfferView.of(offer.withStatus(OfferStatus.DECLINED), ride);
    }

    /**
     * Rejeu d'une acceptation déjà traitée : la course est relue dans son état actuel, vue par ce chauffeur depuis cette
     * tablette ({@link RideQueries#findForDriver}), pour ne pas rejouer un numéro de client que le chauffeur ne doit plus
     * recevoir (ADR 0019).
     *
     * @throws DispatchException {@code 404 RESOURCE_NOT_FOUND} si la course n'est plus la sienne sur ce véhicule
     */
    @Transactional(readOnly = true, noRollbackFor = DispatchException.class)
    public JsonNode replayedAcceptance(UUID driverId, UUID callingVehicleId, UUID offerId) {
        return offers.findById(offerId)
                .filter(offer -> offer.driverId().equals(driverId))
                .flatMap(offer -> callingVehicleId == null
                        ? Optional.<JsonNode>empty()
                        : rideQueries.findForDriver(offer.rideId(), driverId, callingVehicleId))
                .map(PassengerAccountMask::applyTo)
                .orElseThrow(DispatchException::offerNotFound);
    }

    /** Proposition du chauffeur, encore en attente et dans son délai ; sinon le refus qui convient. */
    private StoredOffer answerable(UUID driverId, UUID callingVehicleId, UUID offerId, Instant now) {
        StoredOffer offer = offers.findById(offerId)
                .filter(found -> found.driverId().equals(driverId))
                .filter(found -> callingVehicleId != null && callingVehicleId.equals(found.vehicleId()))
                .orElseThrow(DispatchException::offerNotFound);
        switch (offer.status()) {
            case PENDING -> {
                if (offer.isDueAt(now)) {
                    throw DispatchException.offerExpired();
                }
                return offer;
            }
            case EXPIRED -> throw DispatchException.offerExpired();
            case ACCEPTED, DECLINED, WITHDRAWN -> throw DispatchException.offerAlreadyAnswered();
        }
        throw new IllegalStateException("Statut de proposition inconnu.");
    }

    /** Clôture sous le verrou du module : un échec ne peut venir que d'une incohérence, qui annule la transaction. */
    private void closeOrFail(UUID offerId, OfferStatus finalStatus, Instant now) {
        if (!offers.close(offerId, finalStatus, now)) {
            throw new IllegalStateException("Proposition " + offerId + " déjà close sous le verrou du module.");
        }
    }
}
