package sn.fidju.driver;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Lecture des services par les autres modules ({@code docs/conception/evenements-modules.md}, section 3.3). Pour
 * l'instant, le service désigné par son identifiant, dont le module {@code tracking} a besoin pour rattacher les
 * positions envoyées par le chauffeur (L1-TRK-01), et le service ouvert d'un chauffeur, dont le module {@code ride} a
 * besoin pour créer une course hélée (L1-RID-03), et les services ouverts, dont le module {@code tracking} a besoin pour
 * l'alerte « tablette silencieuse » (L1-TRK-02), qui revalide aussi chaque service sous son verrou
 * ({@link #lockOpenShiftOfDriver}) avant de l'examiner. Les autres lectures prévues (service d'un véhicule à un instant,
 * dernier service fermé d'un véhicule) viendront avec les stories qui les utilisent.
 */
public interface ShiftQueries {

    /** Service désigné, ouvert ou fermé ; vide s'il est inconnu. */
    Optional<ShiftPeriod> findShift(UUID shiftId);

    /** Services ouverts à cet instant, un au plus par véhicule ; liste vide s'il n'y en a aucun. */
    List<ShiftPeriod> openShifts();

    /**
     * Service ouvert du chauffeur, verrouillé jusqu'à la fin de la transaction en cours ({@code SELECT ... FOR UPDATE},
     * même verrou que la fermeture du service) : une fermeture concurrente attend la fin de l'appelant, et l'appelant
     * qui attend une fermeture ne trouve plus le service. Exige une transaction en cours.
     *
     * @return le service ouvert, ou vide si le chauffeur n'en a pas
     */
    Optional<OpenShift> lockOpenShiftOfDriver(UUID driverId);

    /**
     * Service désigné, ouvert ou fermé, relu sous son verrou de ligne jusqu'à la fin de la transaction en cours
     * ({@code SELECT ... FOR UPDATE}, le verrou que prend la fermeture du service, après celui du véhicule) : une
     * fermeture concurrente attend la fin de l'appelant, et l'état rendu (ouvert ou fermé) est celui d'après toute
     * fermeture déjà validée. Ne verrouille pas le véhicule. Exige une transaction en cours.
     *
     * @return le service, ou vide s'il est inconnu
     */
    Optional<ShiftPeriod> lockShift(UUID shiftId);
}
