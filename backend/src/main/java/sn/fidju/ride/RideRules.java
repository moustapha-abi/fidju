package sn.fidju.ride;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import sn.fidju.account.Role;
import sn.fidju.ride.HailedRideRequest.PlaceBody;
import sn.fidju.ride.HailedRideRequest.PointBody;
import sn.fidju.shared.GeoPoint;
import sn.fidju.shared.Language;
import sn.fidju.shared.PhoneNumber;

/**
 * Règles de {@code createHailedRide}, {@code createOperatorRide}, {@code listRides}, {@code cancelRide},
 * {@code markRideArrived}, {@code startRide} et {@code completeRide} reprises du contrat (opérations, schémas
 * {@code HailedRideCreate}, {@code OperatorRideCreate}, {@code RideCancellation}, {@code RideTransition},
 * {@code RideCompletion},
 * {@code Place}, {@code Point}, {@code Ride}) et de l'ADR 0015. Aucun prix, délai, tolérance ni zone n'est fixé ici :
 * le prix vient du module Tarification, la zone de service du module Suivi.
 *
 * <p>Les messages d'erreur ne recopient jamais une valeur reçue (coordonnée, libellé, numéro, nom).
 *
 * <p>L'heure du geste sur la tablette ({@code occurredAt}) n'est jamais un motif de refus : l'heure de l'appareil est
 * une information conservée à côté de l'heure de réception, qui seule fait foi (ADR 0015, point 6), et un refus serait
 * définitif pour la file locale de la tablette. Seul son format est contrôlé, à la lecture du corps.
 */
final class RideRules {

    /** {@code maxLength} de {@code Place.label}. */
    static final int LABEL_MAX_LENGTH = 200;

    /** {@code maxLength} de {@code OperatorRideCreate.customerName}. */
    static final int CUSTOMER_NAME_MAX_LENGTH = 100;

    /** {@code maxLength} de {@code OperatorRideCreate.note}. */
    static final int NOTE_MAX_LENGTH = 500;

    /** {@code maxLength} de {@code RideCancellation.reason} ({@code minLength} : 1). */
    static final int CANCELLATION_REASON_MAX_LENGTH = 500;

    /** Paramètre {@code limit} du contrat : 20 par défaut, au plus 100. */
    static final int PAGE_LIMIT_DEFAULT = 20;

    static final int PAGE_LIMIT_MAX = 100;

    /**
     * Mode de paiement d'une course hélée. Le contrat ne fixe aucune règle : {@code HailedRideCreate} ne porte pas de
     * mode, mais {@code Ride.paymentMethod} est obligatoire et non nul. {@code CASH} est la seule valeur atteignable :
     * le paiement mobile est lancé par le passager depuis son app ({@code initiateMobileMoneyPayment},
     * {@code x-roles: [PASSENGER]}) et le mode ne peut être changé que par le passager ou l'opérateur
     * ({@code changeRidePaymentMethod}), alors qu'une course hélée n'a pas de compte passager. Choix à confirmer par
     * l'architecte (compte rendu de L1-RID-03, partie 1).
     */
    static final PaymentMethod HAILED_PAYMENT_METHOD = PaymentMethod.CASH;

    /**
     * Mode de paiement d'une course saisie par l'opérateur quand {@code OperatorRideCreate.paymentMethod} est absent.
     * Le contrat ne fixe pas de valeur par défaut, alors que {@code Ride.paymentMethod} est obligatoire : {@code CASH},
     * comme pour la course hélée, puisque le client qui appelle n'a pas l'app d'où se lance le paiement mobile. Choix
     * à confirmer par l'architecte (compte rendu de L1-RID-02, partie 2).
     */
    static final PaymentMethod OPERATOR_DEFAULT_PAYMENT_METHOD = PaymentMethod.CASH;

    private RideRules() {}

    /** Instant reçu, tronqué à la milliseconde avant stockage et comparaison (ADR 0015, point 2) ; {@code null} reste. */
    static Instant truncated(Instant value) {
        return value == null ? null : value.truncatedTo(ChronoUnit.MILLIS);
    }

