package sn.fidju.driver;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import sn.fidju.driver.ShiftCollections.CashPaymentLine;
import sn.fidju.driver.ShiftViews.VehicleSummary;

/** Corps de réponse des routes des remises de caisse, à la forme des schémas du contrat. */
final class CashHandoverViews {

    private CashHandoverViews() {}

    /** Schéma {@code Actor} : valideur d'une remise ({@code displayName} n'est pas renseigné). */
    record Actor(UUID userId, String role) {}

    /**
     * Schéma {@code CashHandover}. Le commentaire du gestionnaire peut contenir des données personnelles :
     * {@link #toString()} ne le montre pas. {@code vehicle} (depuis la version 3.4.0 du contrat) : véhicule du service de
     * la remise, toujours présent.
     */
    record CashHandover(
            UUID id,
            UUID shiftId,
            UUID driverId,
            VehicleSummary vehicle,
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

        /**
         * @param vehicle véhicule du service de la remise ({@code Shift.vehicle})
         */
        static CashHandover of(CashHandoverEntity handover, VehicleSummary vehicle) {
            Actor validator = handover.validatedByRole() == null
                    ? null
                    : new Actor(handover.validatedByUserId(), handover.validatedByRole());
            return new CashHandover(
                    handover.getId(),
                    handover.shiftId(),
                    handover.driverId(),
                    vehicle,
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

    /**
     * Schéma {@code CashHandoverPayment} : encaissement en espèces compté dans une remise ({@code listCashHandoverPayments},
     * réservée à {@code FLEET_MANAGER} et {@code ADMIN}). Aucune donnée du passager : la course n'est désignée que par son
     * identifiant. Le motif d'écart est un texte libre saisi par le chauffeur : {@link #toString()} ne le montre pas.
     */
    record CashHandoverPayment(
            UUID paymentId,
            UUID rideId,
            Instant collectedAt,
            long amountDueXof,
            long amountXof,
            long discrepancyXof,
            String discrepancyReason) {

        static CashHandoverPayment of(CashPaymentLine line) {
            return new CashHandoverPayment(
                    line.paymentId(),
                    line.rideId(),
                    line.collectedAt(),
                    line.amountDueXof(),
                    line.amountXof(),
                    line.discrepancyXof(),
                    line.discrepancyReason());
        }

        @Override
        public String toString() {
            return "CashHandoverPayment[paymentId=" + paymentId + ", rideId=" + rideId + ", motif masqué]";
        }
    }

    /** Schéma {@code CashHandoverPaymentPage}. */
    record CashHandoverPaymentPage(List<CashHandoverPayment> items, String nextCursor) {

        CashHandoverPaymentPage {
            items = List.copyOf(items);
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
