package sn.fidju.payment;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Corps de réponse et filtres de {@code listUnpaidRides}, à la forme des schémas du contrat. */
final class UnpaidRideViews {

    private UnpaidRideViews() {}

    /**
     * Filtres de {@code listUnpaidRides} ; chacun est facultatif. {@code from} inclus, {@code to} exclu, sur l'heure de
     * fin de course (UTC), clé du tri.
     *
     * @param overdue {@code true} : seulement les courses en retard ; {@code false} : seulement celles dans le délai
     * @param paymentMethod mode de paiement prévu à la commande
     */
    record UnpaidRideFilter(
            Boolean overdue, UUID driverId, UUID shiftId, PaymentMethod paymentMethod, Instant from, Instant to) {}

    /**
     * Schéma {@code UnpaidRide}. {@code ride} est la vue {@code Ride} rendue par le module Courses
     * ({@link sn.fidju.ride.RideQueries}) ; {@code lastPayment} est écrit à {@code null} sans tentative de paiement, et
     * son motif d'écart suit {@link PaymentView#of(StoredPayment, PaymentReader)}.
     */
    record UnpaidRideView(
            JsonNode ride, @JsonInclude(JsonInclude.Include.ALWAYS) PaymentView lastPayment, boolean overdue) {

        @Override
        public String toString() {
            return "UnpaidRide[ride masquée, lastPayment=" + lastPayment + ", overdue=" + overdue + "]";
        }
    }

    /** Schéma {@code UnpaidRidePage} : {@code nextCursor} nul sur la dernière page. */
    record UnpaidRidePage(List<UnpaidRideView> items, @JsonInclude(JsonInclude.Include.ALWAYS) String nextCursor) {

        UnpaidRidePage {
            items = List.copyOf(items);
        }
    }
}
