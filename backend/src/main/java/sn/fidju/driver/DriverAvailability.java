package sn.fidju.driver;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Disponibilité des chauffeurs pour l'attribution des courses ({@code docs/conception/evenements-modules.md}, section
 * 3.3 ; dossier de conception, section 6 : « Seuls les chauffeurs en service sur un véhicule actif sont proposés »).
 *
 * <p>Un chauffeur est disponible ({@code AVAILABLE}) quand il a un service ouvert, que le véhicule de ce service est
 * {@code ACTIVE} et qu'il n'a aucune course active ({@code ACCEPTEE}, {@code SUR_PLACE} ou {@code EN_COURSE}, lue par la
 * SPI {@link DriverRideActivity}). La note du chauffeur n'entre jamais dans cette règle (ADR 0033).
 *
 * <p>La disponibilité n'est pas enregistrée : elle se déduit à chaque lecture du service ouvert, du statut du véhicule
 * et des courses, si bien qu'aucune transition de course n'a à la tenir à jour.
 *
 * <p>Utilisé aujourd'hui par l'attribution manuelle ({@link #lockIfAvailable}). {@link #availableDrivers} servira à
 * l'attribution automatique (L1-DSP-01) : en attendant, la bascule en dispatch opérateur ne lit pas la disponibilité
 * (décision du product owner du 1er novembre 2026).
 */
public interface DriverAvailability {

    /** Chauffeurs disponibles à l'instant de la lecture, dans la transaction de l'appelant s'il y en a une. */
    List<AvailableDriver> availableDrivers();

    /**
     * Le chauffeur s'il est disponible, son service ouvert verrouillé jusqu'à la fin de la transaction en cours
     * ({@code SELECT ... FOR UPDATE}, même verrou que la fermeture du service et que la création d'une course hélée) :
     * deux attributions concurrentes du même chauffeur passent l'une après l'autre, et la seconde voit la course active
     * écrite par la première. Exige une transaction en cours.
     *
     * @return le chauffeur, son véhicule et son service ; vide s'il n'a pas de service ouvert, si son véhicule n'est pas
     *     {@code ACTIVE} ou s'il a une course active
     */
    Optional<AvailableDriver> lockIfAvailable(UUID driverId);

    /**
     * Service ouvert de chacun des véhicules donnés, avec la course active de son chauffeur (lue par la SPI
     * {@link DriverRideActivity}), pour la vue « Flotte en direct » ({@code listLatestVehiclePositions} et
     * {@code getLatestVehiclePosition}, module {@code tracking}). Lecture sans verrou, dans la transaction de l'appelant
     * s'il y en a une.
     *
     * @return les services ouverts, par véhicule ; un véhicule absent de la table n'a pas de service ouvert (hors
     *     service, {@code OFF_DUTY})
     */
    Map<UUID, VehicleDuty> dutyOfVehicles(Collection<UUID> vehicleIds);
}
