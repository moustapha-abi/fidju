package sn.fidju.ride;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.function.Predicate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import sn.fidju.account.ActivePassengerLock;
import sn.fidju.account.Role;
import sn.fidju.driver.AvailableDriver;
import sn.fidju.driver.DriverAvailability;
import sn.fidju.driver.OpenShift;
import sn.fidju.driver.ShiftQueries;
import sn.fidju.fleet.FleetService;
import sn.fidju.fleet.Vehicle;
import sn.fidju.pricing.CurrentFare;
import sn.fidju.pricing.EstimateCheck;
import sn.fidju.pricing.FareService;
import sn.fidju.pricing.PriceEstimates;
import sn.fidju.pricing.PromoCodeRedemption;
import sn.fidju.pricing.PromoCodeRedemptions;
import sn.fidju.ride.RideRepository.NewRideEvent;
import sn.fidju.ride.RideViews.RideEventPage;
import sn.fidju.ride.RideViews.RideEventView;
import sn.fidju.ride.RideViews.RidePage;
import sn.fidju.ride.RideViews.RideView;
import sn.fidju.ride.RideViews.VehicleSummary;
import sn.fidju.shared.CallingTablet;
import sn.fidju.shared.GeoPoint;
import sn.fidju.shared.IdGenerator;
import sn.fidju.tracking.ServiceZones;

/**
 * Courses : création d'une course hélée (L1-RID-03), création d'une course saisie par l'opérateur (L1-RID-02),
 * création d'une course commandée depuis l'app passager ({@code createPassengerRide}, L1-RID-01, partie « cœur »),
 * arrivée au point de prise en charge, démarrage et fin de la course par le chauffeur (L1-RID-04, parties 3a et 3b),
 * annulation avec motif (L1-RID-04, partie 1), destination d'une course hélée en cours ({@code setRideDropoff}, L1-RID-03), consultation d'une course, de son journal des transitions (L1-RID-04)
 * et liste des courses ; bascule en dispatch opérateur, file des demandes sans chauffeur et attribution manuelle (L1-DSP-02, partie 1) ; passage à {@code PAYEE}
 * sur un paiement réussi, demandé par le module {@code payment} ({@link RidePaymentUpdates}, L1-PAY-01, partie 1).
 *
 * <p>Les créations et l'annulation exigent une transaction en cours, celle de {@link RideIdempotency}, qui mémorise la
 * réponse avec la clé {@code Idempotency-Key} quand elle est fournie. Elles font tous leurs contrôles avant d'écrire, et un refus
 * ({@link RideException}) ne marque pas la transaction comme à annuler : le refus est mémorisé dans la même transaction.
 *
 * <p>Création d'une course hélée ({@code createHailedRide}), dans cet ordre :
 *
 * <ol>
 *   <li>service ouvert du chauffeur, verrouillé par le module Chauffeurs jusqu'à la fin de la transaction (une
 *       fermeture concurrente attend ; deux créations du même chauffeur passent l'une après l'autre) ; aucun :
 *       {@code 409 NO_OPEN_SHIFT} ;
 *   <li>course active du chauffeur ({@code ACCEPTEE}, {@code SUR_PLACE} ou {@code EN_COURSE}) :
 *       {@code 409 RIDE_IN_PROGRESS} ;
 *   <li>arrivée donnée hors de la zone de service : {@code 422 OUTSIDE_SERVICE_AREA} (même règle que
 *       {@code setRideDropoff}) ;
 *   <li>course écrite au statut {@code EN_COURSE} sur le véhicule et le service du chauffeur, jamais sur un véhicule
 *       envoyé par le client ; prix annoncé égal au tarif en vigueur lu dans le module Tarification (ADR 0007) ;
 *       transition écrite dans le journal des événements de course ; événement {@link RideStatusChanged} publié.
 * </ol>
 *
 * <p>Création d'une course saisie par l'opérateur ({@code createOperatorRide}), dans cet ordre :
 *
 * <ol>
 *   <li>mode de paiement {@code ORANGE_MONEY} : {@code 422 PAYMENT_PROVIDER_NOT_AVAILABLE} (lot 2) ;
 *   <li>estimation contrôlée par le module Tarification ({@link PriceEstimates#check}), qui verrouille en partage la
 *       version du tarif en vigueur jusqu'à la fin de la transaction : inconnue ou demandée par un autre compte,
 *       {@code 404 RESOURCE_NOT_FOUND} ; expirée ou antérieure à une modification du tarif,
 *       {@code 422 ESTIMATE_EXPIRED} ; demandée pour un autre numéro de client, {@code 404 RESOURCE_NOT_FOUND} (le
 *       contrat ne donne pas de code pour ce cas : choix à confirmer par l'architecte) ;
 *   <li>départ ou arrivée hors de la zone de service : {@code 422 OUTSIDE_SERVICE_AREA} (le contrat ne lie pas les lieux
 *       de la course aux points de l'estimation : ils sont contrôlés à leur tour) ;
 *   <li>course écrite au statut {@code DEMANDEE}, sans chauffeur, avec le prix annoncé, la réduction et le montant dû de
 *       l'estimation ; puis passage à {@code RECHERCHE}, action du système. Chaque transition est écrite dans le
 *       journal des événements de course et publiée ({@link RideStatusChanged}). Après validation de la transaction,
 *       le module {@code dispatch} reçoit l'événement vers {@code RECHERCHE} et fait basculer la course en
 *       {@code DISPATCH_OPERATEUR} ({@link #handOverToOperator}, L1-DSP-02) : aussitôt, même si un chauffeur est
 *       disponible, tant que l'attribution automatique (L1-DSP-01) n'existe pas (décision du product owner du
 *       1er novembre 2026). La réponse de la création, et la réponse mémorisée avec la clé d'idempotence, donnent la
 *       course au statut {@code RECHERCHE} : la bascule suit la création. Les SMS au client (L1-NOT-01) ne sont pas
 *       réalisés.
 * </ol>
 *
 * <p>Heures : création et transitions à l'heure de réception par le serveur, qui seule fait foi. L'heure du geste sur
 * la tablette ({@code occurredAt}) est une information conservée telle quelle sur l'événement de course et dans
 * {@link RideStatusChanged} ; elle n'est jamais un motif de refus (ADR 0015, point 6).
 *
 * <p>Code promotionnel (L1-PRC-02) : une course créée sur une estimation qui en porte un enregistre son usage par
 * {@link PromoCodeRedemptions#redeem}, dans la même transaction, avec une nouvelle vérification des usages restants
 * ({@code 422 PROMO_CODE_EXHAUSTED}, {@code 422 PROMO_CODE_PASSENGER_LIMIT_REACHED}) ; refusée, aucune course n'est
 * créée. Code, réduction et montant dû sont figés sur la course. Une course hélée n'en porte jamais.
 *
 * <p>Journaux : identifiants de la course, des comptes ({@code sub}), du service, du véhicule et de l'estimation, et
 * compteurs ; jamais une coordonnée, un libellé de lieu, un nom, un numéro ni une indication saisie.
 */
@Service
class RideService implements RideAssignment, RidePaymentUpdates {

    private static final Logger log = LoggerFactory.getLogger(RideService.class);

    /** Texte fixe du refus {@code PASSENGER_RIDE_ALREADY_OPEN} : aucune course, aucun compte, lieu ni statut. */
    static final String ALREADY_OPEN_DETAIL =
            "Une course est déjà ouverte : attendre sa fin, son paiement ou l'annuler avant d'en commander une autre.";

    private final RideRepository rides;
    private final ShiftQueries shifts;
    private final DriverAvailability availability;
    private final FareService fares;
    private final PriceEstimates estimates;
    private final PromoCodeRedemptions promoCodes;
    private final FleetService fleet;
    private final ServiceZones serviceZones;
    private final IdGenerator ids;
    private final Clock clock;
    private final ApplicationEventPublisher events;
    private final RideRealtimeMessages realtime;
    private final ObjectMapper mapper;
    private final MobilePaymentTimeouts mobilePaymentTimeouts;
    private final RideDrivers drivers;

    private final ActivePassengerLock passengers;

