package sn.fidju.ride;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import sn.fidju.account.Role;

/**
 * Événement publié à chaque transition de statut d'une course, création comprise, selon
 * {@code docs/conception/evenements-modules.md}, section 3.6. Il reprend la ligne du journal des événements de course.
 * Consommateurs prévus : {@code dispatch}, {@code notification} et {@code payment}, qui n'existent pas encore.
 *
 * <p>Aucune donnée personnelle ni position : identifiants, statuts et heure seulement (règles 5 et 6 du document). Un
 * consommateur relit ce qu'il lui faut par l'API publique du module.
 *
 * @param version rang de l'événement dans la course ({@code RideEvent.sequence}, {@code Ride.version})
 * @param revision révision de la course après la transition ({@code Ride.revision})
 * @param fromStatus statut de départ, {@code null} pour la création
 * @param actor auteur de la transition, {@code null} pour une action du système
 * @param passengerId passager, {@code null} pour une course sans compte passager (course hélée, course saisie par
 *     l'opérateur)
 * @param occurredAt heure de l'action : heure de l'appareil si l'action a été mise en file, sinon heure
 *     d'enregistrement par le serveur (UTC). Information seulement : l'horloge de l'appareil n'est pas une référence et
 *     peut être dans le futur ou avant le début du service. Aucun consommateur ne calcule de délai ni ne prend de
 *     décision sur ce champ ; seule l'heure de réception par le serveur fait foi (ADR 0015, point 6)
 */
public record RideStatusChanged(
        UUID rideId,
        long version,
        long revision,
        RideOrigin origin,
        RideStatus fromStatus,
        RideStatus toStatus,
        Actor actor,
        UUID passengerId,
        UUID driverId,
        UUID vehicleId,
        UUID shiftId,
        Instant occurredAt) {

    public RideStatusChanged {
        Objects.requireNonNull(rideId, "rideId");
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(toStatus, "toStatus");
        Objects.requireNonNull(occurredAt, "occurredAt");
    }

    /** Auteur d'une transition : compte et rôle du contrat. */
    public record Actor(UUID userId, Role role) {

        public Actor {
            Objects.requireNonNull(userId, "userId");
            Objects.requireNonNull(role, "role");
        }

        /**
         * Vrai si l'auteur agit avec le rôle {@code OPERATOR}, pour les modules qui ne dépendent pas du module Comptes.
         * Nom volontairement sans préfixe {@code is}/{@code get} : jamais écrit dans l'événement sérialisé du registre
         * de publications.
         */
        public boolean byOperator() {
            return role == Role.OPERATOR;
        }
    }
}
