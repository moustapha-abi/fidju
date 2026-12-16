package sn.fidju.account;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import sn.fidju.shared.IdempotentResponsePurge;

/**
 * Conservation du nom d'utilisateur retenu pour un numéro dont la première connexion a échoué (préfixe
 * {@code fidju.account.passenger-usernames}), voir {@link PassengerUsernamePurge}. Valeur par défaut fixée par le
 * product owner titulaire le 16 décembre 2026 (pull request #673, choix A) : 30 jours après la réservation.
 *
 * <p>C'est une <b>décision</b>, pas un réglage d'exploitation : la valeur par défaut ne se change pas sans une nouvelle
 * décision, et une autre valeur impose de mettre à jour la politique de confidentialité et le registre des traitements
 * (la ligne garde le numéro du passager). Une valeur nulle ou négative empêche le cœur de démarrer, avec un message qui
 * nomme la propriété.
 *
 * @param retention durée de conservation d'une réservation après sa création ({@code reserved_at}) ; format Spring des
 *     durées ({@code 30d} ou {@code P30D})
 */
@ConfigurationProperties("fidju.account.passenger-usernames")
record PassengerUsernameRetentionProperties(@DefaultValue("30d") Duration retention) {

    static final String RETENTION_PROPERTY = "fidju.account.passenger-usernames.retention";

    PassengerUsernameRetentionProperties {
        IdempotentResponsePurge.requirePositiveRetention(retention, RETENTION_PROPERTY);
    }
}