    /**
     * Point obligatoire du schéma {@code Point} : latitude de -90 à 90, longitude de -180 à 180, nombres finis.
     *
     * @param field chemin du champ en notation pointée ({@code pickup}, {@code dropoff.point})
     * @throws RideException {@code 400 VALIDATION_ERROR} sur le champ en cause
     */
    static GeoPoint point(String field, PointBody body) {
        if (body == null) {
            throw RideException.invalid(field, "Le champ " + field + " est obligatoire.");
        }
        if (body.lat() == null) {
            throw RideException.invalid(field + ".lat", "Le champ " + field + ".lat est obligatoire.");
        }
        if (body.lng() == null) {
            throw RideException.invalid(field + ".lng", "Le champ " + field + ".lng est obligatoire.");
        }
        if (!GeoPoint.isLatitude(body.lat())) {
            throw RideException.invalid(field + ".lat", "La latitude doit être un nombre compris entre -90 et 90.");
        }
        if (!GeoPoint.isLongitude(body.lng())) {
            throw RideException.invalid(field + ".lng", "La longitude doit être un nombre compris entre -180 et 180.");
        }
        return new GeoPoint(body.lat(), body.lng());
    }

    /**
     * Arrivée facultative (schéma {@code Place}) : point obligatoire s'il y a une arrivée, libellé d'au plus 200
     * caractères.
     *
     * @return l'arrivée contrôlée, ou {@code null} si elle est absente
     * @throws RideException {@code 400 VALIDATION_ERROR} sur le champ en cause
     */
    static Place dropoff(PlaceBody body) {
        return body == null ? null : place("dropoff", body);
    }

    /**
     * Lieu obligatoire (schéma {@code Place}) : point obligatoire, libellé d'au plus 200 caractères.
     *
     * @param field chemin du champ ({@code pickup}, {@code dropoff})
     * @throws RideException {@code 400 VALIDATION_ERROR} sur le champ en cause
     */
    static Place place(String field, PlaceBody body) {
        if (body == null) {
            throw RideException.invalid(field, "Le champ " + field + " est obligatoire.");
        }
        GeoPoint point = point(field + ".point", body.point());
        String label = body.label();
        if (label != null && length(label) > LABEL_MAX_LENGTH) {
            throw RideException.invalid(
                    field + ".label",
                    "Le libellé du champ " + field + " ne doit pas dépasser " + LABEL_MAX_LENGTH + " caractères.");
        }
        return new Place(point, label, body.landmarkId());
    }

    /**
     * Corps {@code OperatorRideCreate} : {@code priceEstimateId}, {@code customerPhone} (format {@code PhoneNumber}),
     * {@code pickup} et {@code dropoff} obligatoires ; {@code customerName} d'au plus 100 caractères,
     * {@code customerLanguage} parmi {@code fr} et {@code wo}, {@code paymentMethod} parmi les valeurs du contrat
     * ({@link #OPERATOR_DEFAULT_PAYMENT_METHOD} s'il est absent), {@code note} d'au plus 500 caractères. Les messages
     * ne recopient jamais la valeur reçue.
     *
     * @throws RideException {@code 400 VALIDATION_ERROR} sur le premier champ en cause
     */
    static OperatorRideOrder operatorOrder(OperatorRideRequest body) {
        if (body == null) {
            throw RideException.invalid(null, "Corps de requête absent : un objet JSON est attendu.");
        }
        if (body.priceEstimateId() == null) {
            throw RideException.invalid("priceEstimateId", "Le champ priceEstimateId est obligatoire.");
        }
        if (body.customerPhone() == null) {
            throw RideException.invalid("customerPhone", "Le champ customerPhone est obligatoire.");
        }
        if (!PhoneNumber.isValid(body.customerPhone())) {
            throw RideException.invalid(
                    "customerPhone", "Le numéro du client est attendu au format +221 suivi de 9 chiffres.");
        }
        String name = body.customerName();
        if (name != null && length(name) > CUSTOMER_NAME_MAX_LENGTH) {
            throw RideException.invalid(
                    "customerName",
                    "Le nom du client ne doit pas dépasser " + CUSTOMER_NAME_MAX_LENGTH + " caractères.");
        }
        Language language = null;
        if (body.customerLanguage() != null) {
            try {
                language = Language.fromCode(body.customerLanguage());
            } catch (IllegalArgumentException e) {
                throw RideException.invalid("customerLanguage", "La langue des SMS est attendue : fr ou wo.");
            }
        }
        Place pickup = place("pickup", body.pickup());
        Place dropoff = place("dropoff", body.dropoff());
        PaymentMethod paymentMethod = OPERATOR_DEFAULT_PAYMENT_METHOD;
        if (body.paymentMethod() != null) {
            try {
                paymentMethod = PaymentMethod.valueOf(body.paymentMethod());
            } catch (IllegalArgumentException e) {
                throw RideException.invalid(
                        "paymentMethod", "Le mode de paiement est attendu : CASH, WAVE ou ORANGE_MONEY.");
            }
        }
        String note = body.note();
        if (note != null && length(note) > NOTE_MAX_LENGTH) {
            throw RideException.invalid(
                    "note", "L'indication pour le chauffeur ne doit pas dépasser " + NOTE_MAX_LENGTH + " caractères.");
        }
        return new OperatorRideOrder(
                body.priceEstimateId(),
                new Customer(PhoneNumber.of(body.customerPhone()), name, language),
                pickup,
                dropoff,
                paymentMethod,
                note);
    }

