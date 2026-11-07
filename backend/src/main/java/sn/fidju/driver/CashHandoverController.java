package sn.fidju.driver;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.servlet.http.HttpServletRequest;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import sn.fidju.driver.CashHandoverService.CashHandoverFilter;
import sn.fidju.driver.CashHandoverViews.CashHandover;
import sn.fidju.driver.CashHandoverViews.CashHandoverPage;
import sn.fidju.driver.CashHandoverViews.CashHandoverPaymentPage;
import sn.fidju.shared.CallingTablet;

/**
 * Routes des remises de caisse (tag {@code driver} du contrat, L1-DRV-02) : {@code listCashHandovers},
 * {@code getCashHandover}, {@code listCashHandoverPayments} et {@code validateCashHandover}. Les rôles reprennent
 * l'extension {@code x-roles} de chaque opération. Les erreurs de lecture de la requête et les refus sans clé d'idempotence sont rendus par
 * {@link DriverProblemHandler}.
 *
 * <p>Périmètre du lecteur ({@link CashHandoverReader}) : le chauffeur ne voit que ses propres remises (ADR 0012,
 * conséquences), et seulement celles des services sur le véhicule de la tablette appelante (règle « Tablette
 * appelante ») ; une remise hors périmètre est traitée comme inconnue ({@code 404 RESOURCE_NOT_FOUND}).
 *
 * <p>Encaissements d'une remise ({@code listCashHandoverPayments}) : rôles {@code FLEET_MANAGER} et {@code ADMIN}
 * ({@code DRIVER} reçoit {@code 403}, comme l'opérateur et le support au filtre de sécurité) ; remise inconnue,
 * {@code 404 RESOURCE_NOT_FOUND}. Chaque réponse {@code 200} laisse une ligne de trace d'accès (appelant, remise,
 * heure ; contrat 3.5.1), écrite par {@link CashHandoverService#listPayments} dans la transaction de la lecture ; un échec
 * d'écriture fait échouer la lecture en erreur serveur, sans encaissement rendu.
 *
 * <p>Validation : rôle {@code FLEET_MANAGER} seul ({@code ADMIN} et {@code DRIVER} reçoivent {@code 403}).
 * {@code Idempotency-Key} est facultatif (paramètre {@code IdempotencyKeyOptional} du contrat) : présent, la réponse
 * (succès ou refus métier) est mémorisée par {@link ShiftIdempotency}, et un renvoi de la même requête reçoit la même
 * réponse sans rien écrire de plus ; pas un UUID, {@code 400 VALIDATION_ERROR}. Le corps est contrôlé avant la clé : un
 * corps invalide reçoit {@code 400 VALIDATION_ERROR} sans rien mémoriser.
 */
@RestController
class CashHandoverController {

    /** {@code x-roles} de {@code listCashHandovers} et de {@code getCashHandover}. */
    static final String READ_ROLES = "hasAnyRole('DRIVER', 'FLEET_MANAGER', 'ADMIN')";

    /** {@code x-roles} de {@code listCashHandoverPayments}. */
    static final String PAYMENTS_ROLES = "hasAnyRole('FLEET_MANAGER', 'ADMIN')";

    /** {@code x-roles} de {@code validateCashHandover}. */
    static final String VALIDATE_ROLE = "hasRole('FLEET_MANAGER')";

    private final CashHandoverService handovers;
    private final ShiftIdempotency idempotency;

    CashHandoverController(CashHandoverService handovers, ShiftIdempotency idempotency) {
        this.handovers = handovers;
        this.idempotency = idempotency;
    }

    /** {@code listCashHandovers} : date de création décroissante (schéma {@code CashHandoverPage}). */
    @GetMapping("/api/v1/cash-handovers")
    @PreAuthorize(READ_ROLES)
    public CashHandoverPage listCashHandovers(
            @RequestParam(name = "cursor", required = false) String cursor,
            @RequestParam(name = "limit", required = false) Integer limit,
            @RequestParam(name = "status", required = false) CashHandoverStatus status,
            @RequestParam(name = "driverId", required = false) UUID driverId) {
        return handovers.list(reader(), new CashHandoverFilter(status, driverId), cursor, limit);
    }

