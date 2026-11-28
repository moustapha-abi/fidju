package sn.fidju.payment;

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
 * Routes des paramètres de paiement (tag {@code payment} du contrat, L1-PAY-02) : {@code getPaymentSettings} et
 * {@code updatePaymentSettings}. Les rôles reprennent l'extension {@code x-roles} de chaque opération ; ils sont aussi
 * vérifiés par le filtre de sécurité, avant toute lecture de la requête. Les erreurs sont rendues par
 * {@link PaymentProblemHandler}.
 *
 * <p>L'en-tête {@code Idempotency-Key} est facultatif sur {@code updatePaymentSettings}. Envoyé, il est mémorisé avec la
 * réponse par {@link PaymentIdempotency} : un renvoi de la même requête reçoit la réponse mémorisée
 * ({@code Idempotent-Replayed: true}), même après une autre saisie ; une autre requête avec la même clé est refusée
 * ({@code 422 IDEMPOTENCY_KEY_REUSED}). Absent, rien n'est mémorisé : des valeurs identiques à celles en vigueur ne
 * changent rien ({@link PaymentSettingsAdministration}).
 */
@RestController
class PaymentSettingsController {

    static final String IDEMPOTENCY_KEY = "Idempotency-Key";

    /** {@code x-roles} de {@code getPaymentSettings}. */
    static final String READ_ROLES = "hasAnyRole('OPERATOR', 'FLEET_MANAGER', 'SUPPORT', 'ADMIN')";

    /** {@code x-roles} de {@code updatePaymentSettings}. */
    static final String ADMIN_ROLE = "hasRole('ADMIN')";

    private final PaymentSettingsAdministration settings;
    private final PaymentIdempotency idempotency;

    PaymentSettingsController(PaymentSettingsAdministration settings, PaymentIdempotency idempotency) {
        this.settings = settings;
        this.idempotency = idempotency;
    }

    /** {@code getPaymentSettings} : toujours 200 ; délai {@code null} tant qu'aucune saisie n'a réussi. */
    @GetMapping("/api/v1/admin/payment/settings")
    @PreAuthorize(READ_ROLES)
    public PaymentSettings getPaymentSettings() {
        return settings.current();
    }

    /**
     * {@code updatePaymentSettings} : 200 et les paramètres en vigueur après l'enregistrement. Ordre des contrôles :
     * rôle (filtre puis {@code @PreAuthorize}), en-tête {@code Idempotency-Key} (UUID), corps (aucun enregistrement ni
     * mémorisation pour une requête invalide), auteur du jeton, puis clé d'idempotence si elle est envoyée.
     */
    @PutMapping("/api/v1/admin/payment/settings")
    @PreAuthorize(ADMIN_ROLE)
    public ResponseEntity<?> updatePaymentSettings(
            @RequestHeader(name = IDEMPOTENCY_KEY, required = false) UUID idempotencyKey,
            @RequestBody UpdateRequest request,
            HttpServletRequest http) {
        PaymentSettingsChange requested = request.toChange();
        if (idempotencyKey == null) {
            return ResponseEntity.ok(settings.replace(requested));
        }
        UUID caller = PaymentCaller.requiredUserId();
        return idempotency.execute(
                new PaymentIdempotency.Call(
                        caller,
                        idempotencyKey,
                        "updatePaymentSettings",
                        requested.fingerprint(),
                        HttpStatus.OK.value(),
                        http.getRequestURI()),
                () -> settings.replace(requested));
    }

    /**
     * Corps {@code PaymentSettingsUpdate}. Les valeurs sont lues comme des nœuds JSON : un champ absent reste
     * {@code null} côté Java, un {@code null} JSON explicite devient un nœud nul (refusé), et tout ce qui n'est pas un
     * entier JSON est refusé sans conversion ni arrondi ({@link PaymentSettingsRules}).
     */
    static final class UpdateRequest {

        private JsonNode mobilePaymentTimeoutSeconds;
        private JsonNode unpaidRideListingDays;

        @JsonSetter("mobilePaymentTimeoutSeconds")
        void mobilePaymentTimeoutSeconds(JsonNode value) {
            mobilePaymentTimeoutSeconds = value;
        }

        @JsonSetter("unpaidRideListingDays")
        void unpaidRideListingDays(JsonNode value) {
            unpaidRideListingDays = value;
        }

        PaymentSettingsChange toChange() {
            return PaymentSettingsRules.change(mobilePaymentTimeoutSeconds, unpaidRideListingDays);
        }
    }
}