    /**
     * Corps {@code PassengerRideCreate} : {@code priceEstimateId}, {@code pickup}, {@code dropoff} et
     * {@code paymentMethod} obligatoires (le contrat n'en fixe aucune valeur par défaut) ; {@code paymentMethod} parmi
     * les valeurs du contrat ; libellés d'au plus 200 caractères. Les messages ne recopient jamais la valeur reçue.
     *
     * @throws RideException {@code 400 VALIDATION_ERROR} sur le premier champ en cause
     */
    static PassengerRideOrder passengerOrder(PassengerRideRequest body) {
        if (body == null) {
            throw RideException.invalid(null, "Corps de requête absent : un objet JSON est attendu.");
        }
        if (body.priceEstimateId() == null) {
            throw RideException.invalid("priceEstimateId", "Le champ priceEstimateId est obligatoire.");
        }
        Place pickup = place("pickup", body.pickup());
        Place dropoff = place("dropoff", body.dropoff());
        if (body.paymentMethod() == null) {
            throw RideException.invalid("paymentMethod", "Le champ paymentMethod est obligatoire.");
        }
        PaymentMethod paymentMethod;
        try {
            paymentMethod = PaymentMethod.valueOf(body.paymentMethod());
        } catch (IllegalArgumentException e) {
            throw RideException.invalid(
                    "paymentMethod", "Le mode de paiement est attendu : CASH, WAVE ou ORANGE_MONEY.");
        }
        return new PassengerRideOrder(body.priceEstimateId(), pickup, dropoff, paymentMethod);
    }

    /**
     * Forme canonique d'un corps {@code PassengerRideCreate} contrôlé, pour l'idempotence. Seule son empreinte SHA-256
     * est conservée, jamais cette forme.
     */
    static String fingerprint(PassengerRideOrder order) {
        return new StringBuilder()
                .append("priceEstimateId=").append(order.priceEstimateId())
                .append("|pickup=").append(canonical(order.pickup()))
                .append("|dropoff=").append(canonical(order.dropoff()))
                .append("|paymentMethod=").append(order.paymentMethod())
                .toString();
    }

    /**
     * Forme canonique de la requête de {@code createHailedRide} pour l'idempotence : deux requêtes de même forme sont la
     * même. Seule son empreinte SHA-256 est conservée, jamais cette forme.
     */
    static String fingerprint(GeoPoint pickup, Place dropoff, Instant occurredAt) {
        StringBuilder canonical = new StringBuilder()
                .append("pickup=").append(pickup.lat()).append(',').append(pickup.lng());
        if (dropoff == null) {
            canonical.append("|dropoff=-");
        } else {
            canonical.append("|dropoff=").append(dropoff.point().lat()).append(',').append(dropoff.point().lng())
                    .append("|label=").append(sized(dropoff.label()))
                    .append("|landmarkId=").append(dropoff.landmarkId() == null ? "-" : dropoff.landmarkId());
        }
        return canonical.append("|occurredAt=").append(occurredAt == null ? "-" : occurredAt).toString();
    }

    /**
     * Forme canonique d'un corps {@code OperatorRideCreate} contrôlé, pour l'idempotence. Le mode de paiement est celui
     * retenu (valeur par défaut comprise). Seule son empreinte SHA-256 est conservée, jamais cette forme.
     */
    static String fingerprint(OperatorRideOrder order) {
        Customer customer = order.customer();
        return new StringBuilder()
                .append("priceEstimateId=").append(order.priceEstimateId())
                .append("|customerPhone=").append(customer.phone().value())
                .append("|customerName=").append(sized(customer.name()))
                .append("|customerLanguage=").append(customer.language() == null ? "-" : customer.language().code())
                .append("|pickup=").append(canonical(order.pickup()))
                .append("|dropoff=").append(canonical(order.dropoff()))
                .append("|paymentMethod=").append(order.paymentMethod())
                .append("|note=").append(sized(order.note()))
                .toString();
    }

    /**
     * Taille de page de {@code listRides} (paramètre {@code limit} : de 1 à 100, 20 par défaut).
     *
     * @throws RideException {@code 400 VALIDATION_ERROR} sur {@code limit}
     */
    static int pageLimit(Integer value) {
        if (value == null) {
            return PAGE_LIMIT_DEFAULT;
        }
        if (value < 1 || value > PAGE_LIMIT_MAX) {
            throw RideException.invalid(
                    "limit", "La taille de page doit être comprise entre 1 et " + PAGE_LIMIT_MAX + ".");
        }
        return value;
    }

