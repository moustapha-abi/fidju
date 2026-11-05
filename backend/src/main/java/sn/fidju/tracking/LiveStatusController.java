package sn.fidju.tracking;

import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Routes de la vue « Flotte en direct » (tag {@code tracking} du contrat, L1-TRK-01, partie 2a) :
 * {@code listLatestVehiclePositions} et {@code getLatestVehiclePosition}. Lecture seule, sans en-tête
 * {@code Idempotency-Key}. Les erreurs sont rendues par {@link LiveStatusProblemHandler}.
 */
@RestController
@RequestMapping("/api/v1/tracking/vehicles")
class LiveStatusController {

    /**
     * {@code x-roles} des deux opérations : rôles du back-office ; {@code DRIVER}, {@code TABLET} et {@code PASSENGER}
     * sont refusés ({@code 403}).
     */
    static final String READ_ROLES = "hasAnyRole('OPERATOR', 'FLEET_MANAGER', 'SUPPORT', 'ADMIN')";

    private final LiveStatusService liveStatus;

    LiveStatusController(LiveStatusService liveStatus) {
        this.liveStatus = liveStatus;
    }

    /** {@code listLatestVehiclePositions} : tri par immatriculation, puis par identifiant. */
    @GetMapping("/positions/latest")
    @PreAuthorize(READ_ROLES)
    public VehicleLiveStatus.Page listLatestVehiclePositions(
            @RequestParam(name = "cursor", required = false) String cursor,
            @RequestParam(name = "limit", required = false) Integer limit) {
        return liveStatus.list(cursor, limit);
    }

    /** {@code getLatestVehiclePosition}. */
    @GetMapping("/{vehicleId}/positions/latest")
    @PreAuthorize(READ_ROLES)
    public VehicleLiveStatus getLatestVehiclePosition(@PathVariable("vehicleId") UUID vehicleId) {
        return liveStatus.get(vehicleId);
    }
}