    RideService(
            RideRepository rides,
            ShiftQueries shifts,
            DriverAvailability availability,
            FareService fares,
            PriceEstimates estimates,
            PromoCodeRedemptions promoCodes,
            FleetService fleet,
            ServiceZones serviceZones,
            IdGenerator ids,
            Clock clock,
            ApplicationEventPublisher events,
            RideRealtimeMessages realtime,
            ObjectMapper mapper,
            MobilePaymentTimeouts mobilePaymentTimeouts,
            RideDrivers drivers,
            ActivePassengerLock passengers) {
        this.rides = rides;
        this.shifts = shifts;
        this.availability = availability;
        this.fares = fares;
        this.estimates = estimates;
        this.promoCodes = promoCodes;
        this.fleet = fleet;
        this.serviceZones = serviceZones;
        this.ids = ids;
        this.clock = clock;
        this.events = events;
        this.realtime = realtime;
        this.mapper = mapper;
        this.mobilePaymentTimeouts = mobilePaymentTimeouts;
        this.drivers = drivers;
        this.passengers = passengers;
    }

    /**
     * Course hélée du chauffeur ({@code createHailedRide}).
     *
     * @param pickup départ, déjà contrôlé
     * @param dropoff arrivée déjà contrôlée, ou {@code null}
     * @param occurredAt heure du geste sur la tablette, tronquée, conservée comme information ; ou {@code null}
     */
    @Transactional(propagation = Propagation.MANDATORY, noRollbackFor = RideException.class)
    public RideView createHailedRide(
            UUID driverId, CallingTablet tablet, GeoPoint pickup, Place dropoff, Instant occurredAt) {
        // Règle « Tablette appelante » : un service ouvert sur un autre véhicule que celui de la tablette appelante
        // n'est pas un service ouvert pour cette tablette (409 NO_OPEN_SHIFT).
        OpenShift shift = shifts.lockOpenShiftOfDriver(driverId)
                .filter(open -> tablet.isOn(open.vehicleId()))
                .orElseThrow(() -> new RideException(
                        RideErrorCode.NO_OPEN_SHIFT, "Ouvrez votre service avant de démarrer une course."));
        if (rides.hasActiveRide(driverId)) {
            throw new RideException(RideErrorCode.RIDE_IN_PROGRESS, "Vous avez déjà une course en cours.");
        }
        if (dropoff != null && !serviceZones.isInServiceArea(dropoff.point())) {
            throw new RideException(
                    RideErrorCode.OUTSIDE_SERVICE_AREA, "L'arrivée est en dehors de la zone de service.");
        }

        CurrentFare fare = fares.currentFare();
        Instant now = now();
        StoredRide ride = StoredRide.hailed(ids.newId(), shift, pickup, dropoff, fare, now);
        rides.insert(ride);
        RideStatusChanged.Actor driver = new RideStatusChanged.Actor(driverId, Role.DRIVER);
        recordTransition(null, ride, driver, occurredAt, now);
        log.info(
                "Course hélée {} créée par le chauffeur {} sur le service {} (véhicule {}), version {}, révision {}.",
                ride.id(),
                driverId,
                shift.shiftId(),
                shift.vehicleId(),
                ride.version(),
                ride.revision());
        return view(ride, new RideReader(driverId, Set.of(Role.DRIVER), shift.vehicleId()), new HashMap<>());
    }

    /**
     * Course saisie par l'opérateur pour un client qui appelle ({@code createOperatorRide}).
     *
     * @param operator opérateur auteur ({@code sub} du jeton), qui doit avoir demandé l'estimation
     * @param reader lecteur de la réponse (l'opérateur et ses rôles)
     * @param order corps déjà contrôlé
     */
    @Transactional(propagation = Propagation.MANDATORY, noRollbackFor = RideException.class)
    public RideView createOperatorRide(UUID operator, RideReader reader, OperatorRideOrder order) {
        if (order.paymentMethod() == PaymentMethod.ORANGE_MONEY) {
            throw new RideException(
                    RideErrorCode.PAYMENT_PROVIDER_NOT_AVAILABLE,
                    "Le paiement par Orange Money n'est pas encore ouvert : choisir les espèces ou Wave.");
        }
        EstimateCheck check = estimates.check(order.priceEstimateId(), operator, order.customer().phone());
        EstimateCheck.Valid estimate = switch (check) {
            case EstimateCheck.Valid valid -> valid;
            case EstimateCheck.Unknown unknown -> throw new RideException(
                    RideErrorCode.RESOURCE_NOT_FOUND, "Estimation de prix inconnue.");
            case EstimateCheck.Expired expired -> throw new RideException(
                    RideErrorCode.ESTIMATE_EXPIRED,
                    "L'estimation de prix a expiré ou le tarif a changé : demander une nouvelle estimation.");
            case EstimateCheck.CustomerPhoneMismatch mismatch -> throw new RideException(
                    RideErrorCode.RESOURCE_NOT_FOUND,
                    "Estimation de prix inconnue pour ce numéro de client : demander une nouvelle estimation.");
        };
        checkServiceArea(order.pickup(), order.dropoff());

        Instant now = now();
        RideStatusChanged.Actor actor = new RideStatusChanged.Actor(operator, Role.OPERATOR);
        UUID rideId = ids.newId();
        // Avant toute écriture de la course : un refus du code n'a rien à annuler et est mémorisé avec la clé.
        String promoCode = redeemPromoCode(estimate.estimateId(), rideId);
        StoredRide requested = StoredRide.requestedByOperator(rideId, order, estimate, now, promoCode);
        rides.insert(requested);
        recordTransition(null, requested, actor, null, now);

        // Passage aussitôt à RECHERCHE, action du système. Le module dispatch reçoit l'événement après validation et
        // fait basculer la course chez l'opérateur (L1-DSP-02) : aussitôt, tant que l'attribution automatique
        // (L1-DSP-01) n'existe pas.
        StoredRide searching = requested.movedTo(RideStatus.RECHERCHE);
        rides.updateStatus(requested, searching);
        recordTransition(requested, searching, null, null, now);

        log.info(
                "Course {} saisie par l'opérateur {} sur l'estimation {} : statut {}, version {}, révision {}.",
                searching.id(),
                operator,
                estimate.estimateId(),
                searching.status(),
                searching.version(),
                searching.revision());
        return view(searching, reader, new HashMap<>());
    }

