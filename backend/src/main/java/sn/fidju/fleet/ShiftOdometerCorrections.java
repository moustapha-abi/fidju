package sn.fidju.fleet;

import java.util.UUID;

/**
 * Interface fournisseur (SPI) : report sur le service d'une correction de son relevé de prise ou de fin de service
 * ({@code correctOdometerReading} : « un relevé de prise ou de fin de service corrigé met à jour
 * {@code startOdometerKm} ou {@code endOdometerKm} du service, y compris d'un service encore ouvert »).
 *
 * <p>Implémentée par le module {@code driver}, qui tient les services. Appelée dans la transaction de la correction, le
 * véhicule du service déjà verrouillé : l'implémentation verrouille le service (ordre des verrous : véhicule, puis
 * service, comme la fermeture). La nouvelle valeur est comprise entre les relevés valides voisins, mais cela ne suffit
 * pas à garder la fin d'un service au-dessus de son début : un relevé daté dans le futur peut s'intercaler entre eux.
 * L'implémentation refuse donc une valeur qui mettrait la fin sous le début, sans rien écrire.
 */
public interface ShiftOdometerCorrections {

    /**
     * Nouveau kilométrage de prise ({@link OdometerReadingSource#SHIFT_START}) ou de fin
     * ({@link OdometerReadingSource#SHIFT_END}) du service.
     *
     * @return {@code false}, sans rien écrire, si la valeur mettrait la fin du service sous son début (l'appelant
     *     refuse la correction : {@code 422 ODOMETER_INVALID}) ; {@code true} si le service est mis à jour
     * @throws IllegalStateException si le service est inconnu, ou sans fin pour {@code SHIFT_END}
     */
    boolean shiftOdometerCorrected(UUID shiftId, OdometerReadingSource kind, long odometerKm);
}
