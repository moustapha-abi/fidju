package sn.fidju.driver;

import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Implémentation de l'API publique {@link ShiftQueries}, sur le dépôt interne des services. */
@Component
class DriverShiftQueries implements ShiftQueries {

    private final ShiftRepository shifts;

    DriverShiftQueries(ShiftRepository shifts) {
        this.shifts = shifts;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<ShiftPeriod> findShift(UUID shiftId) {
        return shifts.findById(shiftId).map(DriverShiftQueries::period);
    }

    static ShiftPeriod period(ShiftEntity shift) {
        return new ShiftPeriod(
                shift.getId(), shift.driverId(), shift.vehicleId(), shift.startedAt(), shift.endedAt());
    }
}
