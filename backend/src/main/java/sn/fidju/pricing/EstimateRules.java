package sn.fidju.pricing;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.UUID;
import org.springframework.security.access.AccessDeniedException;
import sn.fidju.shared.GeoPoint;
import sn.fidju.shared.PhoneNumber;

/**
 * Règles de l'estimation du prix ({@code createPriceEstimate}, schéma {@code PriceEstimateRequest} du contrat), sans
 * base ni Spring : lecture des champs, rôle de l'auteur, code promotionnel, validité et contrôle d'une estimation à la
 * création d'une course. Aucun message ne recopie une valeur reçue (coordonnée, numéro, code).
 */
final class EstimateRules {

    static final String PICKUP_FIELD = "pickup";
    static final String DROPOFF_FIELD = "dropoff";
    static final String PROMO_CODE_FIELD = "promoCode";
    static final String CUSTOMER_PHONE_FIELD = "customerPhone";

    /** Longueur du code promotionnel ({@code minLength} et {@code maxLength} du contrat). */
    static final int PROMO_CODE_MIN_LENGTH = 1;
    static final int PROMO_CODE_MAX_LENGTH = 30;

    private EstimateRules() {}

    /** Point du contrat ({@code Point}) : objet, latitude et longitude présentes et dans leurs bornes. */
    static GeoPoint point(String field, Double lat, Double lng, boolean present) {
        if (!present) {
            throw PricingException.invalid(field, "Le champ " + field + " est obligatoire.");
        }
        if (lat == null) {
            throw PricingException.invalid(field + ".lat", "La latitude est obligatoire.");
        }
        if (!GeoPoint.isLatitude(lat)) {
            throw PricingException.invalid(field + ".lat", "La latitude doit être comprise entre -90 et 90.");
        }
        if (lng == null) {
            throw PricingException.invalid(field + ".lng", "La longitude est obligatoire.");
        }
        if (!GeoPoint.isLongitude(lng)) {
            throw PricingException.invalid(field + ".lng", "La longitude doit être comprise entre -180 et 180.");
        }
        return new GeoPoint(lat, lng);
    }

    /**
     * Rôle de l'auteur parmi les {@code x-roles} de l'opération, d'après les autorités du jeton ({@code ROLE_*}). Un
     * jeton n'en porte normalement qu'un (chaque client émetteur n'en fait valoir qu'un parmi les trois) ; s'il en
     * porte plusieurs (client de développement), l'ordre {@code OPERATOR}, {@code DRIVER}, {@code PASSENGER} décide.
     *
     * @throws AccessDeniedException si aucun des trois rôles n'est porté ({@code 403})
     */
    static EstimateRequesterRole requesterRole(Collection<String> authorities) {
        for (EstimateRequesterRole role : new EstimateRequesterRole[] {
            EstimateRequesterRole.OPERATOR, EstimateRequesterRole.DRIVER, EstimateRequesterRole.PASSENGER
        }) {
            if (authorities.contains("ROLE_" + role.name())) {
                return role;
            }
        }
        throw new AccessDeniedException("Rôle non autorisé pour l'estimation du prix.");
    }

    /**
     * Numéro du client qui appelle ({@code customerPhone}) : au format du contrat s'il est fourni. Conservé pour
     * l'opérateur seulement ; pour le passager et le chauffeur, il est ignoré (ni conservé, ni renvoyé).
     *
     * @return le numéro saisi par l'opérateur, ou {@code null}
     */
    static PhoneNumber customerPhone(EstimateRequesterRole role, String value) {
        if (value == null) {
            return null;
        }
        if (!PhoneNumber.isValid(value)) {
            throw PricingException.invalid(
                    CUSTOMER_PHONE_FIELD, "Le numéro du client est attendu au format +221 suivi de 9 chiffres.");
        }
        return role == EstimateRequesterRole.OPERATOR ? PhoneNumber.of(value) : null;
    }

