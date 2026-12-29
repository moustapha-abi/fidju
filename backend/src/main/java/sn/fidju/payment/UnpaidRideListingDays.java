package sn.fidju.payment;

import org.springframework.stereotype.Component;
import sn.fidju.ride.UnpaidRideListing;

/** Durée de séjour en vigueur, donnée au module Courses (L1-ACC-03). */
@Component
class UnpaidRideListingDays implements UnpaidRideListing {

    private final PaymentSettingsStore settings;

    UnpaidRideListingDays(PaymentSettingsStore settings) {
        this.settings = settings;
    }

    @Override
    public int unpaidRideListingDays() {
        return settings.unpaidRideListingDays();
    }
}
