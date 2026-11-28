package sn.fidju.driver;

import java.time.Period;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Conservation de la trace d'accès aux encaissements d'une remise de caisse (préfixe
 * {@code fidju.driver.cash-handover-access-trace}), voir {@link CashHandoverAccessTracePurge}. Valeur par défaut fixée
 * par l'ADR 0046 (point 6) : 3 mois. Réglable ; une valeur nulle ou négative empêche le cœur de démarrer, avec un
 * message qui nomme la propriété.
 *
 * @param retention durée de conservation d'une ligne de la trace après la consultation ; format Spring des périodes
 *     ({@code P3M}, ou {@code 3m} pour 3 mois)
 */
@ConfigurationProperties("fidju.driver.cash-handover-access-trace")
record CashHandoverAccessTraceProperties(@DefaultValue("P3M") Period retention) {

    CashHandoverAccessTraceProperties {
        if (retention == null || retention.isNegative() || retention.isZero()) {
            throw new IllegalArgumentException(
                    "fidju.driver.cash-handover-access-trace.retention doit être une durée strictement positive, reçu : "
                            + retention);
        }
    }
}
