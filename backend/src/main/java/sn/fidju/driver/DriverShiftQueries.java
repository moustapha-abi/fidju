package sn.fidju.driver;

import java.util.List;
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
    @Transactional(readOnly = true)
    public Optional<ShiftPeriod> findShift(UUID shiftId) {
        return shifts.findById(shiftId).map(DriverShiftQueries::period);
    }

    @Override
    @Transactional(readOnly = true)
    public List<ShiftPeriod> openShifts() {
        return shifts.findByStatus(ShiftStatus.OPEN).stream().map(DriverShiftQueries::period).toList();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<OpenShift> lockOpenShiftOfDriver(UUID driverId) {
        return shifts.findByDriverIdAndStatusForUpdate(driverId, ShiftStatus.OPEN).map(DriverShiftQueries::openShift);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<ShiftPeriod> lockShift(UUID shiftId) {
        return shifts.findByIdForUpdate(shiftId).map(DriverShiftQueries::period);
    }

    static ShiftPeriod period(ShiftEntity shift) {
        return new ShiftPeriod(
                shift.getId(), shift.driverId(), shift.vehicleId(), shift.startedAt(), shift.endedAt());
    }

    static OpenShift openShift(ShiftEntity shift) {
        return new OpenShift(
                shift.getId(), shift.driverId(), shift.vehicleId(), shift.startedAt(), shift.startOccurredAt());
    }
}
