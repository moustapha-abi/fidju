package sn.fidju.driver;

import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import sn.fidju.fleet.OdometerReadingSource;
import sn.fidju.fleet.ShiftOdometerCorrections;

/**
 * Implémentation de la SPI {@link ShiftOdometerCorrections} du module Flotte : la correction d'un relevé de prise ou
 * de fin de service ({@code correctOdometerReading}) met à jour {@code startOdometerKm} ou {@code endOdometerKm} du
 * service, y compris d'un service encore ouvert.
 *
 * <p>Appelée dans la transaction de la correction, le véhicule déjà verrouillé par le module Flotte ; le service est
 * verrouillé ici ({@code SELECT ... FOR UPDATE}), dans le même ordre que la fermeture ({@link ShiftService#close} :
 * véhicule, puis service). Une fermeture en cours sur le même véhicule est donc attendue avant la correction, ou
 * attend sa fin.
 */
@Component
class ShiftOdometerCorrector implements ShiftOdometerCorrections {

    private static final Logger log = LoggerFactory.getLogger(ShiftOdometerCorrector.class);

    private final ShiftRepository shifts;

    ShiftOdometerCorrector(ShiftRepository shifts) {
        this.shifts = shifts;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean shiftOdometerCorrected(UUID shiftId, OdometerReadingSource kind, long odometerKm) {
        if (kind != OdometerReadingSource.SHIFT_START && kind != OdometerReadingSource.SHIFT_END) {
            throw new IllegalArgumentException("Relevé de service attendu : SHIFT_START ou SHIFT_END.");
        }
        ShiftEntity shift = shifts.findByIdForUpdate(shiftId)
                .orElseThrow(() -> new IllegalStateException("Service du relevé corrigé introuvable : " + shiftId));
        String which = kind == OdometerReadingSource.SHIFT_START ? "début" : "fin";
        if (!shift.odometerCorrected(kind == OdometerReadingSource.SHIFT_START, odometerKm)) {
            log.info("Service {} : correction du kilométrage de {} refusée ({} km), la fin passerait sous le début.",
                    shiftId, which, odometerKm);
            return false;
        }
        shifts.saveAndFlush(shift);
        log.info("Service {} : kilométrage de {} corrigé ({} km).", shiftId, which, odometerKm);
        return true;
    }
}
