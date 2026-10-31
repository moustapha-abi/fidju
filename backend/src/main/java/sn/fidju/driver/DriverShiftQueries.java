package sn.fidju.driver;

import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Implémentation de l'API publique {@link ShiftQueries}, sur le dépôt interne des services. */
@Component
class DriverShiftQueries implements ShiftQueries {

    private final ShiftRepository shifts;

    DriverShiftQueries(ShiftRepository shifts) {
        this.shifts = shifts;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<OpenShift> lockOpenShiftOfDriver(UUID driverId) {
        return shifts.findByDriverIdAndStatusForUpdate(driverId, ShiftStatus.OPEN).map(DriverShiftQueries::openShift);
    }

    static OpenShift openShift(ShiftEntity shift) {
        return new OpenShift(
                shift.getId(), shift.driverId(), shift.vehicleId(), shift.startedAt(), shift.startOccurredAt());
    }
}
