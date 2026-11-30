package sn.fidju.payment;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * Règles de saisie des paramètres de paiement, reprises du schéma {@code PaymentSettingsUpdate} du contrat 3.14.0.
 *
 * <ul>
 *   <li>{@code mobilePaymentTimeoutSeconds} : obligatoire à chaque requête, entier JSON de 1 à 2 147 483 647 (int32) ;
 *       aucune valeur n'est fixée par le contrat ni par le code ;
 *   <li>{@code unpaidRideListingDays} : facultatif (absent : valeur en vigueur inchangée) ; {@code null}, décimal, texte
 *       ou hors de 1 à 364 : refusé.
 * </ul>
 */
final class PaymentSettingsRules {

    static final String TIMEOUT_FIELD = "mobilePaymentTimeoutSeconds";
    static final String LISTING_DAYS_FIELD = "unpaidRideListingDays";

    /** Durée de séjour décidée par l'ADR 0061, décision 9 : en vigueur tant qu'aucune saisie ne l'a changée. */
    static final int DECIDED_LISTING_DAYS = 90;

    static final int MIN_LISTING_DAYS = 1;

    /** Au plus 364 jours : la course est anonymisée à 12 mois (issue #322). */
    static final int MAX_LISTING_DAYS = 364;

    private PaymentSettingsRules() {}

    /**
     * Saisie lue telle qu'elle est écrite dans le corps JSON, sans conversion ni arrondi.
     *
     * @param timeout valeur du délai ({@code null} si le champ est absent)
     * @param listingDays valeur de la durée de séjour ({@code null} si le champ est absent ; un {@code null} JSON
     *     explicite est un nœud nul, refusé)
     * @throws PaymentException {@code VALIDATION_ERROR} avec le nom du champ ; le délai est contrôlé en premier
     */
    static PaymentSettingsChange change(JsonNode timeout, JsonNode listingDays) {
        int timeoutSeconds = integer(TIMEOUT_FIELD, timeout, 1, Integer.MAX_VALUE, "au moins 1");
        Integer days = listingDays == null || listingDays.isMissingNode()
                ? null
                : integer(
                        LISTING_DAYS_FIELD,
                        listingDays,
                        MIN_LISTING_DAYS,
                        MAX_LISTING_DAYS,
                        "compris entre " + MIN_LISTING_DAYS + " et " + MAX_LISTING_DAYS);
        return new PaymentSettingsChange(timeoutSeconds, days);
    }

    private static int integer(String field, JsonNode value, int min, int max, String bounds) {
        if (value == null || value.isNull() || value.isMissingNode()) {
            throw PaymentException.invalid(field, "Le champ " + field + " est obligatoire.");
        }
        if (!value.isIntegralNumber() || !value.canConvertToInt() || value.intValue() < min || value.intValue() > max) {
            throw PaymentException.invalid(field, "Le champ " + field + " doit être un nombre entier, " + bounds + ".");
        }
        return value.intValue();
    }

    /**
     * Message d'avertissement quand la durée de séjour enregistrée diffère de la valeur décidée (90 jours), {@code null}
     * sinon. Toute autre valeur impose de mettre à jour au préalable la politique de confidentialité et le registre des
     * traitements (avis de l'agent conformité). Aucune donnée personnelle.
     */
    static String warningFor(int days) {
        if (days == DECIDED_LISTING_DAYS) {
            return null;
        }
        return "unpaidRideListingDays = " + days + " jours, au lieu de " + DECIDED_LISTING_DAYS
                + " (ADR 0061, décision 9) : toute autre valeur impose de mettre à jour au préalable la politique de"
                + " confidentialité et le registre des traitements.";
    }
}
