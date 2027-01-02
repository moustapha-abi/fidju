package sn.fidju.ride;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Paramètre technique de la passe qui retire le jeton des réponses mémorisées des liens expirés
 * ({@link RideShareLinkResponseErasure}, préfixe {@code fidju.ride.share-link}).
 *
 * <p>Ce n'est pas une règle métier : la validité du lien est {@code fidju.ride.share-link.validity}. Le jeton reste en
 * base au plus un intervalle après l'échéance.
 *
 * @param responseErasureInterval pause entre deux passes, et avant la première, strictement positive
 */
@ConfigurationProperties("fidju.ride.share-link")
record RideShareLinkErasureScheduleProperties(@DefaultValue("PT1M") Duration responseErasureInterval) {

    RideShareLinkErasureScheduleProperties {
        if (responseErasureInterval == null
                || responseErasureInterval.isZero()
                || responseErasureInterval.isNegative()) {
            throw new IllegalArgumentException(
                    "fidju.ride.share-link.response-erasure-interval doit être strictement positif.");
        }
    }
}