    /**
     * Filtre {@code customerPhone} de {@code listRides}, au format {@code PhoneNumber} ; {@code null} s'il est absent.
     *
     * @throws RideException {@code 400 VALIDATION_ERROR} sur {@code customerPhone}
     */
    static PhoneNumber customerPhoneFilter(String value) {
        if (value == null) {
            return null;
        }
        if (!PhoneNumber.isValid(value)) {
            throw RideException.invalid(
                    "customerPhone", "Le numéro du client est attendu au format +221 suivi de 9 chiffres.");
        }
        return PhoneNumber.of(value);
    }

    /**
     * Vrai si une course au statut donné peut être annulée ({@code cancelRide}) : jusqu'à la prise en charge, depuis
     * {@code DEMANDEE}, {@code RECHERCHE}, {@code DISPATCH_OPERATEUR}, {@code ACCEPTEE} ou {@code SUR_PLACE} ; tout autre
     * statut reçoit {@code 409 RIDE_NOT_CANCELLABLE}. Le contrat (tag {@code ride} et {@code cancelRide}) et
     * L1-DSP-02 permettent l'annulation depuis {@code DISPATCH_OPERATEUR}, que le diagramme de la section 6 du dossier
     * ne trace pas.
     */
    static boolean isCancellable(RideStatus status) {
        return switch (status) {
            case DEMANDEE, RECHERCHE, DISPATCH_OPERATEUR, ACCEPTEE, SUR_PLACE -> true;
            case EN_COURSE, TERMINEE, PAYEE, ANNULEE -> false;
        };
    }

    /**
     * Rôle sous lequel l'appelant peut annuler la course, selon {@code cancelRide} : l'opérateur annule toutes les
     * courses, le chauffeur celles qui lui sont attribuées sur le véhicule de la tablette appelante (règle « Tablette
     * appelante »), le passager les siennes. « Les siennes » est la règle de lecture de {@code getRide}
     * ({@link RideReader#canRead}) : les courses dont {@code rides.passenger_id} est le compte de l'appelant, jamais une
     * course sans compte passager (saisie par l'opérateur, hélée) ni celle d'un autre passager ; un appelant qui porte
     * aussi {@code DRIVER} ou un rôle du back-office n'est pas lu comme passager ({@link RideReader#isPassengerOnly}). Si
     * l'appelant porte plusieurs rôles, {@code OPERATOR} l'emporte, puis {@code DRIVER}.
     *
     * @return le rôle retenu pour l'auteur de l'annulation, ou vide si la course est hors du périmètre de l'appelant
     *     (rendu comme une course inconnue, {@code 404 RESOURCE_NOT_FOUND})
     */
    static Optional<Role> cancellationRole(RideReader reader, StoredRide ride) {
        if (reader.roles().contains(Role.OPERATOR)) {
            return Optional.of(Role.OPERATOR);
        }
        if (reader.roles().contains(Role.DRIVER)
                && reader.userId().equals(ride.driverId())
                && reader.isOnCallingVehicle(ride)) {
            return Optional.of(Role.DRIVER);
        }
        if (reader.isPassengerOnly() && reader.userId().equals(ride.passengerId())) {
            return Optional.of(Role.PASSENGER);
        }
        return Optional.empty();
    }

    /**
     * Corps {@code RideCancellation} : {@code reason} obligatoire, de 1 à 500 caractères (points de code, comme
     * {@code minLength} et {@code maxLength} de JSON Schema ; un motif fait d'espaces respecte {@code minLength} et
     * est accepté, comme le contrat), sans caractère de contrôle hors tabulation, saut de ligne et retour chariot
     * ({@link #hasForbiddenControl}) ; {@code position} facultative au format {@code Point} ; {@code occurredAt}
     * facultatif, contrôlé dans son seul format à la lecture du corps. Les messages ne recopient jamais la valeur
     * reçue.
     *
     * @throws RideException {@code 400 VALIDATION_ERROR} sur le premier champ en cause
     */
    static RideCancellationOrder cancellation(RideCancellationRequest body) {
        if (body == null) {
            throw RideException.invalid(null, "Corps de requête absent : un objet JSON est attendu.");
        }
        String reason = body.reason();
        if (reason == null || reason.isEmpty()) {
            throw RideException.invalid("reason", "Le motif d'annulation est obligatoire.");
        }
        if (length(reason) > CANCELLATION_REASON_MAX_LENGTH) {
            throw RideException.invalid(
                    "reason",
                    "Le motif d'annulation ne doit pas dépasser " + CANCELLATION_REASON_MAX_LENGTH + " caractères.");
        }
        if (hasForbiddenControl(reason)) {
            throw RideException.invalid(
                    "reason", "Le motif d'annulation contient un caractère de contrôle non autorisé.");
        }
        GeoPoint position = body.position() == null ? null : point("position", body.position());
        return new RideCancellationOrder(reason, position, truncated(body.occurredAt()));
    }

