package sn.fidju.ride;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import sn.fidju.ride.HailedRideRequest.PlaceBody;
import sn.fidju.ride.HailedRideRequest.PointBody;
import sn.fidju.shared.GeoPoint;
import sn.fidju.shared.Language;
import sn.fidju.shared.PhoneNumber;

/**
 * Règles de {@code createHailedRide}, {@code createOperatorRide} et {@code listRides} reprises du contrat (opérations,
 * schémas {@code HailedRideCreate}, {@code OperatorRideCreate}, {@code Place}, {@code Point}, {@code Ride}) et de
 * l'ADR 0015. Aucun prix, délai, tolérance ni zone n'est fixé ici : le prix vient du module Tarification, la zone de
 * service du module Suivi.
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

    private static String canonical(Place place) {
        return place.point().lat() + "," + place.point().lng() + "|label=" + sized(place.label()) + "|landmarkId="
                + (place.landmarkId() == null ? "-" : place.landmarkId());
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
