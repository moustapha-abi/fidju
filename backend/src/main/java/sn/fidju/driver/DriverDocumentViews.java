package sn.fidju.driver;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import sn.fidju.driver.PlannedShiftViews.Actor;

/** Réponses des routes du dossier chauffeur. Aucune ne porte le fichier ni une adresse pour l'obtenir. */
final class DriverDocumentViews {

    private DriverDocumentViews() {}

    /** Schéma {@code DriverDocument}. */
    record DriverDocument(
            UUID id,
            UUID driverId,
            DriverDocumentType type,
            DriverDocumentStatus status,
            String documentNumber,
            LocalDate issuedOn,
            LocalDate expiresOn,
            String contentType,
            long sizeBytes,
            Actor uploadedBy,
            Instant uploadedAt) {

        @Override
        public String toString() {
            return "DriverDocument[id=" + id + ", type=" + type + ", status=" + status + "]";
        }
    }

    /** Schéma {@code DriverDocumentPage}. */
    record DriverDocumentPage(List<DriverDocument> items, String nextCursor) {}
}
