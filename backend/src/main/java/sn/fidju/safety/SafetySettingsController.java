package sn.fidju.safety;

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
 * Routes des paramètres d'escalade des alertes (tag {@code safety} du contrat, L1-SAF-01) : {@code getSafetySettings}
 * et {@code updateSafetySettings}. Les rôles reprennent l'extension {@code x-roles} de chaque opération. Les erreurs
 * sont rendues par {@link SafetyProblemHandler}. Aucune route n'expose le journal des modifications.
 *
 * <p>L'en-tête {@code Idempotency-Key} est facultatif sur {@code updateSafetySettings}. Envoyé, il est mémorisé avec la
 * réponse par {@link SafetyIdempotency} : un renvoi de la même requête reçoit la réponse mémorisée
 * ({@code Idempotent-Replayed: true}), même après une autre saisie ; une autre requête avec la même clé est refusée
 * ({@code 422 IDEMPOTENCY_KEY_REUSED}). Absent, rien n'est mémorisé : des valeurs identiques à celles en vigueur ne
 * changent rien ({@link SafetySettingsAdministration}).
 *
 * <p>Ni le corps de la requête ni la réponse ne sont journalisés : ils portent des numéros de téléphone.
 */
@RestController
class SafetySettingsController {

    static final String IDEMPOTENCY_KEY = "Idempotency-Key";

    /** {@code x-roles} de {@code getSafetySettings}. */
    static final String READ_ROLES = "hasAnyRole('OPERATOR', 'ADMIN')";

    /** {@code x-roles} de {@code updateSafetySettings}. */
    static final String ADMIN_ROLE = "hasRole('ADMIN')";

    private final SafetySettingsAdministration settings;
    private final SafetyIdempotency idempotency;

    SafetySettingsController(SafetySettingsAdministration settings, SafetyIdempotency idempotency) {
        this.settings = settings;
        this.idempotency = idempotency;
    }

    /** {@code getSafetySettings} : 200 et les paramètres en vigueur, 404 {@code SAFETY_SETTINGS_NOT_SET} sinon. */
    @GetMapping("/api/v1/admin/safety/settings")
    @PreAuthorize(READ_ROLES)
    public SafetySettings getSafetySettings() {
        return settings.current();
    }

    /**
     * {@code updateSafetySettings} : 200 et les paramètres enregistrés (le délai et la liste, ensemble). Ordre des
     * contrôles : rôle (filtre puis {@code @PreAuthorize}), en-tête {@code Idempotency-Key} (UUID), corps (aucune
     * mémorisation pour une requête invalide), auteur du jeton, puis clé d'idempotence si elle est envoyée : réponse
     * mémorisée rejouée avec {@code Idempotent-Replayed: true}, {@code 409 IDEMPOTENCY_REQUEST_IN_PROGRESS} ou
     * {@code 422 IDEMPOTENCY_KEY_REUSED} ({@link SafetyIdempotency}). Sans clé, la saisie est traitée directement.
     */
    @PutMapping("/api/v1/admin/safety/settings")
    @PreAuthorize(ADMIN_ROLE)
    public ResponseEntity<?> updateSafetySettings(
            @RequestHeader(name = IDEMPOTENCY_KEY, required = false) UUID idempotencyKey,
            @RequestBody UpdateRequest request,
            HttpServletRequest http) {
        SafetyEscalationSettings requested = request.toSettings();
        if (idempotencyKey == null) {
            return ResponseEntity.ok(settings.replace(requested));
        }
        UUID caller = SafetyCaller.current().userId();
        return idempotency.execute(
                new SafetyIdempotency.Call(
                        caller,
                        idempotencyKey,
                        "updateSafetySettings",
                        SafetySettingsRules.fingerprint(requested),
                        HttpStatus.OK.value(),
                        http.getRequestURI()),
                () -> settings.replace(requested));
    }

    /**
     * Corps {@code SafetySettings}. Les valeurs sont lues comme des nœuds JSON : un champ absent reste {@code null} côté
     * Java, un {@code null} JSON explicite devient un nœud nul (refusé), et tout ce qui n'est pas un entier ou une liste
     * de textes est refusé sans conversion ({@link SafetySettingsRules}).
     */
    static final class UpdateRequest {

        private JsonNode acknowledgementTimeoutSeconds;
        private JsonNode escalationPhoneNumbers;

        @JsonSetter("acknowledgementTimeoutSeconds")
        void acknowledgementTimeoutSeconds(JsonNode value) {
            acknowledgementTimeoutSeconds = value;
        }

        @JsonSetter("escalationPhoneNumbers")
        void escalationPhoneNumbers(JsonNode value) {
            escalationPhoneNumbers = value;
        }

        SafetyEscalationSettings toSettings() {
            return SafetySettingsRules.settings(acknowledgementTimeoutSeconds, escalationPhoneNumbers);
        }

        /** Aucune valeur dans une trace. */
        @Override
        public String toString() {
            return "UpdateRequest";
        }
    }
}
