package sn.fidju.ride;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import sn.fidju.ride.HailedRideRequest.PlaceBody;
import sn.fidju.ride.HailedRideRequest.PointBody;
import sn.fidju.shared.GeoPoint;

/**
 * Règles de {@code createHailedRide} reprises du contrat (opération, schémas {@code HailedRideCreate}, {@code Place},
 * {@code Point}, {@code Ride}) et de l'ADR 0015. Aucun prix, délai, tolérance ni zone n'est fixé ici : le prix vient du
 * module Tarification, la zone de service du module Suivi.
 *
 * <p>Les messages d'erreur ne recopient jamais une valeur reçue (coordonnée, libellé).
 *
 * <p>L'heure du geste sur la tablette ({@code occurredAt}) n'est jamais un motif de refus : l'heure de l'appareil est
 * une information conservée à côté de l'heure de réception, qui seule fait foi (ADR 0015, point 6), et un refus serait
 * définitif pour la file locale de la tablette. Seul son format est contrôlé, à la lecture du corps.
 */
final class RideRules {

    /** {@code maxLength} de {@code Place.label}. */
    static final int LABEL_MAX_LENGTH = 200;

    /**
     * Mode de paiement d'une course hélée. Le contrat ne fixe aucune règle : {@code HailedRideCreate} ne porte pas de
     * mode, mais {@code Ride.paymentMethod} est obligatoire et non nul. {@code CASH} est la seule valeur atteignable :
     * le paiement mobile est lancé par le passager depuis son app ({@code initiateMobileMoneyPayment},
     * {@code x-roles: [PASSENGER]}) et le mode ne peut être changé que par le passager ou l'opérateur
     * ({@code changeRidePaymentMethod}), alors qu'une course hélée n'a pas de compte passager. Choix à confirmer par
     * l'architecte (compte rendu de L1-RID-03, partie 1).
     */
    static final PaymentMethod HAILED_PAYMENT_METHOD = PaymentMethod.CASH;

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
        if (body == null) {
            return null;
        }
        GeoPoint point = point("dropoff.point", body.point());
        String label = body.label();
        if (label != null && label.codePointCount(0, label.length()) > LABEL_MAX_LENGTH) {
            throw RideException.invalid(
                    "dropoff.label", "Le libellé de l'arrivée ne doit pas dépasser " + LABEL_MAX_LENGTH + " caractères.");
        }
        return new Place(point, label, body.landmarkId());
    }

    /**
     * Forme canonique de la requête pour l'idempotence : deux requêtes de même forme sont la même. Seule son empreinte
     * SHA-256 est conservée, jamais cette forme.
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

    /** Texte précédé de sa longueur, pour qu'aucun libellé ne puisse imiter un autre champ ; {@code -} pour absent. */
    private static String sized(String text) {
        return text == null ? "-" : text.length() + ":" + text;
    }
}
