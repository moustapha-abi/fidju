package sn.fidju.driver;

import java.util.Optional;
import java.util.UUID;

/**
 * Lecture des services par les autres modules ({@code docs/conception/evenements-modules.md}, section 3.3). Pour
 * l'instant, seul le service désigné par son identifiant, dont le module {@code tracking} a besoin pour rattacher les
 * positions envoyées par le chauffeur (L1-TRK-01). Les autres lectures prévues (service d'un véhicule à un instant,
 * dernier service fermé d'un véhicule) viendront avec les stories qui les utilisent.
 */
public interface ShiftQueries {

    /** Service désigné, ouvert ou fermé ; vide s'il est inconnu. */
    Optional<ShiftPeriod> findShift(UUID shiftId);
}
