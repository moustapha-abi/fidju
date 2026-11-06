package sn.fidju.driver;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Corps de réponse des routes des remises de caisse, à la forme des schémas du contrat. */
final class CashHandoverViews {

    private CashHandoverViews() {}

    /** Schéma {@code Actor} : valideur d'une remise ({@code displayName} n'est pas renseigné). */
    record Actor(UUID userId, String role) {}

    /**
     * Schéma {@code CashHandover}. Le commentaire du gestionnaire peut contenir des données personnelles :
     * {@link #toString()} ne le montre pas.
     */
    record CashHandover(
            UUID id,
            UUID shiftId,
            UUID driverId,
            CashHandoverStatus status,
            int cashRideCount,
            long expectedAmountXof,
            long declaredAmountXof,
            Long receivedAmountXof,
            Long discrepancyXof,
            String comment,
            Actor validatedBy,
            Instant validatedAt,
            Instant createdAt) {

        static CashHandover of(CashHandoverEntity handover) {
            Actor validator = handover.validatedByRole() == null
                    ? null
                    : new Actor(handover.validatedByUserId(), handover.validatedByRole());
            return new CashHandover(
                    handover.getId(),
                    handover.shiftId(),
                    handover.driverId(),
                    handover.status(),
                    handover.cashRideCount(),
                    handover.expectedAmountXof(),
                    handover.declaredAmountXof(),
                    handover.receivedAmountXof(),
                    handover.discrepancyXof(),
                    handover.comment(),
                    validator,
                    handover.validatedAt(),
                    handover.createdAt());
        }

        @Override
        public String toString() {
            return "CashHandover[id=" + id + ", shiftId=" + shiftId + ", status=" + status + ", commentaire masqué]";
        }
    }

    /** Schéma {@code CashHandoverPage}. */
    record CashHandoverPage(List<CashHandover> items, String nextCursor) {

        CashHandoverPage {
            items = List.copyOf(items);
        }

        static CashHandoverPage empty() {
            return new CashHandoverPage(List.of(), null);
        }
    }
}
