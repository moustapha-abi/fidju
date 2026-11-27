package sn.fidju.driver;

import java.time.Period;

/**
 * Règle de calcul de la note du chauffeur fixée par la configuration du cœur (ADR 0033) : fenêtre et seuil. Lue par le
 * module {@code safety}, qui tient la durée de conservation des notes, pour refuser de démarrer si la fenêtre la
 * dépasse (la moyenne ne doit jamais porter sur des notes déjà supprimées).
 */
public interface DriverRatingPolicy {

    /** Fenêtre glissante de la moyenne, en mois et jours calendaires (12 mois par défaut, ADR 0033). */
    Period window();

    /** Nombre minimal de notes dans la fenêtre pour qu'une moyenne soit rendue (5 par défaut, ADR 0033). */
    int minimumRatings();
}