    /** {@code getCashHandover} : la remise (schéma {@code CashHandover}), ou {@code 404} hors périmètre. */
    @GetMapping("/api/v1/cash-handovers/{cashHandoverId}")
    @PreAuthorize(READ_ROLES)
    public CashHandover getCashHandover(@PathVariable("cashHandoverId") UUID cashHandoverId) {
        return handovers.find(cashHandoverId, reader())
                .orElseThrow(() -> new DriverException(DriverErrorCode.RESOURCE_NOT_FOUND, "Remise de caisse inconnue."));
    }

    /**
     * {@code listCashHandoverPayments} : encaissements en espèces de la remise par heure d'encaissement croissante
     * (schéma {@code CashHandoverPaymentPage}), ou {@code 404} si la remise est inconnue.
     */
    @GetMapping("/api/v1/cash-handovers/{cashHandoverId}/cash-payments")
    @PreAuthorize(PAYMENTS_ROLES)
    public CashHandoverPaymentPage listCashHandoverPayments(
            @PathVariable("cashHandoverId") UUID cashHandoverId,
            @RequestParam(name = "cursor", required = false) String cursor,
            @RequestParam(name = "limit", required = false) Integer limit) {
        return handovers.listPayments(cashHandoverId, DriverActor.requiredUserId(), cursor, limit);
    }

    /**
     * {@code validateCashHandover} : 200 et la remise validée (schéma {@code CashHandover}). L'empreinte mémorisée avec
     * la clé comprend la remise, le montant remis et le commentaire.
     */
    @PostMapping("/api/v1/cash-handovers/{cashHandoverId}/validate")
    @PreAuthorize(VALIDATE_ROLE)
    public ResponseEntity<?> validateCashHandover(
            @PathVariable("cashHandoverId") UUID cashHandoverId,
            @RequestHeader(name = ShiftController.IDEMPOTENCY_KEY, required = false) UUID idempotencyKey,
            @RequestBody ValidationRequest request,
            HttpServletRequest http) {
        UUID validatorId = DriverActor.requiredUserId();
        CashHandoverRules.Validation validation = CashHandoverRules.validation(
                request.receivedAmountXof(), request.comment());
        if (idempotencyKey == null) {
            return ResponseEntity.ok(handovers.validate(cashHandoverId, validation, validatorId));
        }
        String fingerprint = "cashHandoverId=" + cashHandoverId
                + "|receivedAmountXof=" + validation.receivedAmountXof()
                + "|comment=" + CashHandoverRules.sized(validation.comment());
        return idempotency.execute(
                new ShiftIdempotency.Call(
                        validatorId,
                        idempotencyKey,
                        "validateCashHandover",
                        fingerprint,
                        HttpStatus.OK.value(),
                        http.getRequestURI()),
                () -> handovers.validate(cashHandoverId, validation, validatorId));
    }

    /**
     * Corps {@code CashHandoverValidation} tel que reçu, avant contrôle par {@link CashHandoverRules#validation}. Le
     * montant est lu comme un nœud JSON pour être contrôlé tel qu'il est écrit : un entier JSON seulement, jamais un texte
     * converti ni un décimal arrondi. Le commentaire est un texte libre : {@link #toString()} ne le montre pas.
     */
    record ValidationRequest(JsonNode receivedAmountXof, String comment) {

        @Override
        public String toString() {
            return "ValidationRequest[receivedAmountXof=" + receivedAmountXof + ", commentaire masqué]";
        }
    }

    /**
     * Lecteur de la requête en cours. Pour un chauffeur, le véhicule vient de la tablette appelante posée par la sécurité
     * du cœur, jamais d'une donnée de la requête ; sans tablette résolue, aucune remise n'est visible.
     */
    private static CashHandoverReader reader() {
        UUID userId = DriverActor.requiredUserId();
        UUID callingVehicle = CallingTablet.current().map(CallingTablet::vehicleId).orElse(null);
        return CashHandoverReader.of(userId, DriverActor.currentAuthorities(), callingVehicle);
    }
}
