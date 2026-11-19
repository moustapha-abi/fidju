package sn.fidju.dispatch;

import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * Routes des paramètres d'attribution (tag {@code dispatch} du contrat, L1-DSP-01) : {@code getDispatchSettings} et
 * {@code updateDispatchSettings}. Les rôles reprennent l'extension {@code x-roles} de chaque opération. Les erreurs sont
 * rendues par {@link DispatchProblemHandler}.
 *
 * <p>L'en-tête {@code Idempotency-Key}, facultatif sur {@code updateDispatchSettings}, est lu et contrôlé (UUID) mais
 * pas mémorisé, comme sur {@code updateFare} : voir {@link DispatchSettingsAdministration}.
 */
@RestController
class DispatchSettingsController {

    static final String IDEMPOTENCY_KEY = "Idempotency-Key";

    /** {@code x-roles} de {@code getDispatchSettings}. */
    static final String READ_ROLES = "hasAnyRole('OPERATOR', 'ADMIN')";

    /** {@code x-roles} de {@code updateDispatchSettings}. */
    static final String ADMIN_ROLE = "hasRole('ADMIN')";

    private final DispatchSettingsAdministration settings;

    DispatchSettingsController(DispatchSettingsAdministration settings) {
        this.settings = settings;
    }

    /** {@code getDispatchSettings} : 200 et les paramètres en vigueur, 404 {@code DISPATCH_SETTINGS_NOT_SET} sinon. */
    @GetMapping("/api/v1/admin/dispatch/settings")
    @PreAuthorize(READ_ROLES)
    public DispatchSettings getDispatchSettings() {
        return settings.current();
    }

    /** {@code updateDispatchSettings} : 200 et les paramètres enregistrés (les trois valeurs, ensemble). */
    @PutMapping("/api/v1/admin/dispatch/settings")
    @PreAuthorize(ADMIN_ROLE)
    public DispatchSettings updateDispatchSettings(
            @RequestHeader(name = IDEMPOTENCY_KEY, required = false) UUID idempotencyKey,
            @RequestBody UpdateRequest request) {
        return settings.replace(request.toSettings());
    }

    /**
     * Corps {@code DispatchSettings}. Les valeurs sont lues comme des nœuds JSON pour refuser tout ce qui n'est pas un
     * entier JSON, sans conversion ni arrondi : voir {@link DispatchSettingsRules#positiveInt}.
     */
    static final class UpdateRequest {

        private JsonNode searchRadiusMeters;
        private JsonNode offerTimeoutSeconds;
        private JsonNode maxAttempts;

        @JsonSetter("searchRadiusMeters")
        void searchRadiusMeters(JsonNode value) {
            searchRadiusMeters = value;
        }

        @JsonSetter("offerTimeoutSeconds")
        void offerTimeoutSeconds(JsonNode value) {
            offerTimeoutSeconds = value;
        }

        @JsonSetter("maxAttempts")
        void maxAttempts(JsonNode value) {
            maxAttempts = value;
        }

        DispatchSettings toSettings() {
            return DispatchSettingsRules.settings(searchRadiusMeters, offerTimeoutSeconds, maxAttempts);
        }
    }
}
