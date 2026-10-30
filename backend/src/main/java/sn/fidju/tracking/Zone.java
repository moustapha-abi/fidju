package sn.fidju.tracking;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Schéma {@code Zone} du contrat.
 *
 * @param geometry polygone GeoJSON ({@code GeoJsonPolygon}), tel que PostGIS le restitue ({@code ST_AsGeoJSON})
 * @param updatedAt dernière modification, date de création à défaut
 */
record Zone(UUID id, String name, ZoneType type, JsonNode geometry, Instant updatedAt) {

    /** Polygone omis : il peut compter beaucoup de points, et un journal n'en a pas besoin. */
    @Override
    public String toString() {
        return "Zone[id=" + id + ", type=" + type + ", updatedAt=" + updatedAt + "]";
    }

    /**
     * Schéma {@code ZonePage} du contrat.
     *
     * @param nextCursor curseur de la page suivante, {@code null} sur la dernière page
     */
    record Page(List<Zone> items, String nextCursor) {

        Page {
            items = List.copyOf(items);
        }
    }
}
