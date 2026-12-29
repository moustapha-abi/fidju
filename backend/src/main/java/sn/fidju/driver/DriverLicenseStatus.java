package sn.fidju.driver;

import java.time.LocalDate;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * API publique pour l'alerte {@code DRIVER_LICENSE_EXPIRING} (L1-DRV-03) : la date d'expiration du permis en vigueur
 * d'un chauffeur, et rien d'autre du dossier ({@code docs/conception/evenements-modules.md}, section 3.3).
 */
public interface DriverLicenseStatus {

    /** Permis en vigueur du chauffeur, vide s'il n'en a pas. */
    Optional<License> currentLicense(UUID driverId);

    /**
     * @param driverDocumentId pièce en vigueur
     * @param expiresOn date d'expiration
     * @param inNotice vrai si ce permis demande une alerte à la date du jour du fuseau métier
     */
    record License(UUID driverDocumentId, LocalDate expiresOn, boolean inNotice) {

        public License {
            Objects.requireNonNull(driverDocumentId, "driverDocumentId");
            Objects.requireNonNull(expiresOn, "expiresOn");
        }

        /** Sans la date : donnée du dossier chauffeur, hors journaux. */
        @Override
        public String toString() {
            return "License[driverDocumentId=" + driverDocumentId + ", inNotice=" + inNotice + "]";
        }
    }
}
