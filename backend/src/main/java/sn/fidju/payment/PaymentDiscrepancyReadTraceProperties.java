package sn.fidju.payment;

import java.time.Period;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Conservation de la trace des lectures du motif d'écart hors de la vue de caisse (préfixe
 * {@code fidju.payment.discrepancy-read-trace}), voir {@link PaymentDiscrepancyReadTracePurge}. Valeur par défaut fixée
 * par l'ADR 0063 (décision 18) et l'ADR 0046 : 3 mois. Réglable ; une valeur nulle ou négative empêche le cœur de
 * démarrer, avec un message qui nomme la propriété.
 *
 * @param retention durée de conservation d'une ligne après la lecture ; format Spring des périodes ({@code P3M}, ou
 *     {@code 3m} pour 3 mois)
 */
@ConfigurationProperties("fidju.payment.discrepancy-read-trace")
record PaymentDiscrepancyReadTraceProperties(@DefaultValue("P3M") Period retention) {

    PaymentDiscrepancyReadTraceProperties {
        if (retention == null || retention.isNegative() || retention.isZero()) {
            throw new IllegalArgumentException(
                    "fidju.payment.discrepancy-read-trace.retention doit être une durée strictement positive, reçu : "
                            + retention);
        }
    }
}
