package sn.fidju.account;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Corps de réponse des routes de suppression du compte, à la forme des schémas du contrat. */
final class AccountDeletionViews {

    private AccountDeletionViews() {}

    /** Schéma {@code AccountDeletionTerms} : les deux champs sont toujours présents, {@code null} non réglés. */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    record Terms(Integer processingDelayDays, Integer accountingRecordsRetentionMonths) {}

    /** Schéma {@code AccountDeletionAcknowledgement}. */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    record Acknowledgement(UUID deletionRequestId, String status, Instant requestedAt, Instant erasureDueAt) {}

    /**
     * Schéma {@code Actor}. {@code displayName} est toujours {@code null} : le suivi ne rend aucun nom.
     */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    record Actor(UUID userId, String role, String displayName) {}

    /** Schéma {@code PassengerAccountLookupResult} : ni numéro, ni nom, ni langue, ni course. */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    record LookupResult(
            UUID userId,
            Instant createdAt,
            boolean enabled,
            String deletionBlocker,
            UUID activeDeletionRequestId) {}

    /** Schéma {@code AccountDeletionFailure}. */
    record Failure(String step, Instant failedAt, int attempts) {}

    /** Schéma {@code AccountDeletionRequest} : tous les champs sont toujours présents. */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    record Request(
            UUID id,
            UUID userId,
            String channel,
            String status,
            String requestReference,
            Actor requestedBy,
            Instant requestedAt,
            Instant receivedAt,
            Instant deactivatedAt,
            Instant erasureDueAt,
            Instant erasedAt,
            Instant responseDueAt,
            boolean overdue,
            Failure failure,
            String phoneNumberMasked) {}

    /** Schéma {@code AccountDeletionRequestPage} : {@code nextCursor} vaut {@code null} sur la dernière page. */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    record RequestPage(List<Request> items, String nextCursor) {}
}
