package sn.fidju.dispatch;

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
 * Routes des paramètres d'attribution (tag {@code dispatch} du contrat, L1-DSP-01) : {@code getDispatchSettings} et
 * {@code updateDispatchSettings}. Les rôles reprennent l'extension {@code x-roles} de chaque opération. Les erreurs sont
 * rendues par {@link DispatchProblemHandler}.
 *
 * <p>L'en-tête {@code Idempotency-Key} est facultatif sur {@code updateDispatchSettings}. Envoyé, il est mémorisé avec
 * la réponse par {@link DispatchIdempotency} : un renvoi de la même requête reçoit la réponse mémorisée, même après une
 * autre saisie ; une autre requête avec la même clé est refusée. Absent, rien n'est mémorisé : voir
 * {@link DispatchSettingsAdministration}.
 */
@RestController
class DispatchSettingsController {

    static final String IDEMPOTENCY_KEY = "Idempotency-Key";

    /** {@code x-roles} de {@code getDispatchSettings}. */
    static final String READ_ROLES = "hasAnyRole('OPERATOR', 'ADMIN')";

    /** {@code x-roles} de {@code updateDispatchSettings}. */
    static final String ADMIN_ROLE = "hasRole('ADMIN')";

    private final DispatchSettingsAdministration settings;
    private final DispatchIdempotency idempotency;

    DispatchSettingsController(DispatchSettingsAdministration settings, DispatchIdempotency idempotency) {
        this.settings = settings;
        this.idempotency = idempotency;
    }

    /** {@code getDispatchSettings} : 200 et les paramètres en vigueur, 404 {@code DISPATCH_SETTINGS_NOT_SET} sinon. */
    @GetMapping("/api/v1/admin/dispatch/settings")
    @PreAuthorize(READ_ROLES)
    public DispatchSettings getDispatchSettings() {
        return settings.current();
    }

    /**
     * {@code updateDispatchSettings} : 200 et les paramètres enregistrés (les trois valeurs, ensemble). Ordre des
     * contrôles : rôle (filtre puis {@code @PreAuthorize}), en-tête {@code Idempotency-Key} (UUID), corps (aucune
     * mémorisation pour une requête invalide), auteur du jeton, puis clé d'idempotence si elle est envoyée : réponse
     * mémorisée rejouée avec {@code Idempotent-Replayed: true}, {@code 409 IDEMPOTENCY_REQUEST_IN_PROGRESS} ou
     * {@code 422 IDEMPOTENCY_KEY_REUSED} ({@link DispatchIdempotency}). Sans clé, la saisie est traitée directement.
     * L'empreinte mémorisée avec la clé comprend les trois valeurs.
     */
    @PutMapping("/api/v1/admin/dispatch/settings")
    @PreAuthorize(ADMIN_ROLE)
    public ResponseEntity<?> updateDispatchSettings(
            @RequestHeader(name = IDEMPOTENCY_KEY, required = false) UUID idempotencyKey,
            @RequestBody UpdateRequest request,
            HttpServletRequest http) {
        DispatchSettings requested = request.toSettings();
        if (idempotencyKey == null) {
            return ResponseEntity.ok(settings.replace(requested));
        }
        UUID caller = DispatchActor.requiredUserId();
        return idempotency.execute(
                new DispatchIdempotency.Call(
                        caller,
                        idempotencyKey,
                        "updateDispatchSettings",
                        fingerprint(requested),
                        HttpStatus.OK.value(),
                        http.getRequestURI()),
                () -> settings.replace(requested));
    }

    /** Forme canonique de la requête : les trois valeurs, dans l'ordre du schéma. */
    static String fingerprint(DispatchSettings requested) {
        return requested.searchRadiusMeters() + ":" + requested.offerTimeoutSeconds() + ":" + requested.maxAttempts();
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
