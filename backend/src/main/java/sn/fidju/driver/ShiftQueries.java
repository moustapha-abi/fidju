package sn.fidju.driver;

import java.util.Optional;
import java.util.UUID;

/**
 * Lecture des services par les autres modules ({@code docs/conception/evenements-modules.md}, section 3.3). Pour
 * l'instant, seul le service ouvert d'un chauffeur, dont le module {@code ride} a besoin pour créer une course hélée
 * (L1-RID-03). Les autres lectures prévues viendront avec les stories qui les utilisent.
 */
public interface ShiftQueries {

    /**
     * Service ouvert du chauffeur, verrouillé jusqu'à la fin de la transaction en cours ({@code SELECT ... FOR UPDATE},
     * même verrou que la fermeture du service) : une fermeture concurrente attend la fin de l'appelant, et l'appelant
     * qui attend une fermeture ne trouve plus le service. Exige une transaction en cours.
     *
     * @return le service ouvert, ou vide si le chauffeur n'en a pas
     */
    Optional<OpenShift> lockOpenShiftOfDriver(UUID driverId);
}
