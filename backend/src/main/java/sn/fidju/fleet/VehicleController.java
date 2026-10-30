package sn.fidju.fleet;

import com.fasterxml.jackson.annotation.JsonSetter;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Routes des véhicules (tag {@code fleet} du contrat) : {@code listVehicles}, {@code createVehicle}, {@code getVehicle}
 * et {@code updateVehicle}. Les rôles reprennent l'extension {@code x-roles} de chaque opération. Les erreurs sont
 * rendues par {@link FleetProblemHandler}.
 *
 * <p>L'en-tête {@code Idempotency-Key}, facultatif sur ces routes, est lu et contrôlé (UUID) mais pas encore mémorisé :
 * voir {@code backend/README.md}, « Module Flotte ».
 */
@RestController
@RequestMapping("/api/v1/vehicles")
class VehicleController {

    static final String IDEMPOTENCY_KEY = "Idempotency-Key";

    /** {@code x-roles} de {@code listVehicles} et {@code getVehicle}. */
    static final String READ_ROLES = "hasAnyRole('OPERATOR', 'FLEET_MANAGER', 'SUPPORT', 'ADMIN')";

    /** {@code x-roles} de {@code createVehicle} et {@code updateVehicle}. */
    static final String WRITE_ROLES = "hasAnyRole('FLEET_MANAGER', 'ADMIN')";

    private final FleetService fleet;

    VehicleController(FleetService fleet) {
        this.fleet = fleet;
    }

    /** {@code listVehicles} : tri par immatriculation. */
    @GetMapping
    @PreAuthorize(READ_ROLES)
    public FleetPage<Vehicle> listVehicles(
            @RequestParam(name = "cursor", required = false) String cursor,
            @RequestParam(name = "limit", required = false) Integer limit,
            @RequestParam(name = "status", required = false) VehicleStatus status) {
        return fleet.listVehicles(status, cursor, limit);
    }

    /** {@code createVehicle} : 201 et le véhicule créé, sans tablette. */
    @PostMapping
    @PreAuthorize(WRITE_ROLES)
    public ResponseEntity<Vehicle> createVehicle(
            @RequestHeader(name = IDEMPOTENCY_KEY, required = false) UUID idempotencyKey,
            @RequestBody CreateRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(fleet.createVehicle(request.toNewVehicle()));
    }

    /** {@code getVehicle}. */
    @GetMapping("/{vehicleId}")
    @PreAuthorize(READ_ROLES)
    public Vehicle getVehicle(@PathVariable("vehicleId") UUID vehicleId) {
        return fleet.getVehicle(vehicleId);
    }

    /** {@code updateVehicle} : seuls les champs présents sont modifiés. */
    @PatchMapping("/{vehicleId}")
    @PreAuthorize(WRITE_ROLES)
    public Vehicle updateVehicle(
            @PathVariable("vehicleId") UUID vehicleId,
            @RequestHeader(name = IDEMPOTENCY_KEY, required = false) UUID idempotencyKey,
            @RequestBody UpdateRequest request) {
        return fleet.updateVehicle(vehicleId, request.toChanges());
    }

    /** Corps {@code VehicleCreate}. Les bornes des textes et de la capacité sont contrôlées par {@link FleetRules}. */
    record CreateRequest(
            String plateNumber,
            String fleetNumber,
            String model,
            Integer seatCapacity,
            Long odometerKm,
            VehicleStatus status) {

        NewVehicle toNewVehicle() {
            FleetRules.plateNumber(plateNumber);
            FleetRules.model(model);
            if (seatCapacity == null) {
                throw FleetException.invalid("seatCapacity", "Le champ seatCapacity est obligatoire.");
            }
            if (odometerKm == null) {
                throw FleetException.invalid("odometerKm", "Le champ odometerKm est obligatoire.");
            }
            return new NewVehicle(plateNumber, fleetNumber, model, seatCapacity, odometerKm, status);
        }
    }

    /**
     * Corps {@code VehicleUpdate} ({@code minProperties: 1}). Chaque champ retient s'il était présent, pour distinguer un
     * champ absent (inchangé) d'un champ à {@code null} : seul {@code fleetNumber} admet {@code null}, qui l'efface.
     */
    static final class UpdateRequest {

        private boolean hasPlateNumber;
        private boolean hasFleetNumber;
        private boolean hasModel;
        private boolean hasSeatCapacity;
        private boolean hasStatus;
        private String plateNumber;
        private String fleetNumber;
        private String model;
        private Integer seatCapacity;
        private VehicleStatus status;

        @JsonSetter("plateNumber")
        void plateNumber(String value) {
            hasPlateNumber = true;
            plateNumber = value;
        }

        @JsonSetter("fleetNumber")
        void fleetNumber(String value) {
            hasFleetNumber = true;
            fleetNumber = value;
        }

        @JsonSetter("model")
        void model(String value) {
            hasModel = true;
            model = value;
        }

        @JsonSetter("seatCapacity")
        void seatCapacity(Integer value) {
            hasSeatCapacity = true;
            seatCapacity = value;
        }

        @JsonSetter("status")
        void status(VehicleStatus value) {
            hasStatus = true;
            status = value;
        }

        VehicleChanges toChanges() {
            if (!(hasPlateNumber || hasFleetNumber || hasModel || hasSeatCapacity || hasStatus)) {
                throw new FleetException(FleetErrorCode.VALIDATION_ERROR, "Aucun champ à modifier.");
            }
            VehicleChanges changes = VehicleChanges.none();
            if (hasPlateNumber) {
                changes = changes.withPlateNumber(notNull("plateNumber", plateNumber));
            }
            if (hasFleetNumber) {
                changes = changes.withFleetNumber(fleetNumber);
            }
            if (hasModel) {
                changes = changes.withModel(notNull("model", model));
            }
            if (hasSeatCapacity) {
                changes = changes.withSeatCapacity(notNull("seatCapacity", seatCapacity));
            }
            if (hasStatus) {
                changes = changes.withStatus(notNull("status", status));
            }
            return changes;
        }
    }

    static <T> T notNull(String field, T value) {
        if (value == null) {
            throw FleetException.invalid(field, "Le champ " + field + " ne peut pas être null.");
        }
        return value;
    }
}
