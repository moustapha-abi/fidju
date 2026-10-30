package sn.fidju.tracking;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Routes des zones (tag {@code tracking} du contrat) : {@code listZones}, {@code createZone}, {@code getZone} et
 * {@code updateZone}. Les rôles reprennent l'extension {@code x-roles} de chaque opération. Les erreurs sont rendues
 * par {@link ZoneProblemHandler}.
 *
 * <p>L'en-tête {@code Idempotency-Key}, facultatif sur ces routes, est lu et contrôlé (UUID) mais pas encore mémorisé,
 * comme dans les modules Flotte et Tarification : voir {@code backend/README.md}, « Module Suivi ».
 */
@RestController
@RequestMapping("/api/v1/zones")
class ZoneController {

    static final String IDEMPOTENCY_KEY = "Idempotency-Key";

    /** {@code x-roles} de {@code listZones} et {@code getZone} : tous les rôles du contrat sauf {@code TABLET}. */
    static final String READ_ROLES =
            "hasAnyRole('PASSENGER', 'DRIVER', 'OPERATOR', 'FLEET_MANAGER', 'SUPPORT', 'ADMIN')";

    /** {@code x-roles} de {@code createZone} et {@code updateZone}. */
    static final String WRITE_ROLES = "hasAnyRole('FLEET_MANAGER', 'ADMIN')";

    private final ZoneService zones;

    ZoneController(ZoneService zones) {
        this.zones = zones;
    }

    /** {@code listZones} : tri par nom, filtre facultatif {@code type}. */
    @GetMapping
    @PreAuthorize(READ_ROLES)
    public Zone.Page listZones(
            @RequestParam(name = "cursor", required = false) String cursor,
            @RequestParam(name = "limit", required = false) Integer limit,
            @RequestParam(name = "type", required = false) ZoneType type) {
        return zones.list(type, cursor, limit);
    }

    /** {@code createZone} : 201 et la zone créée. */
    @PostMapping
    @PreAuthorize(WRITE_ROLES)
    public ResponseEntity<Zone> createZone(
            @RequestHeader(name = IDEMPOTENCY_KEY, required = false) UUID idempotencyKey,
            @RequestBody CreateRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(zones.create(request.name(), request.type(), request.geometry()));
    }

    /** {@code getZone}. */
    @GetMapping("/{zoneId}")
    @PreAuthorize(READ_ROLES)
    public Zone getZone(@PathVariable("zoneId") UUID zoneId) {
        return zones.get(zoneId);
    }

    /** {@code updateZone} : remplace le nom et le polygone ; le type ne change pas. */
    @PutMapping("/{zoneId}")
    @PreAuthorize(WRITE_ROLES)
    public Zone updateZone(
            @PathVariable("zoneId") UUID zoneId,
            @RequestHeader(name = IDEMPOTENCY_KEY, required = false) UUID idempotencyKey,
            @RequestBody UpdateRequest request) {
        return zones.update(zoneId, request.name(), request.geometry());
    }

    /**
     * Corps {@code ZoneCreate}. Le polygone est lu comme un nœud JSON et contrôlé par {@link ZoneGeometry}, sans
     * conversion implicite (un texte à la place d'un nombre est refusé).
     */
    record CreateRequest(String name, ZoneType type, JsonNode geometry) {

        /** Ni le nom ni le polygone dans un journal. */
        @Override
        public String toString() {
            return "ZoneCreate[type=" + type + "]";
        }
    }

    /**
     * Corps {@code ZoneUpdate}. Un champ {@code type} éventuel n'appartient pas au schéma et est ignoré : le type d'une
     * zone ne change pas.
     */
    record UpdateRequest(String name, JsonNode geometry) {

        @Override
        public String toString() {
            return "ZoneUpdate[]";
        }
    }
}
