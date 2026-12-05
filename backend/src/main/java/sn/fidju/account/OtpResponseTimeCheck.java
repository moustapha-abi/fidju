package sn.fidju.account;

import java.time.Duration;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * Contrôle au démarrage de {@code fidju.account.otp.min-response-time} : avec le fournisseur LAfricaMobile
 * ({@code fidju.notification.sms.provider=lafricamobile}), la valeur ne doit pas être inférieure à {@link #MINIMUM}
 * (2 secondes, ADR 0078).
 *
 * <p>Depuis l'envoi asynchrone (ADR 0076, décision 1), le SMS ne part plus dans le fil de la requête : le fournisseur
 * n'entre plus dans le calcul et l'ancienne règle « échéance d'envoi du fournisseur + 1 s » (9 s par défaut) disparaît.
 * Il reste que la demande d'un passager et celle d'un numéro du personnel ne font pas exactement le même travail en
 * base (verrou du numéro, écritures) : la durée minimale couvre cet écart, et une valeur trop courte laisserait la durée
 * de la réponse dépendre du rôle du numéro (exigence de l'ADR 0010 et du contrat). Refus : le cœur ne démarre pas, avec
 * un message qui nomme la propriété.
 *
 * <p>Le module {@code account} ne dépend pas du module Notifications : le fournisseur est lu dans la configuration, par
 * son nom. Avec le faux fournisseur, aucun contrôle (les valeurs courtes servent les tests et le poste du développeur).
 */
@Component
class OtpResponseTimeCheck {

    static final String PROVIDER_PROPERTY = "fidju.notification.sms.provider";

    /** Durée minimale de réponse admise avec le fournisseur réel : 2 secondes (ADR 0078). */
    static final Duration MINIMUM = Duration.ofSeconds(2);

    OtpResponseTimeCheck(OtpProperties properties, Environment environment) {
        Duration minimum = properties.minResponseTime();
        if (minimum == null || !"lafricamobile".equals(environment.getProperty(PROVIDER_PROPERTY))) {
            return;
        }
        if (minimum.compareTo(MINIMUM) < 0) {
            throw new IllegalStateException(OtpProperties.PREFIX + "min-response-time (" + minimum
                    + ") ne doit pas être inférieur à " + MINIMUM + " (ADR 0078) avec le fournisseur SMS réel : le"
                    + " temps de réponse révélerait le rôle du numéro.");
        }
    }
}