    /**
     * Course commandée depuis l'app passager ({@code createPassengerRide}, L1-RID-01, partie « cœur »), dans cet ordre :
     *
     * <ol>
     *   <li>mode de paiement {@code ORANGE_MONEY} : {@code 422 PAYMENT_PROVIDER_NOT_AVAILABLE} (lot 2), comme côté
     *       opérateur ;
     *   <li>estimation contrôlée par le module Tarification ({@link PriceEstimates#check}, sans numéro de client), qui
     *       verrouille en partage la version du tarif en vigueur jusqu'à la fin de la transaction : inconnue, anonyme
     *       (non enregistrée) ou demandée par un autre compte, {@code 404 RESOURCE_NOT_FOUND} ; expirée ou antérieure
     *       à une modification du tarif, {@code 422 ESTIMATE_EXPIRED} ;
     *   <li>arrivée hors de la zone de service : {@code 422 OUTSIDE_SERVICE_AREA}, aucune course créée (ADR 0061,
     *       décision 4 ; le contrat ne lie pas les lieux du corps aux points de l'estimation). Aucun contrôle de zone
     *       sur le départ : le contrat ne l'impose pas ;
     *   <li>passager qui a déjà une course ouverte ({@link RideStatus#isOpenForPassengerOrder}) : {@code 409
     *       PASSENGER_RIDE_ALREADY_OPEN} (ADR 0069), aucune course créée, texte fixe, refus mémorisé avec la clé. Lecture
     *       préalable, puis insertion dans un point de sauvegarde que la violation de l'index
     *       {@code rides_open_passenger_uk} (V45) annule : deux commandes simultanées ne créent qu'une course ;
     *   <li>course écrite au statut {@code DEMANDEE}, d'origine {@code APP}, avec le compte du passager, sans chauffeur,
     *       avec le prix annoncé, la réduction et le montant dû de l'estimation ; mode de paiement : une intention, rien
     *       n'est débité (ADR 0009) ; puis passage à {@code RECHERCHE}, action du système. Chaque transition est écrite
     *       dans le journal des événements de course (auteur : le passager pour la création, {@code SYSTEM} pour
     *       {@code RECHERCHE}) et publiée ({@link RideStatusChanged}). Après validation, le module {@code dispatch}
     *       prend le relais sur l'événement vers {@code RECHERCHE} (ADR 0039, ADR 0063, décision 5), sans changement
     *       ici. La réponse, et la réponse mémorisée avec la clé d'idempotence, donnent la course au statut
     *       {@code RECHERCHE}.
     * </ol>
     *
     * <p>Code promotionnel : usage enregistré après le contrôle de la course ouverte, avant l'insertion (voir la
     * description de la classe).
     *
     * <p>Hors de cette partie : contrôle du repère ({@code landmarkId}), lecture de la
     * course par le passager, SMS et notifications (L1-NOT-01).
     *
     * @param passenger passager auteur ({@code sub} du jeton), qui doit avoir demandé l'estimation
     * @param reader lecteur de la réponse (le passager et ses rôles)
     * @param order corps déjà contrôlé
     */
    @Transactional(propagation = Propagation.MANDATORY, noRollbackFor = RideException.class)
    public RideView createPassengerRide(UUID passenger, RideReader reader, PassengerRideOrder order) {
        // Suppression du compte en concurrence (L1-ACC-03) : attendue, puis refusée.
        passengers.lockActive(passenger);
        if (order.paymentMethod() == PaymentMethod.ORANGE_MONEY) {
            throw new RideException(
                    RideErrorCode.PAYMENT_PROVIDER_NOT_AVAILABLE,
                    "Le paiement par Orange Money n'est pas encore ouvert : choisir les espèces ou Wave.");
        }
        EstimateCheck check = estimates.check(order.priceEstimateId(), passenger, null);
        EstimateCheck.Valid estimate = switch (check) {
            case EstimateCheck.Valid valid -> valid;
            case EstimateCheck.Unknown unknown -> throw new RideException(
                    RideErrorCode.RESOURCE_NOT_FOUND, "Estimation de prix inconnue.");
            case EstimateCheck.Expired expired -> throw new RideException(
                    RideErrorCode.ESTIMATE_EXPIRED,
                    "L'estimation de prix a expiré ou le tarif a changé : demander une nouvelle estimation.");
            // Une estimation du passager n'a jamais de numéro de client : cas non atteignable, rendu comme inconnue.
            case EstimateCheck.CustomerPhoneMismatch mismatch -> throw new RideException(
                    RideErrorCode.RESOURCE_NOT_FOUND, "Estimation de prix inconnue.");
        };
        if (!serviceZones.isInServiceArea(order.dropoff().point())) {
            throw new RideException(
                    RideErrorCode.OUTSIDE_SERVICE_AREA, "L'arrivée est en dehors de la zone de service.");
        }

        Instant now = now();
        RideStatusChanged.Actor actor = new RideStatusChanged.Actor(passenger, Role.PASSENGER);
        UUID rideId = ids.newId();
        // Une seule course ouverte par passager (ADR 0069). La lecture évite d'écrire pour un refus évident ; la
        // garantie est l'index rides_open_passenger_uk (V45) : deux commandes simultanées passent la lecture, la seconde
        // insertion le viole. L'insertion se fait dans un point de sauvegarde, annulé sur cette violation : la
        // transaction reste utilisable et le refus est mémorisé avec la clé, comme tout refus métier.
        if (rides.hasOpenRide(passenger)) {
            throw alreadyOpen();
        }
        // Usage du code après la lecture ci-dessus (une course déjà ouverte prime sur un code épuisé) et avant
        // l'insertion : un refus du code n'a rien à annuler. Le point de sauvegarde rend l'usage si l'insertion perd
        // contre une commande simultanée.
        rides.markBeforePromoCodeUsage();
        String promoCode;
        try {
            promoCode = redeemPromoCode(estimate.estimateId(), rideId);
        } catch (RideException refusal) {
            // Commande simultanée du même passager : elle a pu prendre le dernier usage pendant l'attente du verrou du
            // code. La course ouverte, relue après l'attente, prime sur le refus du code (contrat,
            // createPassengerRide, « Deux commandes simultanées »).
            if (rides.hasOpenRide(passenger)) {
                throw alreadyOpen();
            }
            throw refusal;
        }
        StoredRide requested =
                StoredRide.requestedByPassenger(rideId, passenger, order, estimate, now, promoCode);
        if (!rides.insertUnlessPassengerHasOpenRide(requested)) {
            rides.undoPromoCodeUsage();
            throw alreadyOpen();
        }
        recordTransition(null, requested, actor, null, now);

        // Passage aussitôt à RECHERCHE, action du système : le module dispatch prend le relais sur l'événement.
        StoredRide searching = requested.movedTo(RideStatus.RECHERCHE);
        rides.updateStatus(requested, searching);
        recordTransition(requested, searching, null, null, now);

        log.info(
                "Course {} commandée par le passager {} sur l'estimation {} : statut {}, version {}, révision {}.",
                searching.id(),
                passenger,
                estimate.estimateId(),
                searching.status(),
                searching.version(),
                searching.revision());
        return view(searching, reader, new HashMap<>());
    }

    private static RideException alreadyOpen() {
        // Ni l'identifiant du compte ni le message de la base, ni dans ce journal ni dans le corps.
        log.info("Commande d'un passager refusée : une course est déjà ouverte.");
        return new RideException(RideErrorCode.PASSENGER_RIDE_ALREADY_OPEN, ALREADY_OPEN_DETAIL);
    }

    /**
     * Enregistre l'usage du code de l'estimation pour la course {@code rideId}, dans la transaction en cours.
     *
     * @return le code appliqué, ou {@code null} si l'estimation n'en porte pas
     * @throws RideException code épuisé ou limite du passager atteinte depuis l'estimation : rien n'est écrit
     */
    private String redeemPromoCode(UUID estimateId, UUID rideId) {
        PromoCodeRedemption redemption = promoCodes.redeem(estimateId, rideId);
        return switch (redemption) {
            case PromoCodeRedemption.NoCode none -> null;
            case PromoCodeRedemption.Redeemed redeemed -> redeemed.code();
            case PromoCodeRedemption.Exhausted exhausted -> throw new RideException(
                    RideErrorCode.PROMO_CODE_EXHAUSTED, "Ce code promotionnel a atteint son nombre d'utilisations.");
            case PromoCodeRedemption.PassengerLimitReached limit -> throw new RideException(
                    RideErrorCode.PROMO_CODE_PASSENGER_LIMIT_REACHED,
                    "Ce code promotionnel a déjà été utilisé le nombre de fois permis pour ce passager.");
        };
    }

