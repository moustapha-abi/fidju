package sn.fidju.account;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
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
}
