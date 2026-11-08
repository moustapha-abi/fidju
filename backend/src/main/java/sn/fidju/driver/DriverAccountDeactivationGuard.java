package sn.fidju.driver;

import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import sn.fidju.account.AccountDeactivationGuard;

/**
 * Implémentation de la SPI {@link AccountDeactivationGuard} du module Comptes
 * ({@code docs/conception/evenements-modules.md}, sections 3.1 et 3.3) : un chauffeur est en course tant qu'il a une
 * course {@code ACCEPTEE}, {@code SUR_PLACE} ou {@code EN_COURSE}, lue par la SPI {@link DriverRideActivity} (module
 * {@code ride}).
 *
 * <p>Le service ouvert du chauffeur est d'abord verrouillé ({@code SELECT ... FOR UPDATE}), le même verrou que
 * l'attribution manuelle ({@link DriverAvailability#lockIfAvailable}), la création d'une course hélée et la fermeture du
 * service : une attribution en cours au moment du contrôle est attendue, et la course qu'elle crée est vue. Une
 * attribution qui suit la désactivation n'est pas empêchée ici (question ouverte, voir {@code backend/README.md}).
 */
@Component
class DriverAccountDeactivationGuard implements AccountDeactivationGuard {

    private final ShiftRepository shifts;
    private final ObjectProvider<DriverRideActivity> rideActivities;

    DriverAccountDeactivationGuard(ShiftRepository shifts, ObjectProvider<DriverRideActivity> rideActivities) {
        this.shifts = shifts;
        this.rideActivities = rideActivities;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean hasRideInProgress(UUID driverId) {
        shifts.findByDriverIdAndStatusForUpdate(driverId, ShiftStatus.OPEN);
        return rideActivities.orderedStream().anyMatch(activity -> activity.hasActiveRide(driverId));
    }
}