    /**
     * Annulation d'une course avec motif ({@code cancelRide}, L1-RID-04, partie 1), dans cet ordre :
     *
     * <ol>
     *   <li>course lue et verrouillée jusqu'à la fin de la transaction ({@link RideRepository#lockById}) : une autre
     *       annulation ou transition de la même course attend, puis relit l'état validé ; deux annulations simultanées
     *       ne font donc qu'une transition, la seconde reçoit {@code 409 RIDE_NOT_CANCELLABLE} ;
     *   <li>course inconnue ou hors du périmètre d'annulation de l'appelant ({@link RideRules#cancellationRole}) :
     *       {@code 404 RESOURCE_NOT_FOUND}, comme {@code getRide}, pour ne pas révéler son existence ;
     *   <li>statut non annulable ({@link RideRules#isCancellable}) : {@code 409 RIDE_NOT_CANCELLABLE} ;
     *   <li>course écrite au statut {@code ANNULEE} avec son annulation (auteur, rôle, motif, statut de départ, heure de
     *       réception), {@code version} et {@code revision} avancées de 1 ; transition écrite dans le journal des
     *       événements de course ; événement {@link RideStatusChanged} publié. Le chauffeur attribué garde la course
     *       dans son historique, et l'index de course active ne le retient plus.
     * </ol>
     *
     * <p>Messages WebSocket : publiés par {@link #recordTransition} ({@code realtime.statusChanged}), dans les vues du
     * back-office, du passager et du chauffeur. Hors de cette partie : information du passager et du chauffeur (push,
     * SMS, L1-NOT-01 : l'événement suffit à ses futurs consommateurs).
     *
     * <p>Code promotionnel (L1-PRC-02) : l'usage de la course annulée est libéré dans la même transaction ; la réduction
     * et le code restent écrits sur la course.
     *
     * <p>Minimisation : la position facultative du corps n'a ni colonne ni journal (aucun consommateur) ; elle n'est
     * conservée qu'au travers de l'empreinte d'idempotence calculée par le contrôleur ; c'est une pseudonymisation,
     * pas une anonymisation, supprimée avec la clé (#115). Le motif, texte libre, n'est jamais journalisé.
     *
     * @param reader appelant et ses rôles
     * @param order corps déjà contrôlé
     */
    @Transactional(propagation = Propagation.MANDATORY, noRollbackFor = RideException.class)
    public RideView cancel(UUID rideId, RideReader reader, RideCancellationOrder order) {
        StoredRide ride = rides.lockById(rideId).orElseThrow(RideException::notFound);
        Role role = RideRules.cancellationRole(reader, ride).orElseThrow(RideException::notFound);
        if (!RideRules.isCancellable(ride.status())) {
            throw new RideException(
                    RideErrorCode.RIDE_NOT_CANCELLABLE,
                    "La course ne peut plus être annulée : elle est déjà prise en charge ou close.");
        }

        Instant now = now();
        StoredRide cancelled = rides.updateStatus(ride, ride.cancelled(reader.userId(), role, order.reason(), now));
        recordTransition(ride, cancelled, new RideStatusChanged.Actor(reader.userId(), role), order.occurredAt(), now);
        // L'usage du code est rendu dans la même transaction (L1-PRC-02) ; sans effet sur une course sans code.
        promoCodes.release(cancelled.id());
        log.info(
                "Course {} annulée par {} ({}) depuis le statut {} : version {}, révision {}.",
                cancelled.id(),
                reader.userId(),
                role,
                ride.status(),
                cancelled.version(),
                cancelled.revision());
        return view(cancelled, reader, new HashMap<>());
    }

    /**
     * Arrivée du chauffeur au point de prise en charge ({@code markRideArrived}, L1-RID-04) : {@code ACCEPTEE} →
     * {@code SUR_PLACE}. Voir {@link #driverTransition}.
     */
    @Transactional(propagation = Propagation.MANDATORY, noRollbackFor = RideException.class)
    public RideView markArrived(UUID rideId, RideReader reader, RideTransitionOrder order) {
        return driverTransition(
                rideId, reader, order, RideStatus.ACCEPTEE, RideRules::mayMarkArrived, StoredRide::arrived);
    }

    /**
     * Démarrage de la course, prise en charge du passager ({@code startRide}, L1-RID-04) : {@code SUR_PLACE} →
     * {@code EN_COURSE}, heure de prise en charge ({@code startedAt}) renseignée. Au-delà, la course n'est plus
     * annulable ({@link RideRules#isCancellable}) et le numéro du passager n'est plus livré à la tablette (ADR 0019,
     * {@link RideRules#driverSeesCustomerPhone}). Voir {@link #driverTransition}.
     */
    @Transactional(propagation = Propagation.MANDATORY, noRollbackFor = RideException.class)
    public RideView start(UUID rideId, RideReader reader, RideTransitionOrder order) {
        return driverTransition(
                rideId, reader, order, RideStatus.SUR_PLACE, RideRules::mayStart, StoredRide::started);
    }

    /**
     * Fin de course par le chauffeur ({@code completeRide}, L1-RID-04, partie 3b) : {@code EN_COURSE} →
     * {@code TERMINEE}, dans cet ordre :
     *
     * <ol>
     *   <li>course lue et verrouillée jusqu'à la fin de la transaction ({@link RideRepository#lockById}), comme pour
     *       {@link #driverTransition} : une autre transition, un encaissement ou une annulation de la même course
     *       attend, puis relit l'état validé ;
     *   <li>course inconnue, attribuée à un autre chauffeur, ou rattachée à un autre véhicule que celui de la tablette
     *       appelante : {@code 404 RESOURCE_NOT_FOUND}, comme {@code getRide} ;
     *   <li>statut autre que {@code EN_COURSE} : {@code 409 INVALID_RIDE_TRANSITION} ;
     *   <li>course hélée sans destination, corps sans destination ({@link RideRules#completionNeedsDropoff}) :
     *       {@code 422 DROPOFF_REQUIRED} ;
     *   <li>course écrite au statut {@code TERMINEE}, avec la destination du corps pour une course hélée
     *       ({@link StoredRide#completed}) ; prix annoncé, réduction et montant dû inchangés (ADR 0007 et 0009) ;
     *       {@code version} et {@code revision} avancées de 1 ; transition écrite dans le journal des événements de
     *       course (chauffeur auteur, heure de réception, heure du geste si elle est fournie) ; événement
     *       {@link RideStatusChanged} publié. L'heure de fin de course ({@code completedAt}) est l'heure de réception de
     *       cette transition ;
     *   <li>montant dû nul ({@link RideRules#isSettledAtCompletion}) : la course passe aussitôt de {@code TERMINEE} à
     *       {@code PAYEE}, sans paiement (contrat, opération {@code completeRide}) ; seconde transition, action du
     *       système ({@code SYSTEM}), journalisée et publiée dans la même transaction. Sinon la course reste
     *       {@code TERMINEE} jusqu'à un paiement réussi ({@link RidePaymentUpdates}), et y reste si elle n'est jamais
     *       payée (ADR 0009).
     * </ol>
     *
     * <p>Échéance du paiement mobile (L1-PAY-02, partie 4) : pour une course dont le mode prévu est mobile
     * ({@code WAVE}, {@code ORANGE_MONEY}) et dont le montant dû n'est pas nul, {@code mobilePaymentDeadlineAt} est posée
     * à la fin de course : heure de fin de course + {@code mobilePaymentTimeoutSeconds} en vigueur à cet instant, lu par
     * la SPI {@link MobilePaymentTimeouts} ({@link RideRules#mobilePaymentDeadline}). Jamais de valeur par défaut :
     * sans délai saisi, l'échéance reste {@code null} et la première saisie ne la pose pas après coup. Course en
     * espèces ou à montant dû nul : pas d'échéance. Elle est écrite avec la transition et ne change plus.
     *
     * <p>Message {@code PAYMENT_AWAITED} ({@link RideRealtimeMessages#paymentAwaited}) : publié après le {@code
     * RIDE_STATUS_CHANGED} vers {@code TERMINEE}, pour toute course dont le montant dû n'est pas nul (espèces
     * comprises) ; aucun message de paiement quand la course passe aussitôt à {@code PAYEE}.
     *
     * <p>Hors de cette partie (questions 58 et 59 ouvertes) : paiement mobile et refus de fermeture du service
     * ({@code WAVE_PAYMENT_PENDING}). Pas encore : push et SMS (l'événement suffit à leurs futurs consommateurs). Aucune règle de distance, de durée ni de zone pour la destination : ni le contrat ni le dossier
     * n'en fixent pour la fin de course.
     *
     * <p>Minimisation : la position facultative du corps n'a ni colonne ni journal ; la destination n'est jamais
     * journalisée.
     */
    @Transactional(propagation = Propagation.MANDATORY, noRollbackFor = RideException.class)
    public RideView complete(UUID rideId, RideReader reader, RideCompletionOrder order) {
        StoredRide ride = rides.lockById(rideId)
                .filter(found -> RideRules.isAssignedDriverOnCallingVehicle(reader, found))
                .orElseThrow(RideException::notFound);
        if (!RideRules.mayComplete(ride.status())) {
            throw new RideException(
                    RideErrorCode.INVALID_RIDE_TRANSITION,
                    "La course est au statut " + ride.status() + " ; cette action attend le statut "
                            + RideStatus.EN_COURSE + ".");
        }
        if (RideRules.completionNeedsDropoff(ride, order)) {
            throw new RideException(
                    RideErrorCode.DROPOFF_REQUIRED, "Indiquez la destination de la course hélée pour la terminer.");
        }

        Instant now = now();
        // Échéance du paiement mobile : posée ici, une fois, avec le délai en vigueur à cet instant ; vide sans délai saisi.
        Instant deadline = RideRules.mobilePaymentDeadline(ride, mobilePaymentTimeouts.currentSeconds(), now);
        StoredRide completed = rides.updateStatus(ride, ride.completed(order.dropoff(), now, deadline));
        RideStatusChanged.Actor driver = new RideStatusChanged.Actor(reader.userId(), Role.DRIVER);
        recordTransition(ride, completed, driver, order.occurredAt(), now);
        log.info(
                "Course {} passée de {} à {} par le chauffeur {} (véhicule {}) : version {}, révision {}.",
                completed.id(),
                ride.status(),
                completed.status(),
                reader.userId(),
                completed.vehicleId(),
                completed.version(),
                completed.revision());
        if (!RideRules.isSettledAtCompletion(completed)) {
            // Après le RIDE_STATUS_CHANGED vers TERMINEE (recordTransition), même révision (websocket.md, 3.4).
            realtime.paymentAwaited(completed);
            return view(completed, reader, new HashMap<>());
        }

        StoredRide settled = completed.settledWithoutPayment(now);
        rides.updateStatus(completed, settled);
        recordTransition(completed, settled, null, null, now);
        log.info(
                "Course {} à montant dû nul passée à PAYEE sans paiement : version {}, révision {}.",
                settled.id(),
                settled.version(),
                settled.revision());
        return view(settled, reader, new HashMap<>());
    }

