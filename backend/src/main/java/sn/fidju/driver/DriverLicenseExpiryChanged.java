package sn.fidju.driver;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Le permis d'un chauffeur a changé, ou le préavis d'expiration l'a rejoint
 * ({@code docs/conception/evenements-modules.md}, section 3.3) : enregistrement d'un permis, préavis saisi ou modifié,
 * passage quotidien. Consommateur : le module {@code tracking}, qui relit l'état courant par
 * {@link DriverLicenseStatus} et ouvre ou ferme l'alerte {@code DRIVER_LICENSE_EXPIRING}.
 *
 * <p>Ni le numéro du permis ni sa date d'expiration : identifiants seulement.
 *
 * @param driverDocumentId permis concerné à la publication
 * @param inNotice vrai si ce permis demandait une alerte à la publication ; le consommateur ne s'y fie pas (deux
 *     livraisons peuvent arriver dans le désordre)
 * @param occurredAt heure du serveur (UTC)
 */
public record DriverLicenseExpiryChanged(
        UUID driverId, UUID driverDocumentId, boolean inNotice, Instant occurredAt) {

    public DriverLicenseExpiryChanged {
        Objects.requireNonNull(driverId, "driverId");
        Objects.requireNonNull(driverDocumentId, "driverDocumentId");
        Objects.requireNonNull(occurredAt, "occurredAt");
    }
}
