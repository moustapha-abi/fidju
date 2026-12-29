package sn.fidju.driver;

import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.databind.JsonNode;
import jakarta.servlet.http.HttpServletRequest;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * Routes des paramètres du module chauffeurs (tag {@code driver} du contrat) : {@code getDriverSettings} et
 * {@code updateDriverSettings}. Les erreurs sont rendues par {@link DriverProblemHandler}. {@code Idempotency-Key} est
 * facultatif ; envoyé, la réponse est mémorisée par {@link ShiftIdempotency}.
 */
@RestController
class DriverSettingsController {

    /** {@code x-roles} de {@code getDriverSettings}. */
    static final String READ_ROLES = "hasAnyRole('FLEET_MANAGER', 'ADMIN')";

    /** {@code x-roles} de {@code updateDriverSettings}. */
    static final String ADMIN_ROLE = "hasRole('ADMIN')";

    private static final String PATH = "/api/v1/admin/driver/settings";

    private final DriverSettingsAdministration settings;
    private final ShiftIdempotency idempotency;

    DriverSettingsController(DriverSettingsAdministration settings, ShiftIdempotency idempotency) {
        this.settings = settings;
        this.idempotency = idempotency;
    }

    /** {@code getDriverSettings} : 200 et les paramètres en vigueur, 404 {@code DRIVER_SETTINGS_NOT_SET} sinon. */
    @GetMapping(PATH)
    @PreAuthorize(READ_ROLES)
    public DriverSettings getDriverSettings() {
        return settings.current();
    }

    /**
     * {@code updateDriverSettings} : 200 et les paramètres enregistrés. Le corps est contrôlé avant la clé : une requête
     * invalide n'est pas mémorisée.
     */
    @PutMapping(PATH)
    @PreAuthorize(ADMIN_ROLE)
    public ResponseEntity<?> updateDriverSettings(
            @RequestHeader(name = ShiftController.IDEMPOTENCY_KEY, required = false) UUID idempotencyKey,
            @RequestBody UpdateRequest request,
            HttpServletRequest http) {
        DriverSettings requested = request.toSettings();
        if (idempotencyKey == null) {
            return ResponseEntity.ok(settings.replace(requested));
        }
        return idempotency.execute(
                new ShiftIdempotency.Call(
                        DriverActor.requiredUserId(),
                        idempotencyKey,
                        "updateDriverSettings",
                        requested.licenseExpiryNoticeDays() + ":" + requested.plannedShiftToleranceMinutes(),
                        HttpStatus.OK.value(),
                        http.getRequestURI()),
                () -> settings.replace(requested));
    }

    /** Corps {@code DriverSettings}, lu en nœuds JSON pour refuser tout ce qui n'est pas un entier JSON. */
    static final class UpdateRequest {

        private JsonNode licenseExpiryNoticeDays;
        private JsonNode plannedShiftToleranceMinutes;

        @JsonSetter(DriverSettingsRules.NOTICE_FIELD)
        void licenseExpiryNoticeDays(JsonNode value) {
            licenseExpiryNoticeDays = value;
        }

        @JsonSetter(DriverSettingsRules.TOLERANCE_FIELD)
        void plannedShiftToleranceMinutes(JsonNode value) {
            plannedShiftToleranceMinutes = value;
        }

        DriverSettings toSettings() {
            return DriverSettingsRules.settings(licenseExpiryNoticeDays, plannedShiftToleranceMinutes);
        }
    }
}
