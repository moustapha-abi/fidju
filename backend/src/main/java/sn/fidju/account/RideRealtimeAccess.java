package sn.fidju.account;

import java.util.UUID;

/**
 * Interface fournisseur (SPI) du module Comptes : ce que le contrôle d'accès STOMP ({@code SUBSCRIBE}) doit savoir
 * d'une course pour autoriser l'abonnement à une destination de course ({@code docs/api/websocket.md}, section 4,
 * {@code /topic/rides/{rideId}/driver-position}). Implémentée par le module {@code ride}, qui tient les courses : le
 * module Comptes ne peut pas l'appeler directement sans cycle.
 *
 * <p>Les deux lectures se font à chaque abonnement, sur la course en base, sans cache. Aucune ne révèle autre chose
 * qu'un oui ou un non : une course inconnue et une course d'autrui donnent la même réponse.
 */
public interface RideRealtimeAccess {

    /**
     * Vrai si la course existe (abonnement du personnel du back-office, qui voit toute course, à
     * {@code /topic/rides/{rideId}/driver-position} et à {@code /topic/rides/{rideId}/status}).
     */
    boolean rideExists(UUID rideId);

    /**
     * Vrai si {@code passengerId} est le passager de la course et si elle est {@code ACCEPTEE}, {@code SUR_PLACE} ou
     * {@code EN_COURSE}. Faux pour une course inconnue, d'un autre passager, ou dans un autre statut (avant
     * l'acceptation, ou terminée, payée, annulée).
     */
    boolean passengerMayFollowDriver(UUID passengerId, UUID rideId);

    /**
     * Vrai si {@code passengerId} est le passager de la course, quel que soit son statut (abonnement à
     * {@code /topic/rides/{rideId}/status}, {@code docs/api/websocket.md}, sections 3.4 et 4 : « sa course »). Faux pour
     * une course inconnue, d'un autre passager, ou sans compte passager (course hélée ou saisie par l'opérateur).
     */
    boolean passengerMayFollowStatus(UUID passengerId, UUID rideId);

    /**
     * Vrai si la course est attribuée à {@code driverId} sur le véhicule {@code vehicleId}, celui de la tablette
     * appelante de la session (abonnement à {@code /topic/rides/{rideId}/status}, {@code docs/api/websocket.md},
     * sections 3.4 et 4 : « course attribuée »), à tout statut : même règle que {@code getRide} pour le chauffeur. Faux
     * pour une course inconnue, non attribuée, d'un autre chauffeur ou d'un autre véhicule, et sans véhicule appelant
     * ({@code vehicleId} nul : tablette libre).
     */
    boolean driverMayFollowStatus(UUID driverId, UUID vehicleId, UUID rideId);
}
