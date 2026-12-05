package sn.fidju.ride;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Paramètre technique de la recherche des échéances de paiement mobile atteintes (préfixe
 * {@code fidju.ride.payment-timeout}).
 *
 * <p>Ce n'est pas une règle métier : le délai d'attente du paiement est le paramètre d'administration
 * {@code PaymentSettings.mobilePaymentTimeoutSeconds}, qui n'a aucune valeur par défaut. L'intervalle ci-dessous est la
 * cadence à laquelle le cœur cherche les échéances atteintes ; {@code PAYMENT_TIMEOUT} part donc au plus tard un
 * intervalle après l'échéance.
 *
 * @param interval pause entre deux recherches, strictement positive
 */
@ConfigurationProperties("fidju.ride.payment-timeout")
record PaymentTimeoutScheduleProperties(@DefaultValue("5s") Duration interval) {

    PaymentTimeoutScheduleProperties {
        if (interval.isZero() || interval.isNegative()) {
            throw new IllegalArgumentException("fidju.ride.payment-timeout.interval doit être strictement positif.");
        }
    }
}
