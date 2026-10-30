package sn.fidju.shared;

/**
 * Point WGS84 (SRID 4326), schéma {@code Point} du contrat : latitude et longitude en degrés décimaux
 * ({@code docs/conception/evenements-modules.md}, règle 9 : type point partagé).
 *
 * <p>Un point peut être la position d'une personne (départ d'un passager, position d'un tricycle) : {@link #toString()}
 * ne montre jamais les coordonnées, et les messages d'erreur ne recopient pas la valeur reçue.
 *
 * @param lat latitude, de -90 à 90
 * @param lng longitude, de -180 à 180
 */
public record GeoPoint(double lat, double lng) {

    public static final double MAX_LATITUDE = 90.0;
    public static final double MAX_LONGITUDE = 180.0;

    /**
     * @throws IllegalArgumentException si une coordonnée n'est pas un nombre fini ou sort de ses bornes
     */
    public GeoPoint {
        if (!isLatitude(lat)) {
            throw new IllegalArgumentException("Latitude hors de l'intervalle [-90, 90].");
        }
        if (!isLongitude(lng)) {
            throw new IllegalArgumentException("Longitude hors de l'intervalle [-180, 180].");
        }
    }

    /** Vrai pour un nombre fini de -90 à 90. */
    public static boolean isLatitude(double value) {
        return Double.isFinite(value) && value >= -MAX_LATITUDE && value <= MAX_LATITUDE;
    }

    /** Vrai pour un nombre fini de -180 à 180. */
    public static boolean isLongitude(double value) {
        return Double.isFinite(value) && value >= -MAX_LONGITUDE && value <= MAX_LONGITUDE;
    }

    /** Coordonnées masquées : un point n'entre jamais dans un journal. */
    @Override
    public String toString() {
        return "GeoPoint[coordonnées masquées]";
    }
}
