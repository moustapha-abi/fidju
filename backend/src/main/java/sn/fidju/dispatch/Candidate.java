package sn.fidju.dispatch;

import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import sn.fidju.driver.AvailableDriver;

/**
 * Chauffeur candidat à une course, avec le temps d'arrivée et la distance d'itinéraire de son véhicule au départ (OSRM).
 * Identifiants et durées seulement : ni position, ni nom, ni note (ADR 0033 : la note n'entre pas dans l'attribution).
 *
 * @param etaSeconds temps d'arrivée estimé au départ, en secondes
 * @param distanceMeters distance d'itinéraire au départ, en mètres
 */
record Candidate(AvailableDriver driver, int etaSeconds, int distanceMeters) {

    /**
     * Ordre de proposition : le temps d'arrivée le plus court d'abord, puis la distance d'itinéraire la plus courte, puis
     * l'identifiant du chauffeur (départage stable, sans autre critère : ni note, ni ancienneté).
     */
    static final Comparator<Candidate> ORDER = Comparator.comparingInt(Candidate::etaSeconds)
            .thenComparingInt(Candidate::distanceMeters)
            .thenComparing(candidate -> candidate.driver().driverId());

    Candidate {
        Objects.requireNonNull(driver, "driver");
    }

    /** Candidats classés dans l'ordre de proposition, sans modifier la liste reçue. */
    static List<Candidate> ranked(List<Candidate> candidates) {
        return candidates.stream().sorted(ORDER).toList();
    }
}
