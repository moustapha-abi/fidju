package sn.fidju.account;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Compte passager effacé à l'échéance (L1-ACC-03). Publié dans la transaction de l'effacement, une fois par demande. Ni
 * numéro ni nom. Les consommateurs sont idempotents par {@code deletionRequestId}. Il n'informe que : un effacement dont
 * le résultat conditionne l'état de la demande passe par {@link PassengerDataEraser}.
 */
public record PassengerAccountErased(UUID userId, UUID deletionRequestId, Instant occurredAt) {

    public PassengerAccountErased {
        Objects.requireNonNull(userId, "userId");
        Objects.requireNonNull(deletionRequestId, "deletionRequestId");
        Objects.requireNonNull(occurredAt, "occurredAt");
    }
}
