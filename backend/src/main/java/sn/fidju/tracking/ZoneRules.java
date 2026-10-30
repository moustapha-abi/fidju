package sn.fidju.tracking;

/**
 * Règles de saisie des zones, reprises des schémas {@code ZoneCreate} et {@code ZoneUpdate} du contrat, et du paramètre
 * {@code Limit}. Mêmes conventions que le module Flotte : texte débarrassé de ses espaces de début et de fin, caractère
 * de contrôle refusé (C58).
 */
final class ZoneRules {

    static final int NAME_MAX = 100;
    static final int PAGE_LIMIT_DEFAULT = 20;
    static final int PAGE_LIMIT_MAX = 100;

    private ZoneRules() {}

    /** Nom de la zone : obligatoire, de 1 à 100 caractères après retrait des espaces de début et de fin. */
    static String name(String value) {
        if (value != null && value.codePoints().anyMatch(c -> Character.getType(c) == Character.CONTROL)) {
            throw ZoneException.invalid("name", "Le champ name contient un caractère de contrôle.");
        }
        String name = value == null ? "" : value.strip();
        if (name.isEmpty()) {
            throw ZoneException.invalid("name", "Le champ name est obligatoire.");
        }
        if (name.codePointCount(0, name.length()) > NAME_MAX) {
            throw ZoneException.invalid("name", "Le champ name dépasse " + NAME_MAX + " caractères.");
        }
        return name;
    }

    /** Type de la zone : obligatoire à la création. */
    static ZoneType type(ZoneType value) {
        if (value == null) {
            throw ZoneException.invalid("type", "Le champ type est obligatoire.");
        }
        return value;
    }

    /** Taille d'une page : de 1 à 100, 20 si elle est absente. */
    static int pageLimit(Integer value) {
        if (value == null) {
            return PAGE_LIMIT_DEFAULT;
        }
        if (value < 1 || value > PAGE_LIMIT_MAX) {
            throw ZoneException.invalid(
                    "limit", "La taille de page doit être comprise entre 1 et " + PAGE_LIMIT_MAX + ".");
        }
        return value;
    }
}
