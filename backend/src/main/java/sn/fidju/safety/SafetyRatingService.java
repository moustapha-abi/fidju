package sn.fidju.safety;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.fidju.account.Role;
import sn.fidju.ride.RideQueries;
import sn.fidju.ride.RideQueries.RideParties;
import sn.fidju.shared.IdGenerator;

/**
 * Notation d'une course, {@code rateRide} (L1-SAF-02, partie 1, issue #421). Le passager de la course note le chauffeur
 * attribué ; le chauffeur attribué note le passager. Contrôles, dans cet ordre :
 *
 * <ol>
 *   <li>course inconnue, ou dont l'appelant n'est ni le chauffeur attribué (depuis la tablette du véhicule de la course)
 *       ni le passager ({@link SafetyRules#raisingRole}) : {@code 404 RESOURCE_NOT_FOUND}, la même réponse dans les deux
 *       cas, comme pour {@code triggerSafetyAlert}, pour ne pas révéler l'existence d'une course ;
 *   <li>course hors {@code TERMINEE} et {@code PAYEE} : {@code 409 RIDE_NOT_FINISHED} ;
 *   <li>note déjà donnée par cet auteur pour cette course : {@code 409 RATING_ALREADY_SUBMITTED}, garanti par la
 *       contrainte unique de la base, sans lecture préalable : deux requêtes simultanées de clés différentes ne
 *       produisent qu'une note.
 * </ol>
 *
 * <p>La note porte l'heure du serveur à sa réception ({@link Clock}), jamais l'heure de l'appareil (ADR 0033, ADR 0015).
 * Ne fait rien en cas de refus : d'où {@code noRollbackFor}, pour que le refus, mémorisé avec la clé d'idempotence dans
 * la même transaction, ne l'annule pas.
 *
 * <p>Aucune note, aucun commentaire, aucun nom dans les journaux : la course, la note enregistrée, le compte de l'auteur
 * et son rôle seulement.
 */
@Service
class SafetyRatingService {

    private static final Logger log = LoggerFactory.getLogger(SafetyRatingService.class);

    private final RideQueries rides;
    private final SafetyRatingRepository ratings;
    private final IdGenerator ids;
    private final Clock clock;

    SafetyRatingService(RideQueries rides, SafetyRatingRepository ratings, IdGenerator ids, Clock clock) {
        this.rides = rides;
        this.ratings = ratings;
        this.ids = ids;
        this.clock = clock;
    }

    /**
     * Enregistre la note.
     *
     * @return la note telle que son auteur la reçoit (schéma {@code Rating})
     * @throws SafetyException {@code 404 RESOURCE_NOT_FOUND}, {@code 409 RIDE_NOT_FINISHED} ou
     *     {@code 409 RATING_ALREADY_SUBMITTED}
     */
    @Transactional(noRollbackFor = SafetyException.class)
    RatingView rate(SafetyCaller caller, SafetyRatingOrder order) {
        RideParties ride = rides.findParties(order.rideId()).orElseThrow(SafetyException::rideNotFound);
        Role role = SafetyRules.raisingRole(caller, ride).orElseThrow(SafetyException::rideNotFound);
        if (!SafetyRatingRules.isRateable(ride.status())) {
            throw SafetyException.rideNotFinished();
        }
        UUID target = SafetyRatingRules.target(role, ride).orElse(null);
        if (role == Role.PASSENGER && target == null) {
            // Course terminée sans chauffeur attribué : état impossible, mais aucune personne à noter.
            throw SafetyException.rideNotFinished();
        }
        Instant createdAt = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        UUID id = ids.newId();
        if (!ratings.insert(
                id, ride.rideId(), caller.userId(), role.name(), target, order.score(), order.comment(), createdAt)) {
            throw SafetyException.ratingAlreadySubmitted();
        }
        log.info(
                "Note {} enregistrée pour la course {} par le compte {} ({}).",
                id,
                ride.rideId(),
                caller.userId(),
                role.name());
        // Le chauffeur ne reçoit jamais l'identifiant du compte du passager (ADR 0069, décision 3). La route est
        // réservée à PASSENGER et DRIVER (aucun accès au titre du back-office) : le rôle effectif de l'auteur décide,
        // même si son jeton porte aussi un rôle du back-office.
        UUID targetShown = role == Role.DRIVER ? null : target;
        return new RatingView(
                id,
                ride.rideId(),
                RatingView.Rater.of(caller.userId(), role),
                targetShown,
                order.score(),
                order.comment(),
                createdAt);
    }
}
