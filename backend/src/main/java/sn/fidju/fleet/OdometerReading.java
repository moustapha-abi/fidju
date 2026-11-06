package sn.fidju.fleet;

import java.time.Instant;
import java.util.UUID;

/**
 * Relevé de kilométrage tel que le module le donne à lire (schéma {@code OdometerReading} du contrat).
 *
 * <p>{@link #toString()} masque la note et le motif d'une invalidation : textes libres du gestionnaire, ils n'entrent
 * jamais dans les journaux.
 *
 * @param shiftId service d'origine, pour {@code SHIFT_START} et {@code SHIFT_END} ou le remplacement d'un tel relevé
 * @param maintenanceRecordId entretien d'origine, pour {@code MAINTENANCE} ou le remplacement d'un tel relevé
 * @param correctsReadingId relevé invalidé que ce relevé remplace, pour {@code CORRECTION}
 * @param invalidation correction qui a invalidé le relevé, {@code null} pour un relevé {@code VALID}
 * @param recordedBy auteur du relevé : chauffeur pour un relevé de service, gestionnaire ou administrateur sinon
 * @param recordedAt heure du relevé (UTC, à la milliseconde) ; ordre de l'historique
 */
public record OdometerReading(
        UUID id,
        UUID vehicleId,
        long odometerKm,
        OdometerReadingSource source,
        OdometerReadingStatus status,
        UUID shiftId,
        UUID maintenanceRecordId,
        UUID correctsReadingId,
        Invalidation invalidation,
        String note,
        MaintenanceRecord.Actor recordedBy,
        Instant recordedAt) {

    /**
     * Correction qui a invalidé le relevé (schéma {@code OdometerReadingInvalidation}).
     *
     * @param reason motif saisi par le gestionnaire
     * @param replacementReadingId relevé de remplacement, d'origine {@code CORRECTION}
     */
    public record Invalidation(
            String reason, MaintenanceRecord.Actor invalidatedBy, Instant invalidatedAt, UUID replacementReadingId) {

        @Override
        public String toString() {
            return "Invalidation[reason=***, invalidatedBy=" + invalidatedBy + ", invalidatedAt=" + invalidatedAt
                    + ", replacementReadingId=" + replacementReadingId + "]";
        }
    }

    @Override
    public String toString() {
        return "OdometerReading[id=" + id + ", vehicleId=" + vehicleId + ", odometerKm=" + odometerKm + ", source="
                + source + ", status=" + status + ", shiftId=" + shiftId + ", maintenanceRecordId="
                + maintenanceRecordId + ", correctsReadingId=" + correctsReadingId + ", invalidation=" + invalidation
                + ", note=" + (note == null ? null : "***") + ", recordedBy=" + recordedBy + ", recordedAt="
                + recordedAt + "]";
    }
}
