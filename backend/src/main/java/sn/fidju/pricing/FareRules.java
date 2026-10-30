package sn.fidju.pricing;

import com.fasterxml.jackson.databind.JsonNode;

/** Règles de saisie du module, reprises des bornes du contrat ({@code FareUpdate}, paramètre {@code Limit}). */
final class FareRules {

    static final String PRICE_FIELD = "priceXof";
    static final int PAGE_LIMIT_DEFAULT = 20;
    static final int PAGE_LIMIT_MAX = 100;

    private FareRules() {}

    /** Prix d'une course : au moins 1 XOF. */
    static long priceXof(long value) {
        if (value < 1) {
            throw invalidPrice();
        }
        return value;
    }

    /**
     * Prix lu tel qu'il est écrit dans le corps JSON : un entier JSON qui tient dans un {@code long} et vaut au moins
     * 1. Absent, {@code null}, décimal (même {@code 500.0}), texte ({@code "500"}), booléen ou trop grand : refusé.
     */
    static long priceXof(JsonNode value) {
        if (value == null || value.isNull() || value.isMissingNode()) {
            throw PricingException.invalid(PRICE_FIELD, "Le champ priceXof est obligatoire.");
        }
        if (!value.isIntegralNumber() || !value.canConvertToLong()) {
            throw invalidPrice();
        }
        return priceXof(value.longValue());
    }

    /** Taille d'une page de liste (paramètre {@code Limit} du contrat) : de 1 à 100, 20 si elle est absente. */
    static int pageLimit(Integer value) {
        if (value == null) {
            return PAGE_LIMIT_DEFAULT;
        }
        if (value < 1 || value > PAGE_LIMIT_MAX) {
            throw PricingException.invalid(
                    "limit", "La taille de page doit être comprise entre 1 et " + PAGE_LIMIT_MAX + ".");
        }
        return value;
    }

    private static PricingException invalidPrice() {
        return PricingException.invalid(
                PRICE_FIELD, "Le prix d'une course doit être un nombre entier de francs CFA, au moins 1.");
    }
}