    /**
     * Forme canonique d'un corps {@code RideCancellation} contrôlé, pour l'idempotence : la course visée, le motif, la
     * position et l'heure du geste. Seule son empreinte SHA-256 est conservée, jamais cette forme.
     */
    static String fingerprint(UUID rideId, RideCancellationOrder order) {
        GeoPoint position = order.position();
        return new StringBuilder()
                .append("rideId=").append(rideId)
                .append("|reason=").append(sized(order.reason()))
                .append("|position=").append(position == null ? "-" : position.lat() + "," + position.lng())
                .append("|occurredAt=").append(order.occurredAt() == null ? "-" : order.occurredAt())
                .toString();
    }

    /**
     * Vrai si le chauffeur peut signaler son arrivée au point de prise en charge ({@code markRideArrived}) : depuis
     * {@code ACCEPTEE} seulement (contrat ; section 6 du dossier : « {@code ACCEPTEE --> SUR_PLACE} ») ; tout autre
     * statut reçoit {@code 409 INVALID_RIDE_TRANSITION}.
     */
    static boolean mayMarkArrived(RideStatus status) {
        return status == RideStatus.ACCEPTEE;
    }

    /**
     * Vrai si le chauffeur peut démarrer la course ({@code startRide}) : depuis {@code SUR_PLACE} seulement (contrat ;
     * section 6 du dossier : « {@code SUR_PLACE --> EN_COURSE} ») ; tout autre statut reçoit
     * {@code 409 INVALID_RIDE_TRANSITION}.
     */
    static boolean mayStart(RideStatus status) {
        return status == RideStatus.SUR_PLACE;
    }

    /**
     * Vrai si l'appelant est le chauffeur attribué à la course et appelle depuis la tablette de son véhicule (règle
     * « Tablette appelante », ADR 0040 point 5 : le véhicule vient de la tablette appelante, jamais du corps) ; sinon la
     * course est rendue comme inconnue ({@code 404 RESOURCE_NOT_FOUND}) par {@code markRideArrived} et
     * {@code startRide}, qui ne révèlent pas son existence.
     */
    static boolean isAssignedDriverOnCallingVehicle(RideReader reader, StoredRide ride) {
        return reader.roles().contains(Role.DRIVER)
                && reader.userId().equals(ride.driverId())
                && reader.isOnCallingVehicle(ride);
    }

    /**
     * Corps {@code RideTransition}, facultatif : {@code position} facultative au format {@code Point} ;
     * {@code occurredAt} facultatif, contrôlé dans son seul format à la lecture du corps. Un corps absent vaut un corps
     * vide.
     *
     * @throws RideException {@code 400 VALIDATION_ERROR} sur {@code position}
     */
    static RideTransitionOrder transition(RideTransitionRequest body) {
        if (body == null) {
            return RideTransitionOrder.EMPTY;
        }
        GeoPoint position = body.position() == null ? null : point("position", body.position());
        return new RideTransitionOrder(position, truncated(body.occurredAt()));
    }

    /**
     * Forme canonique d'une transition du chauffeur pour l'idempotence : la course visée, la tablette appelante, la
     * position et l'heure du geste (l'opération est ajoutée par {@link RideIdempotency}). La tablette en fait partie,
     * comme pour {@code submitPositions} : la même clé envoyée depuis une autre tablette est une autre requête,
     * refusée ({@code 422 IDEMPOTENCY_KEY_REUSED}) au lieu de rejouer une réponse que cette tablette ne doit pas voir
     * (règle « Tablette appelante », ADR 0040 point 5). Un corps absent et un corps vide sont la même requête. Seule son
     * empreinte SHA-256 est conservée, jamais cette forme.
     *
     * @param tabletId tablette appelante, ou {@code null} si aucune n'est résolue
     */
    static String fingerprint(UUID rideId, UUID tabletId, RideTransitionOrder order) {
        GeoPoint position = order.position();
        return new StringBuilder()
                .append("rideId=").append(rideId)
                .append("|tabletId=").append(tabletId == null ? "-" : tabletId)
                .append("|position=").append(position == null ? "-" : position.lat() + "," + position.lng())
                .append("|occurredAt=").append(order.occurredAt() == null ? "-" : order.occurredAt())
                .toString();
    }