    /**
     * Destination d'une course hélée en cours ({@code setRideDropoff}, L1-RID-03), dans cet ordre :
     *
     * <ol>
     *   <li>course lue et verrouillée jusqu'à la fin de la transaction ({@link RideRepository#lockById}) ;
     *   <li>course inconnue, attribuée à un autre chauffeur, ou rattachée à un autre véhicule que celui de la tablette
     *       appelante : {@code 404 RESOURCE_NOT_FOUND}, comme {@code getRide} ;
     *   <li>course d'une autre origine que {@code HELEE}, ou hors du statut {@code EN_COURSE}
     *       ({@link RideRules#mayEditDropoff}) : {@code 409 DROPOFF_NOT_EDITABLE} ;
     *   <li>destination hors de la zone de service : {@code 422 OUTSIDE_SERVICE_AREA} (même règle que
     *       {@code createHailedRide}) ;
     *   <li>destination écrite, qui remplace la précédente ; {@code revision} avance de 1, {@code version}, le statut,
     *       le prix annoncé, la réduction et le montant dû ne changent pas ; message {@code RIDE_UPDATED}
     *       ({@code changes = ["dropoff"]}) préparé pour {@code /topic/fleet/rides}, envoyé après validation.
     * </ol>
     *
     * <p>Pas de ligne au journal des événements de course ni d'événement {@link RideStatusChanged} : le journal ne
     * décrit que des transitions de statut (rang égal à {@code Ride.version}, statuts de départ et d'arrivée
     * différents), et aucune transition n'a lieu. Un rappel avec la même destination est un changement comme un autre.
     *
     * <p>Journaux : identifiants seulement, jamais la destination.
     */
    @Transactional(propagation = Propagation.MANDATORY, noRollbackFor = RideException.class)
    public RideView setDropoff(UUID rideId, RideReader reader, RideDropoffOrder order) {
        StoredRide ride = rides.lockById(rideId)
                .filter(found -> RideRules.isAssignedDriverOnCallingVehicle(reader, found))
                .orElseThrow(RideException::notFound);
        if (!RideRules.mayEditDropoff(ride)) {
            throw new RideException(
                    RideErrorCode.DROPOFF_NOT_EDITABLE,
                    "La destination n'est modifiable que pour une course hélée en cours.");
        }
        if (!serviceZones.isInServiceArea(order.dropoff().point())) {
            throw new RideException(
                    RideErrorCode.OUTSIDE_SERVICE_AREA, "L'arrivée est hors de la zone de service.");
        }

        StoredRide updated = rides.updateStatus(ride, ride.withDropoff(order.dropoff()));
        realtime.updated(updated, List.of("dropoff"));
        log.info(
                "Destination de la course {} renseignée par le chauffeur {} (véhicule {}) : révision {}.",
                updated.id(),
                reader.userId(),
                updated.vehicleId(),
                updated.revision());
        return view(updated, reader, new HashMap<>());
    }

    /**
     * Statut actuel de la course, relu sans verrou dans la transaction en cours, si l'appelant en est encore le
     * chauffeur attribué sur le véhicule de sa tablette appelante ({@link RideRules#isAssignedDriverOnCallingVehicle}) ;
     * vide sinon, ou si elle est inconnue. Sert au rejeu idempotent de {@code markRideArrived}, {@code startRide} et
     * {@code completeRide} : la
     * réponse mémorisée n'est rendue qu'à un appelant qui a encore accès à la course, et sans le numéro du client si la
     * course n'est plus {@code ACCEPTEE} ou {@code SUR_PLACE} (ADR 0019).
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<RideStatus> currentStatusFor(UUID rideId, RideReader reader) {
        return rides.findById(rideId)
                .filter(ride -> RideRules.isAssignedDriverOnCallingVehicle(reader, ride))
                .map(StoredRide::status);
    }

    /**
     * Transition d'une course par son chauffeur ({@code markRideArrived}, {@code startRide}), dans cet ordre :
     *
     * <ol>
     *   <li>course lue et verrouillée jusqu'à la fin de la transaction ({@link RideRepository#lockById}) : une autre
     *       transition ou une annulation de la même course attend, puis relit l'état validé ;
     *   <li>course inconnue, attribuée à un autre chauffeur, ou rattachée à un autre véhicule que celui de la tablette
     *       appelante ({@link RideRules#isAssignedDriverOnCallingVehicle}) : {@code 404 RESOURCE_NOT_FOUND}, comme
     *       {@code getRide}, pour ne pas révéler son existence ;
     *   <li>statut de départ autre que celui attendu : {@code 409 INVALID_RIDE_TRANSITION} ;
     *   <li>course écrite au nouveau statut, {@code version} et {@code revision} avancées de 1 ; transition écrite dans
     *       le journal des événements de course (statuts, chauffeur auteur, heure de réception, heure du geste si elle
     *       est fournie) ; événement {@link RideStatusChanged} publié.
     * </ol>
     *
     * <p>Aucune règle de délai ni de distance au point de prise en charge : ni le contrat ni le dossier n'en fixent.
     * Hors de cette partie : messages WebSocket, push et SMS (l'événement suffit à leurs futurs consommateurs).
     *
     * <p>Minimisation : la position facultative du corps n'a ni colonne ni journal ; elle n'est conservée qu'au travers
     * de l'empreinte d'idempotence calculée par le contrôleur ({@link RideTransitionOrder}).
     */
    private RideView driverTransition(
            UUID rideId,
            RideReader reader,
            RideTransitionOrder order,
            RideStatus expected,
            Predicate<RideStatus> allowed,
            BiFunction<StoredRide, Instant, StoredRide> transition) {
        StoredRide ride = rides.lockById(rideId)
                .filter(found -> RideRules.isAssignedDriverOnCallingVehicle(reader, found))
                .orElseThrow(RideException::notFound);
        if (!allowed.test(ride.status())) {
            throw new RideException(
                    RideErrorCode.INVALID_RIDE_TRANSITION,
                    "La course est au statut " + ride.status() + " ; cette action attend le statut " + expected + ".");
        }

        Instant now = now();
        StoredRide moved = transition.apply(ride, now);
        rides.updateStatus(ride, moved);
        RideStatusChanged.Actor driver = new RideStatusChanged.Actor(reader.userId(), Role.DRIVER);
        recordTransition(ride, moved, driver, order.occurredAt(), now);
        log.info(
                "Course {} passée de {} à {} par le chauffeur {} (véhicule {}) : version {}, révision {}.",
                moved.id(),
                ride.status(),
                moved.status(),
                reader.userId(),
                moved.vehicleId(),
                moved.version(),
                moved.revision());
        return view(moved, reader, new HashMap<>());
    }

