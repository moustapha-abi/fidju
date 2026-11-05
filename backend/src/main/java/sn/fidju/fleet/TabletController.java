package sn.fidju.fleet;

import static sn.fidju.fleet.VehicleController.IDEMPOTENCY_KEY;
import static sn.fidju.fleet.VehicleController.notNull;

import com.fasterxml.jackson.annotation.JsonSetter;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Routes des tablettes (tag {@code fleet} du contrat) : {@code listTablets}, {@code createTablet}, {@code getTablet},
 * {@code updateTablet}, {@code assignTabletToVehicle}, {@code unassignTabletFromVehicle} et {@code revokeTablet}. Les
 * rôles reprennent
 * l'extension {@code x-roles} de chaque opération. Les erreurs sont rendues par {@link FleetProblemHandler}.
 *
 * <p>IMEI et numéro de SIM ne sont jamais journalisés : aucun corps n'est écrit dans les journaux, et les corps de
 * requête masquent ces champs dans leur {@code toString()} (constat C47).
 */
@RestController
@RequestMapping("/api/v1/tablets")
class TabletController {

    /** {@code x-roles} de {@code listTablets} et {@code getTablet}. */
    static final String READ_ROLES = "hasAnyRole('FLEET_MANAGER', 'SUPPORT', 'ADMIN')";

    /**
     * {@code x-roles} de {@code createTablet}, {@code updateTablet}, de l'association, de la dissociation et de
     * {@code revokeTablet} (ADR 0041, point 1).
     */
    static final String WRITE_ROLES = "hasAnyRole('FLEET_MANAGER', 'ADMIN')";

    private final FleetService fleet;

    TabletController(FleetService fleet) {
        this.fleet = fleet;
    }

    /** {@code listTablets} : tri par date d'enregistrement décroissante. */
    @GetMapping
    @PreAuthorize(READ_ROLES)
    public FleetPage<Tablet> listTablets(
            @RequestParam(name = "cursor", required = false) String cursor,
            @RequestParam(name = "limit", required = false) Integer limit,
            @RequestParam(name = "associated", required = false) Boolean associated) {
        return fleet.listTablets(associated, cursor, limit);
    }

    /** {@code createTablet} : 201 et la tablette créée, non associée. */
    @PostMapping
    @PreAuthorize(WRITE_ROLES)
    public ResponseEntity<Tablet> createTablet(
            @RequestHeader(name = IDEMPOTENCY_KEY, required = false) UUID idempotencyKey,
            @RequestBody CreateRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(fleet.registerTablet(request.toNewTablet()));
    }

    /** {@code getTablet}. */
    @GetMapping("/{tabletId}")
    @PreAuthorize(READ_ROLES)
    public Tablet getTablet(@PathVariable("tabletId") UUID tabletId) {
        return fleet.getTablet(tabletId);
    }

    /** {@code updateTablet} : modèle, numéro de SIM, version de l'app. L'IMEI ne se modifie pas. */
    @PatchMapping("/{tabletId}")
    @PreAuthorize(WRITE_ROLES)
    public Tablet updateTablet(
            @PathVariable("tabletId") UUID tabletId,
            @RequestHeader(name = IDEMPOTENCY_KEY, required = false) UUID idempotencyKey,
            @RequestBody UpdateRequest request) {
        return fleet.updateTablet(tabletId, request.toChanges());
    }

    /** {@code assignTabletToVehicle} : une tablette n'est associée qu'à un seul véhicule à la fois. */
    @PutMapping("/{tabletId}/vehicle")
    @PreAuthorize(WRITE_ROLES)
    public Tablet assignTabletToVehicle(
            @PathVariable("tabletId") UUID tabletId,
            @RequestHeader(name = IDEMPOTENCY_KEY, required = false) UUID idempotencyKey,
            @RequestBody AssignmentRequest request) {
        return fleet.assignTablet(tabletId, notNull("vehicleId", request.vehicleId()));
    }

    /** {@code unassignTabletFromVehicle} : sans effet sur une tablette libre. */
    @DeleteMapping("/{tabletId}/vehicle")
    @PreAuthorize(WRITE_ROLES)
    public Tablet unassignTabletFromVehicle(
            @PathVariable("tabletId") UUID tabletId,
            @RequestHeader(name = IDEMPOTENCY_KEY, required = false) UUID idempotencyKey) {
        return fleet.unassignTablet(tabletId);
    }

    /**
     * {@code revokeTablet} : sans corps ; 200 et la fiche révoquée, ou telle quelle si elle l'était déjà. Aucune route ne
     * lève une révocation (ADR 0041, point 2).
     */
    @PostMapping("/{tabletId}/revoke")
    @PreAuthorize(WRITE_ROLES)
    public Tablet revokeTablet(
            @PathVariable("tabletId") UUID tabletId,
            @RequestHeader(name = IDEMPOTENCY_KEY, required = false) UUID idempotencyKey) {
        return fleet.revokeTablet(tabletId);
    }

    /** Corps {@code TabletCreate}. Format de l'IMEI et bornes des textes contrôlés par {@link FleetRules}. */
    record CreateRequest(String imei, String model, String simNumber, String appVersion) {

        NewTablet toNewTablet() {
            return new NewTablet(imei, model, simNumber, appVersion);
        }

        /** IMEI et numéro de SIM masqués (constat C47). */
        @Override
        public String toString() {
            return "CreateRequest[imei=***, model=" + model + ", simNumber=***, appVersion=" + appVersion + "]";
        }
    }

    /**
     * Corps {@code TabletUpdate} ({@code minProperties: 1}). Aucun de ses champs n'admet {@code null}. Un champ hors du
     * schéma, l'IMEI par exemple, est ignoré.
     */
    static final class UpdateRequest {

        private boolean hasModel;
        private boolean hasSimNumber;
        private boolean hasAppVersion;
        private String model;
        private String simNumber;
        private String appVersion;

        @JsonSetter("model")
        void model(String value) {
            hasModel = true;
            model = value;
        }

        @JsonSetter("simNumber")
        void simNumber(String value) {
            hasSimNumber = true;
            simNumber = value;
        }

        @JsonSetter("appVersion")
        void appVersion(String value) {
            hasAppVersion = true;
            appVersion = value;
        }

        TabletChanges toChanges() {
            if (!(hasModel || hasSimNumber || hasAppVersion)) {
                throw new FleetException(FleetErrorCode.VALIDATION_ERROR, "Aucun champ à modifier.");
            }
            return new TabletChanges(
                    hasModel ? notNull("model", model) : null,
                    hasSimNumber ? notNull("simNumber", simNumber) : null,
                    hasAppVersion ? notNull("appVersion", appVersion) : null);
        }

        /** Numéro de SIM masqué (constat C47). */
        @Override
        public String toString() {
            return "UpdateRequest[model=" + model + ", simNumber=" + (simNumber == null ? null : "***")
                    + ", appVersion=" + appVersion + "]";
        }
    }

    /** Corps {@code TabletVehicleAssignment}. */
    record AssignmentRequest(UUID vehicleId) {}
}