    /**
     * Vrai si le chauffeur peut terminer la course ({@code completeRide}) : depuis {@code EN_COURSE} seulement (contrat,
     * tableau des transitions du tag {@code ride} ; section 6 du dossier : « {@code EN_COURSE --> TERMINEE} ») ; tout
     * autre statut reçoit {@code 409 INVALID_RIDE_TRANSITION}.
     */
    static boolean mayComplete(RideStatus status) {
        return status == RideStatus.EN_COURSE;
    }

    /**
     * Vrai si le chauffeur peut renseigner ou remplacer la destination ({@code setRideDropoff}) : course hélée au
     * statut {@code EN_COURSE} seulement (contrat : « Pour une course {@code HELEE} au statut {@code EN_COURSE} » ;
     * « Peut être rappelée tant que la course est {@code EN_COURSE} » ; « Autre origine : {@code 409
     * DROPOFF_NOT_EDITABLE} »). Le contrat ne dit pas le code d'une course hélée hors {@code EN_COURSE} : même refus,
     * le plus proche (question ouverte, voir le compte rendu de L1-RID-03).
     */
    static boolean mayEditDropoff(StoredRide ride) {
        return ride.origin() == RideOrigin.HELEE && ride.status() == RideStatus.EN_COURSE;
    }

    /**
     * Corps {@code RideDropoffUpdate}, obligatoire : {@code dropoff} obligatoire au format {@code Place} (point
     * obligatoire, libellé d'au plus 200 caractères) ; {@code occurredAt} facultatif, contrôlé dans son seul format à
     * la lecture du corps.
     *
     * @throws RideException {@code 400 VALIDATION_ERROR} sur le premier champ en cause
     */
    static RideDropoffOrder dropoffUpdate(RideDropoffRequest body) {
        if (body == null) {
            throw RideException.invalid("dropoff", "Le champ dropoff est obligatoire.");
        }
        return new RideDropoffOrder(place("dropoff", body.dropoff()), truncated(body.occurredAt()));
    }

    /**
     * Forme canonique d'une destination donnée pour l'idempotence : la course visée, la tablette appelante (comme
     * {@link #fingerprint(UUID, UUID, RideTransitionOrder)}, ADR 0040 point 5), la destination et l'heure du geste.
     * Seule son empreinte SHA-256 est conservée, jamais cette forme.
     *
     * @param tabletId tablette appelante, ou {@code null} si aucune n'est résolue
     */
    static String fingerprint(UUID rideId, UUID tabletId, RideDropoffOrder order) {
        return new StringBuilder()
                .append("rideId=").append(rideId)
                .append("|tabletId=").append(tabletId == null ? "-" : tabletId)
                .append("|dropoff=").append(canonical(order.dropoff()))
                .append("|occurredAt=").append(order.occurredAt() == null ? "-" : order.occurredAt())
                .toString();
    }

    /**
     * Vrai si la fin de course exige une destination dans le corps ({@code completeRide} : « Pour une course hélée sans
     * destination, {@code dropoff} est obligatoire », {@code 422 DROPOFF_REQUIRED}) : course hélée sans destination
     * enregistrée, corps sans destination.
     */
    static boolean completionNeedsDropoff(StoredRide ride, RideCompletionOrder order) {
        return ride.origin() == RideOrigin.HELEE && ride.dropoff() == null && order.dropoff() == null;
    }

    /**
     * Vrai si la course terminée passe aussitôt à {@code PAYEE}, sans paiement : montant dû nul (contrat, tag
     * {@code payment} et opération {@code completeRide} : « Si le montant dû est nul, la course passe aussitôt à
     * {@code PAYEE} »). Le montant dû est le prix annoncé moins la réduction, fixés à la création de la course
     * (contrainte rides_amounts_ck, V10) ; aucune valeur n'est fixée ici.
     */
    static boolean isSettledAtCompletion(StoredRide ride) {
        return ride.amountDueXof() == 0L;
    }

    /** Vrai pour un mode de paiement mobile : {@code WAVE}, ou {@code ORANGE_MONEY} (lot 2, modélisé). */
    static boolean isMobilePayment(PaymentMethod method) {
        return method == PaymentMethod.WAVE || method == PaymentMethod.ORANGE_MONEY;
    }