    /**
     * Bascule en dispatch opérateur (L1-DSP-02), demandée par le module {@code dispatch} : course verrouillée ({@link RideRepository#lockById}), puis, si elle est encore en {@code RECHERCHE}
     * ({@link RideRules#mayHandOverToOperator}), écrite au statut {@code DISPATCH_OPERATEUR}, {@code version} et
     * {@code revision} avancées de 1 ; transition écrite dans le journal des événements de course, action du système
     * ({@code SYSTEM}) ; événement {@link RideStatusChanged} publié. Une course inconnue ou qui a changé de statut
     * entre-temps (attribuée, annulée, déjà basculée) n'est pas modifiée.
     */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean handOverToOperator(UUID rideId) {
        Optional<StoredRide> found = rides.lockById(rideId);
        if (found.isEmpty() || !RideRules.mayHandOverToOperator(found.get().status())) {
            log.info(
                    "Course {} non basculée en dispatch opérateur : statut {}.",
                    rideId,
                    found.map(StoredRide::status).map(Enum::name).orElse("inconnue"));
            return false;
        }
        StoredRide searching = found.get();
        Instant now = now();
        StoredRide awaiting = searching.movedTo(RideStatus.DISPATCH_OPERATEUR);
        rides.updateStatus(searching, awaiting);
        recordTransition(searching, awaiting, null, null, now);
        log.info(
                "Course {} basculée en dispatch opérateur : version {}, révision {}.",
                awaiting.id(),
                awaiting.version(),
                awaiting.revision());
        return true;
    }

    /**
     * Attribution à l'acceptation d'une proposition (L1-DSP-01, partie 4b), demandée par le module {@code dispatch}
     * dans sa transaction, dans cet ordre :
     *
     * <ol>
     *   <li>course lue et verrouillée jusqu'à la fin de la transaction ({@link RideRepository#lockById}) ; inconnue ou
     *       plus en {@code RECHERCHE} (annulée, attribuée à la main, basculée chez l'opérateur entre-temps) :
     *       {@link AssignmentResult#RIDE_NOT_SEARCHING}, rien n'est écrit ;
     *   <li>chauffeur relu par le module Chauffeurs ({@link DriverAvailability#lockIfAvailable}), qui verrouille son
     *       service ouvert, comme {@link #assignByOperator} ; absent, ou sur un autre service ou véhicule que celui de la
     *       proposition : {@link AssignmentResult#DRIVER_NOT_AVAILABLE}, rien n'est écrit ;
     *   <li>course écrite au statut {@code ACCEPTEE} avec le chauffeur, le véhicule et le service de son service ouvert
     *       et l'heure d'attribution, {@code version} et {@code revision} avancées de 1 ; transition
     *       {@code RECHERCHE} → {@code ACCEPTEE} écrite dans le journal des événements de course avec le chauffeur pour
     *       auteur et l'heure du geste ({@code occurredAt}) si elle est fournie ; événement {@link RideStatusChanged}
     *       publié et message {@code RIDE_STATUS_CHANGED} préparé.
     * </ol>
     *
     * <p>La réponse est la vue {@code Ride} que {@code getRide} sert à ce chauffeur (numéro du client compris tant que la
     * course est {@code ACCEPTEE}, ADR 0019). Aucune exception métier : les refus sont des résultats, qui n'annulent pas
     * la transaction de l'appelant.
     */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public DriverAssignment assign(UUID rideId, UUID driverId, UUID vehicleId, UUID shiftId, Instant occurredAt) {
        Optional<StoredRide> found = rides.lockById(rideId);
        if (found.isEmpty() || !RideRules.mayBeAcceptedByDriver(found.get().status())) {
            log.info(
                    "Course {} non attribuée au chauffeur {} : statut {}.",
                    rideId,
                    driverId,
                    found.map(StoredRide::status).map(Enum::name).orElse("inconnue"));
            return DriverAssignment.refused(AssignmentResult.RIDE_NOT_SEARCHING);
        }
        Optional<AvailableDriver> driver = availability.lockIfAvailable(driverId)
                .filter(fresh -> fresh.vehicleId().equals(vehicleId) && fresh.shiftId().equals(shiftId));
        if (driver.isEmpty()) {
            log.info("Course {} non attribuée : le chauffeur {} n'est plus disponible.", rideId, driverId);
            return DriverAssignment.refused(AssignmentResult.DRIVER_NOT_AVAILABLE);
        }

        StoredRide searching = found.get();
        Instant now = now();
        StoredRide accepted = searching.acceptedBy(driver.get(), now);
        rides.updateStatus(searching, accepted);
        recordTransition(
                searching,
                accepted,
                new RideStatusChanged.Actor(driverId, Role.DRIVER),
                RideRules.truncated(occurredAt),
                now);
        log.info(
                "Course {} acceptée par le chauffeur {} (service {}, véhicule {}) : version {}, révision {}.",
                accepted.id(),
                driverId,
                accepted.shiftId(),
                accepted.vehicleId(),
                accepted.version(),
                accepted.revision());
        RideReader reader = new RideReader(driverId, Set.of(Role.DRIVER), accepted.vehicleId());
        return DriverAssignment.assigned(mapper.valueToTree(view(accepted, reader, new HashMap<>())));
    }

    /** Course à payer, verrouillée ({@link RideRepository#lockById}) : voir {@link RidePaymentUpdates#lockForPayment}. */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<PayableRide> lockForPayment(UUID rideId) {
        return rides.lockById(rideId).map(ride -> new PayableRide(
                ride.id(),
                ride.status(),
                ride.driverId(),
                ride.vehicleId(),
                ride.shiftId(),
                ride.announcedPriceXof(),
                ride.amountDueXof(),
                ride.vehicleId() == null
                        ? null
                        : paymentVehicle(fleet.getVehicle(ride.vehicleId()))));
    }

    private static PaymentVehicle paymentVehicle(Vehicle vehicle) {
        return new PaymentVehicle(vehicle.id(), vehicle.plateNumber(), vehicle.fleetNumber());
    }

    /**
     * Paiement réussi demandé par le module {@code payment} ({@link RidePaymentUpdates#applySucceededPayment}) : course
     * verrouillée ({@link RideRepository#lockById}) ; si elle est {@code TERMINEE}, écrite au statut {@code PAYEE} avec
     * le prix final (montant payé), l'heure du paiement (heure de réception par le serveur), le statut
     * {@code SUCCEEDED} et l'identifiant du dernier paiement, {@code version} et {@code revision} avancées de 1 ;
     * transition écrite dans le journal des événements de course avec le chauffeur pour auteur (ou le système) et
     * l'heure du geste sur la tablette ; événement {@link RideStatusChanged} publié. Une course inconnue ou qui n'est pas
     * {@code TERMINEE} n'est pas modifiée.
     *
     * <p>Messages WebSocket, envoyés après validation de la transaction : {@code PAYMENT_STATUS_CHANGED} de chaque
     * paiement en attente annulé par ce paiement ({@link SucceededPayment#cancelledPayments}, {@link
     * RideRealtimeMessages#paymentStatusChanged}), puis {@code PAYMENT_RECEIVED} ({@link
     * RideRealtimeMessages#paymentReceived}), puis {@code RIDE_STATUS_CHANGED} vers {@code PAYEE}, à la même révision
     * de course. Une course qui n'est pas {@code TERMINEE} n'en émet aucun.
     */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean applySucceededPayment(UUID rideId, SucceededPayment payment) {
        Optional<StoredRide> found = rides.lockById(rideId);
        if (found.isEmpty() || found.get().status() != RideStatus.TERMINEE) {
            log.info(
                    "Paiement {} non appliqué à la course {} : statut {}.",
                    payment.paymentId(),
                    rideId,
                    found.map(StoredRide::status).map(Enum::name).orElse("inconnue"));
            return false;
        }
        StoredRide finished = found.get();
        Instant now = now();
        StoredRide paid = finished.paid(payment.paymentId(), payment.amountXof(), now);
        rides.updateStatus(finished, paid);
        // PAYMENT_STATUS_CHANGED (CANCELLED) des paiements Wave en attente annulés par ce paiement, puis PAYMENT_RECEIVED,
        // avant RIDE_STATUS_CHANGED vers PAYEE, tous à la même révision de course (websocket.md, section 3.4).
        for (RidePaymentUpdates.PaymentMessage cancelled : payment.cancelledPayments()) {
            realtime.paymentStatusChanged(paid, cancelled);
        }
        if (payment.statusChanged()) {
            realtime.paymentStatusChanged(paid, payment.message());
        }
        realtime.paymentReceived(paid, payment.message());
        RideStatusChanged.Actor actor = payment.recordedByDriverId() == null
                ? null
                : new RideStatusChanged.Actor(payment.recordedByDriverId(), Role.DRIVER);
        recordTransition(finished, paid, actor, RideRules.truncated(payment.occurredAt()), now);
        log.info(
                "Course {} payée (paiement {}) : version {}, révision {}.",
                paid.id(),
                payment.paymentId(),
                paid.version(),
                paid.revision());
        return true;
    }

