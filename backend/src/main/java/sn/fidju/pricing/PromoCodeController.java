package sn.fidju.pricing;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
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
 * Routes d'administration des codes promotionnels (tag {@code pricing} du contrat) : {@code listPromoCodes},
 * {@code createPromoCode}, {@code getPromoCode} et {@code updatePromoCode}, rôle {@code ADMIN} ({@code x-roles}), aussi
 * vérifié par le filtre de sécurité. Les erreurs sont rendues par {@link EstimateProblemHandler}.
 *
 * <p>Ordre des contrôles d'une écriture : rôle, en-tête {@code Idempotency-Key} (facultatif, UUID), corps (rien n'est
 * mémorisé pour un corps invalide), puis la clé si elle est envoyée ({@link EstimateIdempotency}).
 */
@RestController
@RequestMapping("/api/v1/admin/promo-codes")
@PreAuthorize("hasRole('ADMIN')")
class PromoCodeController {

    static final String IDEMPOTENCY_KEY = "Idempotency-Key";

    private final PromoCodeAdministration promoCodes;
    private final EstimateIdempotency idempotency;
    private final ObjectMapper mapper;

    PromoCodeController(PromoCodeAdministration promoCodes, EstimateIdempotency idempotency, ObjectMapper mapper) {
        this.promoCodes = promoCodes;
        this.idempotency = idempotency;
        this.mapper = mapper;
    }

    /** {@code listPromoCodes}. */
    @GetMapping
    public PromoCode.Page listPromoCodes(
            @RequestParam(name = "cursor", required = false) String cursor,
            @RequestParam(name = "limit", required = false) Integer limit,
            @RequestParam(name = "active", required = false) Boolean active,
            @RequestParam(name = "code", required = false) String code) {
        return promoCodes.list(active, code, cursor, limit);
    }

    /** {@code createPromoCode} : 201 et le code créé. */
    @PostMapping
    public ResponseEntity<?> createPromoCode(
            @RequestHeader(name = IDEMPOTENCY_KEY, required = false) UUID idempotencyKey,
            @RequestBody JsonNode body,
            HttpServletRequest http) {
        PromoCode.State draft = PromoCodeRules.draft(body);
        return execute(
                idempotencyKey,
                "createPromoCode",
                draft,
                HttpStatus.CREATED,
                http,
                () -> promoCodes.create(draft));
    }

    /** {@code getPromoCode}. */
    @GetMapping("/{promoCodeId}")
    public PromoCode getPromoCode(@PathVariable("promoCodeId") UUID promoCodeId) {
        return promoCodes.get(promoCodeId);
    }

    /** {@code updatePromoCode} : 200 et le code après la modification. */
    @PatchMapping("/{promoCodeId}")
    public ResponseEntity<?> updatePromoCode(
            @PathVariable("promoCodeId") UUID promoCodeId,
            @RequestHeader(name = IDEMPOTENCY_KEY, required = false) UUID idempotencyKey,
            @RequestBody JsonNode body,
            HttpServletRequest http) {
        Map<String, Object> changes = PromoCodeRules.changes(body);
        return execute(
                idempotencyKey,
                "updatePromoCode",
                new UpdateOf(promoCodeId, changes),
                HttpStatus.OK,
                http,
                () -> promoCodes.update(promoCodeId, changes));
    }

    private ResponseEntity<?> execute(
            UUID idempotencyKey,
            String operation,
            Object request,
            HttpStatus success,
            HttpServletRequest http,
            Supplier<PromoCode> action) {
        if (idempotencyKey == null) {
            return ResponseEntity.status(success).body(action.get());
        }
        // Forme canonique : valeurs contrôlées, dans l'ordre du schéma.
        String fingerprint = mapper.valueToTree(request).toString();
        return idempotency.execute(
                new EstimateIdempotency.Call(
                        PricingActor.requiredUserId(),
                        idempotencyKey,
                        operation,
                        fingerprint,
                        success.value(),
                        http.getRequestURI()),
                action);
    }

    /** Demande de modification, pour l'empreinte d'idempotence. */
    private record UpdateOf(UUID promoCodeId, Map<String, Object> changes) {}
}
