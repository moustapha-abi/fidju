package sn.fidju.fleet;

import java.util.OptionalLong;
import java.util.UUID;

/**
 * Interface fournisseur (SPI) : dernier kilométrage relevé en service sur un véhicule, pour refuser par
 * {@code 422 ODOMETER_INVALID} un entretien réalisé dont le kilométrage serait inférieur au dernier relevé du véhicule
 * ({@code recordMaintenance}).
 *
 * <p>Implémentée par le module {@code driver}, qui tient aujourd'hui les relevés de prise et de fin de service
 * ({@code shifts.start_odometer_km}, {@code shifts.end_odometer_km}) sans les recopier dans
 * {@code vehicles.odometer_km}. Interface de transition : quand les relevés de kilométrage seront tenus par ce module
 * ({@code OdometerReadings}, {@code docs/conception/evenements-modules.md}, section 3.2), le dernier relevé valide se
 * lira ici et cette interface disparaîtra. Sans implémentation, seul {@code vehicles.odometer_km} compte.
 */
public interface VehicleShiftOdometer {

    /**
     * Kilométrage du dernier relevé de service du véhicule : fin du dernier service, ou son début s'il n'a pas de fin ;
     * vide si le véhicule n'a jamais eu de service.
     *
     * <p>Appelée dans une transaction en cours, le véhicule déjà verrouillé. L'implémentation verrouille ce dernier
     * service jusqu'à la fin de la transaction (même verrou que sa fermeture) : une fermeture concurrente ne peut pas
     * valider un kilométrage de fin supérieur entre cette lecture et l'écriture de l'entretien.
     */
    OptionalLong lastShiftOdometerKm(UUID vehicleId);
}
