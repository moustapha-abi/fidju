package sn.fidju.account;

import java.time.Duration;
import org.springframework.boot.convert.DurationStyle;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * Contrôle au démarrage de {@code fidju.account.otp.min-response-time} : avec le fournisseur LAfricaMobile
 * ({@code fidju.notification.sms.provider=lafricamobile}), la valeur ne doit pas être inférieure à l'échéance d'envoi
 * de l'adaptateur ({@code fidju.notification.sms.lafricamobile.read-timeout}, 8 secondes par défaut) augmentée d'une
 * marge technique fixe de 1 seconde (temps passé en base hors de l'échéance du fournisseur) : 9 secondes au moins par
 * défaut. Plus courte, une demande qui échoue ou traîne chez le fournisseur durerait plus longtemps que le minimum, et la durée de la réponse
 * distinguerait un numéro de passager (SMS envoyé) d'un numéro de chauffeur ou du back-office (aucun SMS) : exigence de
 * l'ADR 0010 et du contrat. Refus : le cœur ne démarre pas, avec un message qui nomme les deux propriétés.
 *
 * <p>Le module {@code account} ne dépend pas du module Notifications : la valeur est lue dans la configuration, par son
 * nom. La valeur par défaut de l'adaptateur ({@value #DEFAULT_READ_TIMEOUT}) y est répétée ; avec le faux fournisseur,
 * aucun contrôle (aucun appel réseau).
 */
@Component
class OtpResponseTimeCheck {

    static final String PROVIDER_PROPERTY = "fidju.notification.sms.provider";
    static final String READ_TIMEOUT_PROPERTY = "fidju.notification.sms.lafricamobile.read-timeout";
    static final String DEFAULT_READ_TIMEOUT = "8s";
    /** Marge technique fixe ajoutée à l'échéance d'envoi : temps passé en base hors de l'échéance du fournisseur. */
    static final Duration MARGIN = Duration.ofSeconds(1);

    OtpResponseTimeCheck(OtpProperties properties, Environment environment) {
        Duration minimum = properties.minResponseTime();
        if (minimum == null || !"lafricamobile".equals(environment.getProperty(PROVIDER_PROPERTY))) {
            return;
        }
        // Lue en texte puis analysée comme la liaison Spring Boot (12s, PT12S, 8000 = millisecondes), sans dépendre du
        // service de conversion de l'environnement.
        String configured = environment.getProperty(READ_TIMEOUT_PROPERTY);
        Duration readTimeout = DurationStyle.detectAndParse(
                configured == null || configured.isBlank() ? DEFAULT_READ_TIMEOUT : configured.trim());
        Duration required = readTimeout.plus(MARGIN);
        if (minimum.compareTo(required) < 0) {
            throw new IllegalStateException(OtpProperties.PREFIX + "min-response-time (" + minimum
                    + ") ne doit pas être inférieur à l'échéance d'envoi du fournisseur SMS, " + READ_TIMEOUT_PROPERTY
                    + " (" + readTimeout + "), augmentée d'une marge technique de " + MARGIN.toSeconds() + " s (soit "
                    + required + ") : le temps de réponse révélerait le rôle du numéro.");
        }
    }
}