    /**
     * Échéance du paiement mobile d'une course qui passe à {@code TERMINEE} (contrat, opération {@code completeRide} et
     * description du tag {@code payment}, « Délai d'attente jamais saisi » ; ADR 0009 et 0061) : heure de fin de
     * course + délai d'attente en vigueur à cet instant, si, et seulement si, le mode de paiement prévu est mobile, le
     * montant dû n'est pas nul (course réglée d'office, {@link #isSettledAtCompletion}) et un délai a été saisi.
     * Aucune valeur par défaut : sans délai, {@code null}. Calculée une seule fois, à la fin de course ; un
     * changement ultérieur du délai ne la modifie pas, et la première saisie ne la pose pas après coup.
     *
     * @param ride course avant sa fin ({@code EN_COURSE}) : mode de paiement prévu et montant dû, fixés à la création
     * @param timeoutSeconds délai d'attente en vigueur à l'instant de la fin de course, vide s'il n'a jamais été saisi
     * @param completedAt heure du serveur de la fin de course
     * @return l'échéance, ou {@code null} si la course n'en a pas
     */
    static Instant mobilePaymentDeadline(StoredRide ride, OptionalInt timeoutSeconds, Instant completedAt) {
        if (!isMobilePayment(ride.paymentMethod()) || isSettledAtCompletion(ride) || timeoutSeconds.isEmpty()) {
            return null;
        }
        return completedAt.plusSeconds(timeoutSeconds.getAsInt());
    }

    /**
     * Délai d'attente du paiement mobile atteint (message {@code PAYMENT_TIMEOUT}, {@code websocket.md}, section 3.4) :
     * la course est {@code TERMINEE}, a une échéance ({@code mobilePaymentDeadlineAt}) et {@code now} ne la précède pas.
     * Même condition que {@code PaymentRules.isOverdue} du module {@code payment} pour une course en paiement mobile
     * (échéance atteinte), recopiée ici parce que le module Courses ne dépend pas du module {@code payment}. Aucun délai
     * n'est supposé : une course sans échéance n'est jamais en retard et n'émet rien.
     */
    static boolean isMobilePaymentTimedOut(StoredRide ride, Instant now) {
        return ride.status() == RideStatus.TERMINEE
                && ride.mobilePaymentDeadlineAt() != null
                && !now.isBefore(ride.mobilePaymentDeadlineAt());
    }

    /**
     * Corps {@code RideCompletion}, facultatif : {@code dropoff} facultatif au format {@code Place} (point obligatoire
     * s'il est donné, libellé d'au plus 200 caractères) ; {@code position} facultative au format {@code Point} ;
     * {@code occurredAt} facultatif, contrôlé dans son seul format à la lecture du corps. Un corps absent vaut un corps
     * vide.
     *
     * @throws RideException {@code 400 VALIDATION_ERROR} sur le premier champ en cause
     */
    static RideCompletionOrder completion(RideCompletionRequest body) {
        if (body == null) {
            return RideCompletionOrder.EMPTY;
        }
        Place dropoff = dropoff(body.dropoff());
        GeoPoint position = body.position() == null ? null : point("position", body.position());
        return new RideCompletionOrder(dropoff, position, truncated(body.occurredAt()));
    }

    /**
     * Forme canonique d'une fin de course pour l'idempotence : la course visée, la tablette appelante (comme
     * {@link #fingerprint(UUID, UUID, RideTransitionOrder)}, ADR 0040 point 5), la destination, la position et l'heure
     * du geste (l'opération est ajoutée par {@link RideIdempotency}). Un corps absent et un corps vide sont la même
     * requête. Seule son empreinte SHA-256 est conservée, jamais cette forme.
     *
     * @param tabletId tablette appelante, ou {@code null} si aucune n'est résolue
     */
    static String fingerprint(UUID rideId, UUID tabletId, RideCompletionOrder order) {
        GeoPoint position = order.position();
        return new StringBuilder()
                .append("rideId=").append(rideId)
                .append("|tabletId=").append(tabletId == null ? "-" : tabletId)
                .append("|dropoff=").append(order.dropoff() == null ? "-" : canonical(order.dropoff()))
                .append("|position=").append(position == null ? "-" : position.lat() + "," + position.lng())
                .append("|occurredAt=").append(order.occurredAt() == null ? "-" : order.occurredAt())
                .toString();
    }

    /**
     * Vrai si une course au statut donné peut basculer chez l'opérateur : depuis {@code RECHERCHE} seulement (section 6
     * du dossier : « {@code RECHERCHE --> DISPATCH_OPERATEUR} »). Une course déjà attribuée, annulée ou déjà chez
     * l'opérateur ne bascule pas.
     */
    static boolean mayHandOverToOperator(RideStatus status) {
        return status == RideStatus.RECHERCHE;
    }

