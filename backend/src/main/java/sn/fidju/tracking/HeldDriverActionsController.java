package sn.fidju.tracking;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.servlet.http.HttpServletRequest;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import sn.fidju.shared.CallingTablet;

/**
 * {@code reportHeldDriverActions} : rôle {@code TABLET} seul (ADR 0092). Le téléphone est celui du jeton
 * ({@link CallingTablet}), jamais une donnée du corps ; il peut n'être associé à aucun véhicule. La forme du corps est
 * contrôlée avant la clé d'idempotence, obligatoire. Erreurs rendues par {@link PositionProblemHandler}.
 */
@RestController
class HeldDriverActionsController {

    /** {@code x-roles} de l'opération. */
    static final String ROLES = "hasRole('TABLET')";

    private final HeldDriverActionsService heldActions;
    private final PositionIdempotency idempotency;

    HeldDriverActionsController(HeldDriverActionsService heldActions, PositionIdempotency idempotency) {
        this.heldActions = heldActions;
        this.idempotency = idempotency;
    }

    @PutMapping("/api/v1/tracking/held-driver-actions")
    @PreAuthorize(ROLES)
    public ResponseEntity<JsonNode> reportHeldDriverActions(
            @RequestHeader(name = PositionController.IDEMPOTENCY_KEY) UUID idempotencyKey,
            @RequestBody HeldDriverActionsReport.Request request,
            HttpServletRequest http) {
        UUID callerId = TrackingActor.requiredUserId();
        CallingTablet tablet = CallingTablet.required();
        HeldDriverActionsReport report = request.validated();
        return idempotency.execute(
                new PositionIdempotency.Call(
                        callerId,
                        idempotencyKey,
                        "reportHeldDriverActions",
                        // Le téléphone entre dans l'empreinte (contrat, « Tablette appelante et idempotence »).
                        "tablet=" + tablet.tabletId() + "\n" + report.fingerprint(),
                        HttpStatus.NO_CONTENT.value(),
                        http.getRequestURI()),
                () -> {
                    heldActions.report(tablet, report);
                    return null;
                });
    }
}
