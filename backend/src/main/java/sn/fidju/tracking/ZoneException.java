package sn.fidju.tracking;

/**
 * Refus d'une opération sur les zones, avec son code du contrat. Le message est un texte fixe en français, destiné au
 * champ {@code detail} de la réponse d'erreur ; il ne recopie aucune valeur reçue (ni nom, ni coordonnée).
 */
class ZoneException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final ZoneErrorCode code;
    private final String field;

    private ZoneException(ZoneErrorCode code, String field, String detail) {
        super(detail);
        this.code = code;
        this.field = field;
    }

    static ZoneException invalid(String field, String detail) {
        return new ZoneException(ZoneErrorCode.VALIDATION_ERROR, field, detail);
    }

    static ZoneException geometryInvalid(String field, String detail) {
        return new ZoneException(ZoneErrorCode.ZONE_GEOMETRY_INVALID, field, detail);
    }

    static ZoneException notFound() {
        return new ZoneException(ZoneErrorCode.RESOURCE_NOT_FOUND, null, "Zone inconnue.");
    }

    ZoneErrorCode code() {
        return code;
    }

    /** Champ en cause (notation pointée), ou {@code null}. */
    String field() {
        return field;
    }
}