    /**
     * Vrai si une course au statut donné peut être acceptée par le chauffeur à qui elle est proposée (attribution
     * automatique, L1-DSP-01) : depuis {@code RECHERCHE} seulement (section 6 du dossier : « {@code RECHERCHE -->
     * ACCEPTEE} »).
     */
    static boolean mayBeAcceptedByDriver(RideStatus status) {
        return status == RideStatus.RECHERCHE;
    }

    /**
     * Vrai si une course au statut donné attend une attribution par l'opérateur ({@code assignRideManually}) :
     * {@code DISPATCH_OPERATEUR} seulement ; tout autre statut reçoit {@code 409 RIDE_NOT_AWAITING_OPERATOR}.
     */
    static boolean isAwaitingOperator(RideStatus status) {
        return status == RideStatus.DISPATCH_OPERATEUR;
    }

    /**
     * Corps {@code ManualAssignment} : {@code driverId} obligatoire (UUID, contrôlé à la lecture du corps).
     *
     * @return le chauffeur choisi
     * @throws RideException {@code 400 VALIDATION_ERROR} sur le corps ou sur {@code driverId}
     */
    static UUID manualAssignment(ManualAssignmentRequest body) {
        if (body == null) {
            throw RideException.invalid(null, "Corps de requête absent : un objet JSON est attendu.");
        }
        if (body.driverId() == null) {
            throw RideException.invalid("driverId", "Le champ driverId est obligatoire.");
        }
        return body.driverId();
    }

    /**
     * Forme canonique d'une attribution manuelle pour l'idempotence : la course visée et le chauffeur choisi. Seule son
     * empreinte SHA-256 est conservée.
     */
    static String assignmentFingerprint(UUID rideId, UUID driverId) {
        return "rideId=" + rideId + "|driverId=" + driverId;
    }

    /**
     * Vrai si le numéro du passager ou du client est livré au chauffeur au statut donné : {@code ACCEPTEE} et
     * {@code SUR_PLACE} seulement (ADR 0019, conséquences : « le numéro du passager n'est livré à la tablette que de
     * {@code ACCEPTEE} à {@code SUR_PLACE} »). Écart connu avec le contrat : le schéma {@code PassengerSummary} et
     * l'opération {@code getRide} disent encore « de {@code ACCEPTEE} à {@code TERMINEE} » ; l'ADR prime, et
     * l'architecte alignera le contrat.
     */
    static boolean driverSeesCustomerPhone(RideStatus status) {
        return switch (status) {
            case ACCEPTEE, SUR_PLACE -> true;
            default -> false;
        };
    }

    /**
     * Vrai si le passager voit son chauffeur ({@code Ride.driver} : identifiant, prénom, note moyenne) au statut donné :
     * {@code ACCEPTEE}, {@code SUR_PLACE} et {@code EN_COURSE}, les trois écrans de suivi (ADR 0033, contrat
     * {@code DriverSummary.averageRating}). Limité aux trois statuts de suivi par l'issue #714 ; {@code driver} reste nul dans les autres statuts (le contrat rend pourtant {@code contactPhoneNumber} visible jusqu'à {@code TERMINEE} : à traiter avec #56).
     */
    static boolean passengerSeesDriver(RideStatus status) {
        return switch (status) {
            case ACCEPTEE, SUR_PLACE, EN_COURSE -> true;
            default -> false;
        };
    }

    private static String canonical(Place place) {
        return place.point().lat() + "," + place.point().lng() + "|label=" + sized(place.label()) + "|landmarkId="
                + (place.landmarkId() == null ? "-" : place.landmarkId());
    }

    /**
     * Vrai si le texte contient un caractère de contrôle (catégorie Unicode {@code Cc} : U+0000 à U+001F, U+007F à
     * U+009F) autre que la tabulation, le saut de ligne et le retour chariot. U+0000 est refusé par PostgreSQL dans un
     * texte et provoquerait une erreur 500. Appliqué au seul motif d'annulation.
     */
    static boolean hasForbiddenControl(String text) {
        return text.codePoints().anyMatch(c -> Character.isISOControl(c) && c != '\t' && c != '\n' && c != '\r');
    }

    /** Longueur en caractères (points de code), comme {@code maxLength} de JSON Schema. */
    private static int length(String text) {
        return text.codePointCount(0, text.length());
    }

    /** Texte précédé de sa longueur, pour qu'aucun libellé ne puisse imiter un autre champ ; {@code -} pour absent. */
    private static String sized(String text) {
        return text == null ? "-" : text.length() + ":" + text;
    }
}
