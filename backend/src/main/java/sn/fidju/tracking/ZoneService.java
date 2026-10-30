package sn.fidju.tracking;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.fidju.shared.GeoPoint;
import sn.fidju.shared.IdGenerator;

/**
 * Service des zones (L1-TRK-03, partie 1) : création, lecture, liste et modification (routes {@code /api/v1/zones}),
 * et appartenance d'un point à la zone de service ({@link ServiceZones}, API publique du module).
 *
 * <p>Ordre des contrôles d'une écriture : nom et type ({@code 400}), forme du polygone ({@code 400}), coordonnées et
 * fermeture des anneaux ({@code 422}), validité PostGIS ({@code 422}), puis existence de la zone pour une modification
 * ({@code 404}). Aucun polygone n'est fixé par le cœur : la zone de service est tracée au back-office.
 *
 * <p>Journal : chaque création et chaque modification sont écrites dans le journal applicatif avec l'identifiant de la
 * zone, son type et le {@code sub} du compte ({@link TrackingActor}) ; jamais le nom ni une coordonnée. Une écriture
 * sans auteur identifiable (pas de jeton, ou {@code sub} qui n'est pas un UUID) est refusée en {@code 403} avant tout
 * contrôle et toute lecture de la base (même règle que le tarif, C79). Ce n'est pas un
 * journal d'audit (même limite que les modules Flotte et Tarification).
 */
@Service
@Transactional
class ZoneService implements ServiceZones {

    private static final Logger log = LoggerFactory.getLogger(ZoneService.class);

    private final ZoneRepository zones;
    private final IdGenerator ids;
    private final Clock clock;

    ZoneService(ZoneRepository zones, IdGenerator ids, Clock clock) {
        this.zones = zones;
        this.ids = ids;
        this.clock = clock;
    }

    /** {@code createZone}. */
    Zone create(String name, ZoneType type, JsonNode geometry) {
        UUID author = TrackingActor.requiredUserId();
        String checkedName = ZoneRules.name(name);
        ZoneType checkedType = ZoneRules.type(type);
        String polygon = validPolygon(geometry);
        UUID id = ids.newId();
        zones.insert(id, checkedName, checkedType, polygon, now());
        log.info("Zone {} créée par le compte {}, type {}.", id, author, checkedType);
        return zones.findById(id).orElseThrow();
    }

    /** {@code getZone}. */
    @Transactional(readOnly = true)
    Zone get(UUID id) {
        return zones.findById(id).orElseThrow(ZoneException::notFound);
    }

    /** {@code updateZone} : remplace le nom et le polygone ; le type ne change pas. */
    Zone update(UUID id, String name, JsonNode geometry) {
        UUID author = TrackingActor.requiredUserId();
        String checkedName = ZoneRules.name(name);
        String polygon = validPolygon(geometry);
        Zone before = zones.findByIdForUpdate(id).orElseThrow(ZoneException::notFound);
        zones.update(id, checkedName, polygon, now());
        Zone after = zones.findById(id).orElseThrow();
        List<String> changed = new ArrayList<>();
        if (!before.name().equals(after.name())) {
            changed.add("name");
        }
        if (!Objects.equals(before.geometry(), after.geometry())) {
            changed.add("geometry");
        }
        // Noms des champs seulement, jamais leurs valeurs.
        log.info("Zone {} ({}) modifiée par le compte {} : {}.", id, after.type(), author, changed);
        return after;
    }

    /**
     * {@code listZones} : tri par nom, puis par identifiant. Le curseur ne porte que l'identifiant de la dernière zone
     * de la page ; son nom, clé de tri, est relu en base. Une zone renommée entre deux pages reprend la liste à son
     * nouveau nom (pas de verrou entre deux requêtes) ; une zone inconnue rend le curseur invalide.
     */
    @Transactional(readOnly = true)
    Zone.Page list(ZoneType type, String cursor, Integer limit) {
        int size = ZoneRules.pageLimit(limit);
        UUID afterId = ZoneCursor.read(cursor);
        String afterName = afterId == null ? null : zones.findNameById(afterId).orElseThrow(ZoneCursor::invalid);
        List<Zone> found = zones.findPage(type, afterName, afterId, size + 1);
        if (found.size() <= size) {
            return new Zone.Page(found, null);
        }
        List<Zone> items = found.subList(0, size);
        return new Zone.Page(items, ZoneCursor.of(items.get(size - 1).id()));
    }

    @Override
    @Transactional(readOnly = true)
    public boolean isInServiceArea(GeoPoint point) {
        Objects.requireNonNull(point, "point");
        ZoneRepository.ServiceAreaCheck check = zones.checkServiceArea(point);
        if (check.serviceZones() == 0) {
            // Ni le point ni rien qui en dépende : seulement le constat, pour l'exploitation.
            log.warn("Aucune zone de service enregistrée : tout point est considéré hors zone.");
            return false;
        }
        return check.covered();
    }

    private String validPolygon(JsonNode geometry) {
        String polygon = ZoneGeometry.toGeoJson(geometry);
        if (!zones.isValidPolygon(polygon)) {
            throw ZoneException.geometryInvalid(
                    ZoneGeometry.FIELD,
                    "Polygone invalide : auto-intersection, anneau dégénéré ou trou hors de l'enveloppe.");
        }
        return polygon;
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MILLIS);
    }
}
