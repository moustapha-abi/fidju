package sn.fidju.ride;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Lecture des courses par les autres modules ({@code docs/conception/evenements-modules.md}, section 3.6 :
 * {@code RideQueries}). Pour l'instant, les courses {@code TERMINEE} sans paiement réussi, dont le module
 * {@code payment} a besoin pour la liste « Courses non payées » ({@code listUnpaidRides}, L1-PAY-02, ADR 0009), rendues
 * dans la vue {@code Ride} du back-office pour tous les rôles de la route. Les
 * autres lectures prévues (état d'une course, course active, données du reçu, contact du client) viendront avec les
 * stories qui les utilisent.
 */
public interface RideQueries {

    /** Modes de paiement prévus ({@code PaymentMethod} du contrat), valeurs de {@link UnpaidRideCriteria}. */
    Set<String> PAYMENT_METHODS = Set.of("CASH", "WAVE", "ORANGE_MONEY");

    /**
     * Courses {@code TERMINEE} sans paiement réussi (même définition que {@code ShiftSummary.unpaidRideCount},
     * {@link sn.fidju.driver.ShiftRideStatistics}), qui répondent aux critères, triées par heure de fin de course
     * croissante puis par identifiant croissant, strictement après {@code after} s'il est donné. Une course
     * {@code PAYEE} n'y figure jamais. Lu dans la transaction de l'appelant s'il y en a une.
     *
     * @param after position de la dernière course déjà lue, ou {@code null} pour commencer au début
     * @param limit nombre maximal de courses lues, au moins 1
     */
    List<UnpaidRide> findUnpaidRides(UnpaidRideCriteria criteria, UnpaidRidePosition after, int limit);

    /**
     * Critères, chacun facultatif. {@code from} inclus et {@code to} exclu portent sur l'heure de fin de course (UTC),
     * clé du tri de la liste.
     *
     * @param paymentMethod mode de paiement prévu à la commande, l'une des valeurs de {@link #PAYMENT_METHODS}
     */
    record UnpaidRideCriteria(UUID driverId, UUID shiftId, String paymentMethod, Instant from, Instant to) {

        public UnpaidRideCriteria {
            if (paymentMethod != null && !PAYMENT_METHODS.contains(paymentMethod)) {
                throw new IllegalArgumentException("Mode de paiement inconnu.");
            }
        }

        /** Aucun critère. */
        public static UnpaidRideCriteria none() {
            return new UnpaidRideCriteria(null, null, null, null, null);
        }
    }

    /** Position d'une course dans la liste : heure de fin de course et identifiant. */
    record UnpaidRidePosition(Instant endedAt, UUID rideId) {

        public UnpaidRidePosition {
            Objects.requireNonNull(endedAt, "endedAt");
            Objects.requireNonNull(rideId, "rideId");
        }
    }

    /**
     * Course non payée.
     *
     * @param paymentMethod mode de paiement prévu ({@code Ride.paymentMethod})
     * @param shiftId service de la course ({@code Ride.shiftId})
     * @param endedAt heure de fin de course ({@code Ride.completedAt}), clé du tri ; l'heure de création si la course
     *     n'a pas d'événement vers {@code TERMINEE} dans son journal (cas qui ne se produit pas : chaque transition est
     *     journalisée)
     * @param mobilePaymentDeadlineAt échéance du paiement mobile ({@code Ride.mobilePaymentDeadlineAt}), toujours
     *     {@code null} tant qu'elle n'est pas fixée à la fin de course (L1-PAY-02, paramètre
     *     {@code mobilePaymentTimeoutSeconds} non fixé, ADR 0009)
     * @param ride vue {@code Ride} du contrat, la même pour tous les rôles de {@code listUnpaidRides} : celle que
     *     {@code getRide} sert au back-office ({@code OPERATOR}, {@code FLEET_MANAGER}, {@code SUPPORT}), numéro du
     *     client compris, y compris pour {@code ADMIN} (décision du product owner titulaire du 12 novembre 2026)
     */
    record UnpaidRide(
            UUID rideId,
            String paymentMethod,
            UUID shiftId,
            Instant endedAt,
            Instant mobilePaymentDeadlineAt,
            JsonNode ride) {

        public UnpaidRide {
            Objects.requireNonNull(rideId, "rideId");
            Objects.requireNonNull(paymentMethod, "paymentMethod");
            Objects.requireNonNull(endedAt, "endedAt");
            Objects.requireNonNull(ride, "ride");
        }

        /** Position de cette course dans la liste. */
        public UnpaidRidePosition position() {
            return new UnpaidRidePosition(endedAt, rideId);
        }

        @Override
        public String toString() {
            return "UnpaidRide[rideId=" + rideId + ", paymentMethod=" + paymentMethod + ", shiftId=" + shiftId
                    + ", endedAt=" + endedAt + ", vue masquée]";
        }
    }
}
