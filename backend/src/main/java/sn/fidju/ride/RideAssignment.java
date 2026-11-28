package sn.fidju.ride;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Transitions d'attribution d'une course demandées par le module {@code dispatch}
 * ({@code docs/conception/evenements-modules.md}, section 3.6) : la bascule en dispatch opérateur (L1-DSP-02) et
 * l'attribution au chauffeur qui accepte une proposition ({@link #assign}, L1-DSP-01, partie 4b).
 */
public interface RideAssignment {

    /**
     * Bascule la course de {@code RECHERCHE} à {@code DISPATCH_OPERATEUR}, action du système : course verrouillée
     * jusqu'à la fin de la transaction, transition écrite dans le journal des événements de course et publiée
     * ({@link RideStatusChanged}). Sans effet sur une course inconnue ou qui n'est plus en {@code RECHERCHE} (attribuée,
     * annulée, déjà chez l'opérateur) : un événement livré deux fois ne fait qu'une transition. Exige une transaction en
     * cours.
     *
     * @return vrai si la course a basculé
     */
    boolean handOverToOperator(UUID rideId);

    /**
     * Attribue la course au chauffeur qui accepte la proposition : {@code RECHERCHE} → {@code ACCEPTEE}, auteur le
     * chauffeur, sur son véhicule et son service ouvert ; course verrouillée, transition écrite dans le journal des
     * événements de course et publiée ({@link RideStatusChanged}). Exige une transaction en cours ; ne lève aucune
     * exception métier et n'écrit rien quand elle refuse.
     *
     * @param vehicleId véhicule de la proposition : le chauffeur doit encore être en service dessus
     * @param shiftId service de la proposition : le chauffeur doit encore être sur ce service
     * @param occurredAt heure du geste sur l'appareil, ou {@code null} ; information seulement (ADR 0015, point 6)
     */
    DriverAssignment assign(UUID rideId, UUID driverId, UUID vehicleId, UUID shiftId, Instant occurredAt);

    /** Issue de {@link #assign}. */
    enum AssignmentResult {
        /** Course attribuée. */
        ASSIGNED,
        /** Course inconnue ou plus en {@code RECHERCHE} (annulée, attribuée à la main, chez l'opérateur). */
        RIDE_NOT_SEARCHING,
        /** Chauffeur hors service, sur un autre service ou véhicule, véhicule indisponible, ou déjà en course. */
        DRIVER_NOT_AVAILABLE
    }

    /**
     * Résultat de {@link #assign}.
     *
     * @param ride vue {@code Ride} du contrat telle que {@code getRide} la sert à ce chauffeur, renseignée seulement
     *     quand la course est attribuée ; porte une position et un numéro de client : jamais dans un journal
     */
    record DriverAssignment(AssignmentResult result, JsonNode ride) {

        public DriverAssignment {
            Objects.requireNonNull(result, "result");
            if ((result == AssignmentResult.ASSIGNED) != (ride != null)) {
                throw new IllegalArgumentException("La vue de la course accompagne l'attribution, et elle seule.");
            }
        }

        public static DriverAssignment assigned(JsonNode ride) {
            return new DriverAssignment(AssignmentResult.ASSIGNED, ride);
        }

        public static DriverAssignment refused(AssignmentResult result) {
            return new DriverAssignment(result, null);
        }

        @Override
        public String toString() {
            return "DriverAssignment[result=" + result + ", vue masquée]";
        }
    }
}