    /**
     * Code promotionnel saisi ({@code promoCode}) : de 1 à 30 caractères ; refusé au chauffeur (« le chauffeur ne peut
     * pas saisir de code ») ; pour l'opérateur, {@code customerPhone} est alors obligatoire.
     *
     * @return le code tel qu'il a été saisi, ou {@code null}
     */
    static String promoCode(EstimateRequesterRole role, String value, PhoneNumber customerPhone) {
        if (value == null) {
            return null;
        }
        int length = value.codePointCount(0, value.length());
        if (length < PROMO_CODE_MIN_LENGTH || length > PROMO_CODE_MAX_LENGTH) {
            throw PricingException.invalid(
                    PROMO_CODE_FIELD,
                    "Le code promotionnel compte de " + PROMO_CODE_MIN_LENGTH + " à " + PROMO_CODE_MAX_LENGTH
                            + " caractères.");
        }
        if (role == EstimateRequesterRole.DRIVER) {
            throw PricingException.invalid(PROMO_CODE_FIELD, "Le chauffeur ne peut pas saisir de code promotionnel.");
        }
        if (role == EstimateRequesterRole.OPERATOR && customerPhone == null) {
            throw PricingException.invalid(
                    CUSTOMER_PHONE_FIELD, "Le numéro du client est obligatoire avec un code promotionnel.");
        }
        return value;
    }

    /**
     * Forme canonique d'une demande d'estimation, pour l'empreinte d'idempotence : deux demandes de même forme sont la
     * même. Chaque texte est précédé de sa longueur ({@code -} s'il est absent), pour qu'aucun contenu ne puisse imiter
     * un séparateur. {@code customerPhone} est le numéro retenu ({@link #customerPhone}), jamais un numéro ignoré :
     * pour le passager et le chauffeur, {@code null}.
     */
    static String fingerprint(GeoPoint pickup, GeoPoint dropoff, String promoCode, String customerPhone) {
        return pickup.lat() + "|" + pickup.lng() + "|" + dropoff.lat() + "|" + dropoff.lng() + "|" + text(promoCode)
                + "|" + text(customerPhone);
    }

    private static String text(String value) {
        return value == null ? "-" : value.length() + ":" + value;
    }

    /** Fin de validité d'une estimation créée à {@code now}, à la milliseconde (ADR 0015). */
    static Instant expiresAt(Instant now, Duration validity) {
        return now.plus(validity).truncatedTo(ChronoUnit.MILLIS);
    }

    /**
     * Contrôle d'une estimation à la création d'une course, dans cet ordre : estimation connue et demandée par le même
     * compte ; non expirée ({@code now} strictement avant la fin de validité) et calculée sur le tarif toujours en
     * vigueur ; même numéro de client si l'opérateur en a saisi un. Une estimation sans numéro (passager, chauffeur, ou
     * opérateur sans code promotionnel) vaut pour tout numéro.
     *
     * @param estimate estimation lue, ou {@code null} si elle est inconnue
     * @param customerPhone numéro du client de la course, ou {@code null}
     */
    static EstimateCheck check(
            StoredEstimate estimate, UUID accountId, PhoneNumber customerPhone, UUID currentFareId, Instant now) {
        if (estimate == null || !estimate.createdByUserId().equals(accountId)) {
            return new EstimateCheck.Unknown();
        }
        if (!now.isBefore(estimate.expiresAt()) || !estimate.fareId().equals(currentFareId)) {
            return new EstimateCheck.Expired();
        }
        if (estimate.customerPhone() != null && !estimate.customerPhone().equals(customerPhone)) {
            return new EstimateCheck.CustomerPhoneMismatch();
        }
        return new EstimateCheck.Valid(
                estimate.id(),
                estimate.fareId(),
                estimate.priceXof(),
                estimate.discountXof(),
                estimate.amountDueXof(),
                estimate.pickup(),
                estimate.dropoff());
    }
}
