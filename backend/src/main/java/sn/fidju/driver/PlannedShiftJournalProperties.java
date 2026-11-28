package sn.fidju.driver;

import java.time.Period;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Conservation du journal des créneaux planifiés (préfixe {@code fidju.driver.planned-shift-journal}), voir
 * {@link PlannedShiftJournalPurge}. Valeur par défaut fixée par l'ADR 0038 (point 3) : 12 mois. Réglable ; une valeur
 * nulle ou négative empêche le cœur de démarrer, avec un message qui nomme la propriété.
 *
 * @param retention durée de conservation d'une ligne du journal après l'action ; format Spring des périodes
 *     ({@code P12M}, ou {@code 12m} pour 12 mois)
 */
@ConfigurationProperties("fidju.driver.planned-shift-journal")
record PlannedShiftJournalProperties(@DefaultValue("P12M") Period retention) {

    PlannedShiftJournalProperties {
        if (retention == null || retention.isNegative() || retention.isZero()) {
            throw new IllegalArgumentException(
                    "fidju.driver.planned-shift-journal.retention doit être une durée strictement positive, reçu : "
                            + retention);
        }
    }
}