    /** Tentative de paiement mobile : voir {@link RidePaymentUpdates#applyPendingPayment}. */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void applyPendingPayment(
            UUID rideId,
            RidePaymentUpdates.PaymentMessage pending,
            List<RidePaymentUpdates.PaymentMessage> expired) {
        StoredRide finished = rides.lockById(rideId)
                .filter(ride -> ride.status() == RideStatus.TERMINEE)
                .orElseThrow(() -> new IllegalStateException("Course " + rideId + " non payable."));
        StoredRide awaiting = finished.withPaymentAttempt(pending.status());
        rides.updatePaymentAttempt(finished, awaiting, pending.id());
        for (RidePaymentUpdates.PaymentMessage previous : expired) {
            realtime.paymentStatusChanged(awaiting, previous);
        }
        realtime.paymentStatusChanged(awaiting, pending);
    }

    /** Statut d'un paiement existant : voir {@link RidePaymentUpdates#applyPaymentStatus}. */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void applyPaymentStatus(UUID rideId, RidePaymentUpdates.PaymentMessage payment) {
        StoredRide ride = rides.lockById(rideId)
                .orElseThrow(() -> new IllegalStateException("Course " + rideId + " absente."));
        StoredRide published = ride;
        // Une course PAYEE garde le statut de son paiement réussi : rien n'y est écrit.
        if (ride.status() == RideStatus.TERMINEE) {
            StoredRide changed = ride.withPaymentAttempt(payment.status());
            if (rides.updateLastPaymentStatus(ride, changed, payment.id())) {
                published = changed;
            }
        }
        realtime.paymentStatusChanged(published, payment);
    }

    /** Total remboursé : voir {@link RidePaymentUpdates#applyRefundedAmount}. */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void applyRefundedAmount(UUID rideId, UUID paymentId, long refundedAmountXof) {
        StoredRide ride = rides.lockById(rideId)
                .orElseThrow(() -> new IllegalStateException("Course " + rideId + " absente."));
        StoredRide.Paid paid = ride.paid();
        // Le remboursement d'un autre paiement (rapprochement) ne compte pas ; un total déjà appliqué ne change rien.
        if (paid == null || !paymentId.equals(paid.paymentId()) || refundedAmountXof <= paid.refundedAmountXof()) {
            return;
        }
        rides.updateRefundedAmount(ride, ride.refunded(refundedAmountXof));
    }

    /**
     * File des demandes sans chauffeur ({@code listUnassignedRides}) : courses {@code DISPATCH_OPERATEUR}, des plus
     * anciennes aux plus récentes (heure de création, puis identifiant).
     *
     * @throws RideException {@code 400 VALIDATION_ERROR} sur {@code cursor} ou {@code limit}
     */
    @Transactional(readOnly = true)
    public RidePage listAwaitingOperator(RideReader reader, String cursor, Integer limit) {
        int size = RideRules.pageLimit(limit);
        RideCursor.Key after = RideCursor.readUnassigned(cursor);
        List<StoredRide> found = rides.findAwaitingOperatorPage(after, size + 1);
        boolean more = found.size() > size;
        List<StoredRide> served = more ? found.subList(0, size) : found;
        Map<UUID, VehicleSummary> vehicles = new HashMap<>();
        RideDrivers.Lookups driverCache = drivers.lookups();
        List<RideView> items = new ArrayList<>(served.size());
        for (StoredRide ride : served) {
            items.add(view(ride, reader, vehicles, driverCache));
        }
        String next = null;
        if (more) {
            StoredRide last = served.get(served.size() - 1);
            next = RideCursor.ofUnassigned(last.createdAt(), last.id());
        }
        return new RidePage(items, next);
    }

    /**
     * Attribution manuelle d'une course sans chauffeur par l'opérateur ({@code assignRideManually}, L1-DSP-02), dans cet
     * ordre :
     *
     * <ol>
     *   <li>course lue et verrouillée jusqu'à la fin de la transaction ({@link RideRepository#lockById}) : deux
     *       attributions simultanées de la même course passent l'une après l'autre, la seconde voit la course
     *       {@code ACCEPTEE} et reçoit {@code 409 RIDE_NOT_AWAITING_OPERATOR} ; course inconnue :
     *       {@code 404 RESOURCE_NOT_FOUND} ;
     *   <li>course pas au statut {@code DISPATCH_OPERATEUR} ({@link RideRules#isAwaitingOperator}) :
     *       {@code 409 RIDE_NOT_AWAITING_OPERATOR} ;
     *   <li>chauffeur disponible, lu par le module Chauffeurs ({@link DriverAvailability#lockIfAvailable}), qui
     *       verrouille son service ouvert jusqu'à la fin de la transaction : deux attributions simultanées du même
     *       chauffeur passent l'une après l'autre, la seconde voit la course active écrite par la première. Pas de
     *       service ouvert, véhicule pas {@code ACTIVE} ou course active : {@code 409 DRIVER_NOT_AVAILABLE}. L'index
     *       unique {@code rides_active_driver_uk} (V10) tient la même règle en base ;
     *   <li>course écrite au statut {@code ACCEPTEE} avec le chauffeur, le véhicule et le service de son service ouvert
     *       et l'heure d'attribution, {@code version} et {@code revision} avancées de 1 ; transition écrite dans le
     *       journal des événements de course avec l'opérateur pour auteur ; événement {@link RideStatusChanged} publié
     *       ({@code DISPATCH_OPERATEUR} → {@code ACCEPTEE}, avec le chauffeur, le véhicule et le service), que le module
     *       {@code notification} écoutera pour prévenir le chauffeur (L1-NOT-01, pas encore réalisée).
     * </ol>
     *
     * <p>La note du chauffeur n'entre pas dans l'attribution et n'est pas servie (ADR 0033).
     *
     * @param reader opérateur appelant et ses rôles
     * @param driverId chauffeur choisi
     */
    @Transactional(propagation = Propagation.MANDATORY, noRollbackFor = RideException.class)
    public RideView assignByOperator(UUID rideId, RideReader reader, UUID driverId) {
        StoredRide ride = rides.lockById(rideId).orElseThrow(RideException::notFound);
        if (!RideRules.isAwaitingOperator(ride.status())) {
            throw new RideException(
                    RideErrorCode.RIDE_NOT_AWAITING_OPERATOR,
                    "La course n'attend pas d'attribution par l'opérateur : elle est déjà attribuée, annulée ou en"
                            + " recherche d'un chauffeur.");
        }
        AvailableDriver driver = availability.lockIfAvailable(driverId)
                .orElseThrow(() -> new RideException(
                        RideErrorCode.DRIVER_NOT_AVAILABLE,
                        "Le chauffeur n'est pas disponible : hors service, déjà en course ou sur un véhicule"
                                + " indisponible."));

        Instant now = now();
        StoredRide accepted = ride.assigned(driver, now);
        rides.updateStatus(ride, accepted);
        recordTransition(ride, accepted, new RideStatusChanged.Actor(reader.userId(), Role.OPERATOR), null, now);
        log.info(
                "Course {} attribuée par l'opérateur {} au chauffeur {} (service {}, véhicule {}) : version {},"
                        + " révision {}.",
                accepted.id(),
                reader.userId(),
                driver.driverId(),
                driver.shiftId(),
                driver.vehicleId(),
                accepted.version(),
                accepted.revision());
        return view(accepted, reader, new HashMap<>());
    }

    /**
     * Course vue par le lecteur ({@code getRide}) : vide si elle est inconnue ou hors de son périmètre
     * ({@link RideReader#canRead}), pour que les deux cas reçoivent la même réponse. Le passager ne reçoit que ses
     * courses, dans la vue minimisée ({@link RideViews.RideView#of}) ; aucun journal applicatif.
     */
    @Transactional(readOnly = true)
    public Optional<RideView> find(UUID rideId, RideReader reader) {
        return rides.findById(rideId).filter(reader::canRead).map(ride -> view(ride, reader, new HashMap<>()));
    }

