package sn.fidju.payment;

import java.util.OptionalInt;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import sn.fidju.ride.MobilePaymentTimeouts;

/**
 * Implémentation de la SPI {@link MobilePaymentTimeouts} du module Courses (L1-PAY-02, partie 4) : le délai d'attente
 * du paiement mobile en vigueur, lu dans {@code payment_settings} (V41) par {@link PaymentSettingsStore}, dans la
 * transaction de l'appelant ({@code completeRide}). Aucune valeur par défaut : vide tant qu'aucune saisie n'a réussi.
 * Le module Courses en tire l'échéance de la course ({@code RideRules.mobilePaymentDeadline}) ; ce module ne connaît ni
 * la course ni son échéance.
 */
@Component
class PaymentMobileTimeout implements MobilePaymentTimeouts {

    private final PaymentSettingsStore settings;

    PaymentMobileTimeout(PaymentSettingsStore settings) {
        this.settings = settings;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public OptionalInt currentSeconds() {
        Integer seconds = settings.current().mobilePaymentTimeoutSeconds();
        return seconds == null ? OptionalInt.empty() : OptionalInt.of(seconds);
    }
}
