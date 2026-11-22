package sn.fidju.notification;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.servlet.http.HttpServletRequest;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * Routes des jetons push (tag {@code notification} du contrat, L1-NOT-01, partie 1) : {@code registerPushDevice} et
 * {@code unregisterPushDevice}. Le rôle reprend l'extension {@code x-roles} des opérations ; il est aussi vérifié par
 * le filtre de sécurité, avant toute lecture de la requête ({@code SecurityConfiguration}). Les erreurs de lecture de
 * la requête sont rendues par {@link PushDeviceProblemHandler}.
 */
@RestController
class PushDeviceController {

    static final String IDEMPOTENCY_KEY = "Idempotency-Key";

    /** {@code x-roles} des deux opérations : ni le back-office, ni {@code TABLET}. */
    static final String DEVICE_ROLES = "hasAnyRole('PASSENGER', 'DRIVER')";

    private final PushDeviceService devices;
    private final PushDeviceIdempotency idempotency;

    PushDeviceController(PushDeviceService devices, PushDeviceIdempotency idempotency) {
        this.devices = devices;
        this.idempotency = idempotency;
    }

    /**
     * {@code registerPushDevice} : 200 et l'installation enregistrée (schéma {@code PushDevice}, sans le jeton). Le corps
     * est contrôlé avant la clé d'idempotence (rien n'est mémorisé pour une requête invalide). Installation rattachée à un
     * autre compte et jeton différent de celui enregistré : {@code 409 PUSH_DEVICE_OWNED_BY_ANOTHER_ACCOUNT}, ligne
     * inchangée ; avec le même jeton (même appareil), l'installation est réattribuée.
     */
    @PutMapping("/api/v1/notifications/devices/{installationId}")
    @PreAuthorize(DEVICE_ROLES)
    public ResponseEntity<JsonNode> registerPushDevice(
            @PathVariable UUID installationId,
            @RequestHeader(name = IDEMPOTENCY_KEY) UUID idempotencyKey,
            @RequestBody PushDeviceRegistrationBody body,
            HttpServletRequest http) {
        PushDeviceCaller caller = PushDeviceCaller.current();
        PushDeviceOrder order = PushDeviceRules.order(installationId, body, caller);
        return idempotency.execute(
                new PushDeviceIdempotency.Call(
                        caller.userId(),
                        idempotencyKey,
                        "registerPushDevice",
                        PushDeviceRules.fingerprint(order),
                        HttpStatus.OK.value(),
                        http.getRequestURI()),
                () -> devices.register(caller, order));
    }

    /** {@code unregisterPushDevice} : 204, y compris si l'installation est absente ou rattachée à un autre compte. */
    @DeleteMapping("/api/v1/notifications/devices/{installationId}")
    @PreAuthorize(DEVICE_ROLES)
    public ResponseEntity<JsonNode> unregisterPushDevice(
            @PathVariable UUID installationId,
            @RequestHeader(name = IDEMPOTENCY_KEY) UUID idempotencyKey,
            HttpServletRequest http) {
        PushDeviceCaller caller = PushDeviceCaller.current();
        return idempotency.execute(
                new PushDeviceIdempotency.Call(
                        caller.userId(),
                        idempotencyKey,
                        "unregisterPushDevice",
                        PushDeviceRules.fingerprint(installationId),
                        HttpStatus.NO_CONTENT.value(),
                        http.getRequestURI()),
                () -> {
                    devices.unregister(caller, installationId);
                    return null;
                });
    }
}
