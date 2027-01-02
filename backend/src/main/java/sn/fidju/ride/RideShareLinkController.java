package sn.fidju.ride;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.servlet.http.HttpServletRequest;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import sn.fidju.shared.PhoneNumber;

/**
 * {@code createRideShareLink} (L1-RID-04) : {@code 201} et le lien, {@code x-roles: [PASSENGER]}, {@code
 * Idempotency-Key} obligatoire. Un rejeu rend la réponse mémorisée (même lien, même {@code smsSent}) sans second lien ni
 * second SMS. Après {@code expiresAt}, il ne rend plus le jeton ni l'{@code url} d'origine
 * ({@link RideShareLinkResponseErasure}).
 *
 * <p>Empreinte mémorisée avec la clé : la course et la forme <b>masquée</b> du numéro (indicatif et deux derniers
 * chiffres). Une empreinte du numéro complet le laisserait retrouver dans la base par essais successifs. Conséquence :
 * la même clé avec un autre numéro qui finit par les mêmes chiffres rejoue la réponse au lieu de {@code 422}.
 */
@RestController
class RideShareLinkController {

    private final RideShareLinkService links;
    private final RideIdempotency idempotency;

    private final RideShareLinkResponseErasure erasure;

    RideShareLinkController(
            RideShareLinkService links, RideIdempotency idempotency, RideShareLinkResponseErasure erasure) {
        this.links = links;
        this.idempotency = idempotency;
        this.erasure = erasure;
    }

    @PostMapping("/api/v1/rides/{rideId}/share-links")
    @PreAuthorize(RideController.PASSENGER_ROLE)
    public ResponseEntity<JsonNode> createRideShareLink(
            @PathVariable("rideId") UUID rideId,
            @RequestHeader(name = RideController.IDEMPOTENCY_KEY) UUID idempotencyKey,
            @RequestBody(required = false) RideShareLinkRequest request,
            HttpServletRequest http) {
        UUID passenger = RideCaller.requiredUserId();
        PhoneNumber recipient = recipient(request);
        return idempotency.execute(
                new RideIdempotency.Call(
                        passenger,
                        idempotencyKey,
                        RideShareLinkResponseErasure.OPERATION,
                        rideId + ";" + (recipient == null ? "-" : recipient.masked()),
                        HttpStatus.CREATED.value(),
                        http.getRequestURI(),
                        erasure::atReplay),
                () -> links.create(passenger, rideId, recipient));
    }

    private static PhoneNumber recipient(RideShareLinkRequest request) {
        if (request == null || request.recipientPhone() == null) {
            return null;
        }
        if (!PhoneNumber.isValid(request.recipientPhone())) {
            throw RideException.invalid(
                    "recipientPhone", "Le numéro doit être au format +221 suivi de 9 chiffres.");
        }
        return PhoneNumber.of(request.recipientPhone());
    }
}
