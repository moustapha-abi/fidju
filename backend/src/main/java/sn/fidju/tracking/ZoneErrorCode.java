package sn.fidju.tracking;

/** Erreurs des routes des zones, chacune portant le nom d'un code {@code ErrorCode} du contrat et son statut HTTP. */
enum ZoneErrorCode {
    /** 400 : champ absent ou qui ne respecte pas le schéma du contrat. */
    VALIDATION_ERROR(400, "Requête invalide"),
    /** 404 : zone inconnue. */
    RESOURCE_NOT_FOUND(404, "Ressource introuvable"),
    /** 422 : polygone invalide (anneau non fermé, coordonnée hors bornes, auto-intersection…). */
    ZONE_GEOMETRY_INVALID(422, "Polygone invalide");

    private final int httpStatus;
    private final String title;

    ZoneErrorCode(int httpStatus, String title) {
        this.httpStatus = httpStatus;
        this.title = title;
    }

    int httpStatus() {
        return httpStatus;
    }

    String title() {
        return title;
    }
}
