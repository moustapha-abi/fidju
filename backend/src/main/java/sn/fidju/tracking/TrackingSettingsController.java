package sn.fidju.tracking;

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
 * Routes des paramètres de suivi (tag {@code tracking} du contrat, L1-TRK-01) : {@code getTrackingSettings} et
 * {@code updateTrackingSettings}. Les rôles reprennent l'extension {@code x-roles} de chaque opération. Les erreurs sont
 * rendues par {@link PositionProblemHandler}. Aucune route n'expose le journal des modifications.
 *
 * <p>L'en-tête {@code Idempotency-Key} est facultatif sur {@code updateTrackingSettings}. Envoyé, il est mémorisé avec la
 * réponse par {@link PositionIdempotency} : un renvoi de la même requête reçoit la réponse mémorisée
 * ({@code Idempotent-Replayed: true}), même après une autre saisie ; une autre requête avec la même clé est refusée
 * ({@code 422 IDEMPOTENCY_KEY_REUSED}). Absent, rien n'est mémorisé : des valeurs identiques à celles en vigueur ne
 * changent rien ({@link TrackingSettingsAdministration}).
 */
@RestController
class TrackingSettingsController {

    static final String IDEMPOTENCY_KEY = "Idempotency-Key";

    /** {@code x-roles} de {@code getTrackingSettings}. */
    static final String READ_ROLES = "hasAnyRole('FLEET_MANAGER', 'ADMIN')";

    /** {@code x-roles} de {@code updateTrackingSettings}. */
    static final String ADMIN_ROLE = "hasRole('ADMIN')";

    private final TrackingSettingsAdministration settings;
    private final PositionIdempotency idempotency;

    TrackingSettingsController(TrackingSettingsAdministration settings, PositionIdempotency idempotency) {
        this.settings = settings;
        this.idempotency = idempotency;
    }

    /** {@code getTrackingSettings} : 200 et les paramètres en vigueur, 404 {@code TRACKING_SETTINGS_NOT_SET} sinon. */
    @GetMapping("/api/v1/admin/tracking/settings")
    @PreAuthorize(READ_ROLES)
    public TrackingSettings getTrackingSettings() {
        return settings.current();
    }

    /**
     * {@code updateTrackingSettings} : 200 et les paramètres enregistrés (les cinq valeurs, ensemble). Ordre des
     * contrôles : rôle (filtre puis {@code @PreAuthorize}), en-tête {@code Idempotency-Key} (UUID), corps (aucune
     * mémorisation pour une requête invalide), auteur du jeton, puis clé d'idempotence si elle est envoyée : réponse
     * mémorisée rejouée avec {@code Idempotent-Replayed: true}, {@code 409 IDEMPOTENCY_REQUEST_IN_PROGRESS} ou
     * {@code 422 IDEMPOTENCY_KEY_REUSED} ({@link PositionIdempotency}). Sans clé, la saisie est traitée directement.
     */
    @PutMapping("/api/v1/admin/tracking/settings")
    @PreAuthorize(ADMIN_ROLE)
    public ResponseEntity<?> updateTrackingSettings(
            @RequestHeader(name = IDEMPOTENCY_KEY, required = false) UUID idempotencyKey,
            @RequestBody UpdateRequest request,
            HttpServletRequest http) {
        TrackingSettings requested = request.toSettings();
        if (idempotencyKey == null) {
            return ResponseEntity.ok(settings.replace(requested));
        }
        UUID caller = TrackingActor.requiredUserId();
        return idempotency.execute(
                new PositionIdempotency.Call(
                        caller,
                        idempotencyKey,
                        "updateTrackingSettings",
                        TrackingSettingsRules.fingerprint(requested),
                        HttpStatus.OK.value(),
                        http.getRequestURI()),
                () -> settings.replace(requested));
    }

    /**
     * Corps {@code TrackingSettings}. Les valeurs sont lues comme des nœuds JSON : un champ absent reste {@code null}
     * côté Java, un {@code null} JSON explicite devient un nœud nul (refusé), et tout ce qui n'a pas la forme du schéma
     * est refusé sans conversion ({@link TrackingSettingsRules}).
     */
    static final class UpdateRequest {

        private JsonNode reportingIntervals;
        private JsonNode operatingHours;
        private JsonNode offDutyMovementThresholdMeters;
        private JsonNode silentTabletThresholdSeconds;
        private JsonNode maxBatchSize;

        @JsonSetter("reportingIntervals")
        void reportingIntervals(JsonNode value) {
            reportingIntervals = value;
        }

        @JsonSetter("operatingHours")
        void operatingHours(JsonNode value) {
            operatingHours = value;
        }

        @JsonSetter("offDutyMovementThresholdMeters")
        void offDutyMovementThresholdMeters(JsonNode value) {
            offDutyMovementThresholdMeters = value;
        }

        @JsonSetter("silentTabletThresholdSeconds")
        void silentTabletThresholdSeconds(JsonNode value) {
            silentTabletThresholdSeconds = value;
        }

        @JsonSetter("maxBatchSize")
        void maxBatchSize(JsonNode value) {
            maxBatchSize = value;
        }

        TrackingSettings toSettings() {
            return TrackingSettingsRules.settings(
                    reportingIntervals,
                    operatingHours,
                    offDutyMovementThresholdMeters,
                    silentTabletThresholdSeconds,
                    maxBatchSize);
        }

        @Override
        public String toString() {
            return "UpdateRequest";
        }
    }
}
