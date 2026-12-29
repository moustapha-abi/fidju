package sn.fidju.account;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Demande de suppression d'un compte passager enregistrée (L1-ACC-03 ;
 * {@code docs/conception/evenements-modules.md}, section 3.1). Publié dans la transaction de la demande. Ni numéro ni
 * nom. Les consommateurs sont idempotents par {@code deletionRequestId}.
 */
public record PassengerAccountDeactivated(UUID userId, UUID deletionRequestId, Instant occurredAt) {

    public PassengerAccountDeactivated {
        Objects.requireNonNull(userId, "userId");
        Objects.requireNonNull(deletionRequestId, "deletionRequestId");
        Objects.requireNonNull(occurredAt, "occurredAt");
    }
}