    /**
     * Page du journal des transitions d'une course ({@code listRideEvents}), par rang ({@code sequence}) croissant.
     * Paramètres contrôlés d'abord ({@code limit}, puis curseur, qui doit venir de la même course) ; puis la course est
     * lue et son accès contrôlé exactement comme dans {@link #find} ({@code getRide}) : inconnue ou hors du périmètre
     * du lecteur, vide, pour que les deux cas reçoivent la même réponse {@code 404 RESOURCE_NOT_FOUND}. La course et
     * son journal sont lus dans une transaction en lecture seule, en isolation {@code REPEATABLE READ} : les deux
     * requêtes voient le même instantané de la base. Sous {@code READ COMMITTED}, une annulation validée entre la lecture
     * de la course et celle du journal ferait servir l'événement vers {@code ANNULEE} sans son motif, autrement que
     * {@code getRide}. Aucun journal applicatif : ni motif, ni compte.
     *
     * @return la page, ou vide si la course est inconnue ou hors du périmètre du lecteur
     * @throws RideException {@code 400 VALIDATION_ERROR} sur {@code cursor} ou {@code limit}
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Optional<RideEventPage> listEvents(UUID rideId, RideReader reader, String cursor, Integer limit) {
        int size = RideRules.pageLimit(limit);
        Long after = RideCursor.readEvents(cursor, rideId);
        Optional<StoredRide> found = rides.findById(rideId).filter(reader::canRead);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        StoredRide ride = found.get();
        List<RideRepository.StoredRideEvent> read = rides.findEventsPage(rideId, after == null ? 0 : after, size + 1);
        boolean more = read.size() > size;
        List<RideRepository.StoredRideEvent> served = more ? read.subList(0, size) : read;
        List<RideEventView> items = new ArrayList<>(served.size());
        for (RideRepository.StoredRideEvent event : served) {
            items.add(RideEventView.of(event, ride, reader));
        }
        String next = more ? RideCursor.ofEvents(rideId, served.get(served.size() - 1).sequence()) : null;
        return Optional.of(new RideEventPage(items, next));
    }

    /**
     * Page de {@code listRides}, triée par création décroissante. Périmètre : toutes les courses pour le back-office,
     * celles du chauffeur sur le véhicule de la tablette appelante pour {@code DRIVER} ; celles dont le compte passager
     * est le sien pour {@code PASSENGER} (« Mes courses » : jamais une course hélée ni saisie par l'opérateur), avec la
     * vue minimisée du passager ({@link RideReader#isPassengerOnly}). Le filtre {@code customerPhone} est réservé au
     * back-office, refusé en 400 au passager comme au chauffeur. L'accès du
     * support est journalisé (compte, nombre de courses servies, identifiants des courses, présence d'un filtre par
     * numéro, jamais le numéro).
     *
     * @throws RideException {@code 400 VALIDATION_ERROR} sur {@code cursor}, {@code limit} ou {@code customerPhone}
     */
    @Transactional(readOnly = true)
    public RidePage list(RideReader reader, RideFilter filter, String cursor, Integer limit) {
        int size = RideRules.pageLimit(limit);
        RideCursor.Key after = RideCursor.read(cursor);
        if (filter.customerPhone() != null && !reader.isBackOffice()) {
            throw RideException.invalid(
                    "customerPhone", "Le filtre par numéro du client est réservé au back-office.");
        }
        if (!reader.isBackOffice() && !reader.isDriverOnly() && !reader.isPassengerOnly()) {
            return RidePage.empty();
        }

        UUID onlyDriver = reader.isDriverOnly() ? reader.userId() : null;
        UUID onlyPassenger = reader.isPassengerOnly() ? reader.userId() : null;
        RideFilter scoped = filter;
        if (reader.isDriverOnly()) {
            // Règle « Tablette appelante » : seulement les courses du véhicule de la tablette d'où le chauffeur appelle.
            UUID vehicle = reader.callingVehicleId();
            if (vehicle == null || (filter.vehicleId() != null && !filter.vehicleId().equals(vehicle))) {
                return RidePage.empty();
            }
            scoped = filter.withVehicle(vehicle);
        }
        List<StoredRide> found = rides.findPage(scoped, onlyDriver, onlyPassenger, after, size + 1);
        boolean more = found.size() > size;
        List<StoredRide> served = more ? found.subList(0, size) : found;
        Map<UUID, VehicleSummary> vehicles = new HashMap<>();
        RideDrivers.Lookups driverCache = drivers.lookups();
        List<RideView> items = new ArrayList<>(served.size());
        for (StoredRide ride : served) {
            items.add(view(ride, reader, vehicles, driverCache));
        }
        String next = null;
        if (more) {
            StoredRide last = served.get(served.size() - 1);
            next = RideCursor.of(last.createdAt(), last.id());
        }
        if (reader.isSupport()) {
            log.info(
                    "Accès du support {} à la liste des courses : {} course(s) servie(s) {}, filtre par numéro du"
                            + " client : {}.",
                    reader.userId(),
                    items.size(),
                    items.stream().map(RideView::id).toList(),
                    filter.customerPhone() != null ? "oui" : "non");
        }
        return new RidePage(items, next);
    }

    /**
     * Écrit la transition de {@code from} (ou la création si {@code from} est nul) vers {@code to} dans le journal des
     * événements de course, publie {@link RideStatusChanged}, et prépare le message {@code RIDE_STATUS_CHANGED} de
     * {@code /topic/fleet/rides}, envoyé après validation de la transaction ({@link RideRealtimeMessages}).
     *
     * @param actor auteur, {@code null} pour une action du système
     * @param occurredAt heure de l'action sur l'appareil, ou {@code null}
     */
    private void recordTransition(
            StoredRide from, StoredRide to, RideStatusChanged.Actor actor, Instant occurredAt, Instant now) {
        RideStatus fromStatus = from == null ? null : from.status();
        rides.insert(new NewRideEvent(
                ids.newId(),
                to.id(),
                to.version(),
                fromStatus,
                to.status(),
                actor == null ? null : actor.userId(),
                actor == null ? "SYSTEM" : actor.role().name(),
                occurredAt,
                now));
        RideStatusChanged changed = new RideStatusChanged(
                to.id(),
                to.version(),
                to.revision(),
                to.origin(),
                fromStatus,
                to.status(),
                actor,
                to.passengerId(),
                to.driverId(),
                to.vehicleId(),
                to.shiftId(),
                occurredAt != null ? occurredAt : now);
        events.publishEvent(changed);
        realtime.statusChanged(changed, to);
    }

    private void checkServiceArea(Place pickup, Place dropoff) {
        boolean pickupIn = serviceZones.isInServiceArea(pickup.point());
        boolean dropoffIn = serviceZones.isInServiceArea(dropoff.point());
        if (pickupIn && dropoffIn) {
            return;
        }
        String detail;
        if (!pickupIn && !dropoffIn) {
            detail = "Le départ et l'arrivée sont hors de la zone de service.";
        } else if (!pickupIn) {
            detail = "Le départ est hors de la zone de service.";
        } else {
            detail = "L'arrivée est hors de la zone de service.";
        }
        throw new RideException(RideErrorCode.OUTSIDE_SERVICE_AREA, detail);
    }

    private RideView view(StoredRide ride, RideReader reader, Map<UUID, VehicleSummary> vehicles) {
        return view(ride, reader, vehicles, drivers.lookups());
    }

    private RideView view(
            StoredRide ride,
            RideReader reader,
            Map<UUID, VehicleSummary> vehicles,
            RideDrivers.Lookups driverCache) {
        // Le véhicule existe toujours : clé étrangère rides_vehicle_fk, et la flotte ne supprime aucun véhicule.
        VehicleSummary vehicle = ride.vehicleId() == null
                ? null
                : vehicles.computeIfAbsent(ride.vehicleId(), id -> VehicleSummary.of(fleet.getVehicle(id)));
        return RideView.of(ride, vehicle, drivers.of(ride, reader, driverCache), reader);
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MILLIS);
    }
}
