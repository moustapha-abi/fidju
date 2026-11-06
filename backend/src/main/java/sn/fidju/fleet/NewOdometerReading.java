package sn.fidju.fleet;

import java.time.Instant;

/**
 * Relevé de kilométrage saisi par le gestionnaire (schéma {@code OdometerReadingCreate} du contrat). Les champs sont
 * contrôlés par {@link OdometerReadingService#recordOdometerReading} ; un champ absent vaut {@code null}.
 *
 * <p>{@link #toString()} masque la note, qui n'entre jamais dans les journaux.
 *
 * @param recordedAt heure du relevé ; {@code null} : heure de réception
 */
public record NewOdometerReading(Long odometerKm, String note, Instant recordedAt) {

    @Override
    public String toString() {
        return "NewOdometerReading[odometerKm=" + odometerKm + ", note=" + (note == null ? null : "***")
                + ", recordedAt=" + recordedAt + "]";
    }
}
