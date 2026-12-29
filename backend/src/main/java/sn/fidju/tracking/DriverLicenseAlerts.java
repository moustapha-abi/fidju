package sn.fidju.tracking;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import sn.fidju.driver.DriverLicenseExpiryChanged;
import sn.fidju.driver.DriverLicenseStatus;
import sn.fidju.shared.IdGenerator;
import sn.fidju.tracking.AlertRepository.DriverLicense;
import sn.fidju.tracking.AlertRepository.StoredAlert;

/**
 * Alerte « permis expiré ou expirant » ({@link AlertType#DRIVER_LICENSE_EXPIRING}, L1-DRV-03), sur le modèle de
 * {@link MaintenanceDueAlerts} : écouteur {@code @ApplicationModuleListener} de {@link DriverLicenseExpiryChanged},
 * décision prise sur l'état relu par {@link DriverLicenseStatus}, jamais sur l'événement, sous un verrou par chauffeur.
 *
 * <ul>
 *   <li>permis à signaler et aucune alerte non résolue : une alerte {@code OPEN} est créée ;
 *   <li>permis hors préavis, ou plus de permis en vigueur : l'alerte non résolue est fermée ({@code RESOLVED}) ;
 *   <li>alerte non résolue pour une autre pièce ou une autre date, le permis en vigueur étant aussi à signaler : elle est
 *       fermée et une nouvelle est ouverte (le contrat ne dit rien de ce cas ; une alerte ne garde jamais une date
 *       périmée, et la nouvelle reste à accuser) ;
 *   <li>sinon : rien, que l'alerte soit ouverte ou accusée.
 * </ul>
 *
 * <p>Le nom de la classe et de la méthode forment l'identifiant de l'écouteur au registre des publications. Journal :
 * identifiants seulement, jamais la date d'expiration.
 */
@Component
class DriverLicenseAlerts {

    private static final Logger log = LoggerFactory.getLogger(DriverLicenseAlerts.class);

    private final DriverLicenseStatus licenses;
    private final AlertRepository alerts;
    private final IdGenerator ids;
    private final Clock clock;
    private final AlertMessages messages;

    DriverLicenseAlerts(
            DriverLicenseStatus licenses,
            AlertRepository alerts,
            IdGenerator ids,
            Clock clock,
            AlertMessages messages) {
        this.licenses = licenses;
        this.alerts = alerts;
        this.ids = ids;
        this.clock = clock;
        this.messages = messages;
    }

    /** Ce qu'une réévaluation fait de l'alerte du chauffeur. */
    enum Action {
        NONE,
        OPEN,
        RESOLVE,
        REPLACE
    }

    /**
     * @param wanted permis à signaler, {@code null} s'il n'y en a pas (hors préavis ou sans permis en vigueur)
     * @param unresolved permis de l'alerte non résolue du chauffeur, {@code null} s'il n'y en a pas
     */
    static Action decide(DriverLicense wanted, DriverLicense unresolved) {
        if (unresolved == null) {
            return wanted == null ? Action.NONE : Action.OPEN;
        }
        if (wanted == null) {
            return Action.RESOLVE;
        }
        return wanted.equals(unresolved) ? Action.NONE : Action.REPLACE;
    }

    @ApplicationModuleListener
    public void on(DriverLicenseExpiryChanged event) {
        UUID driverId = event.driverId();
        // Verrou avant la relecture : une réévaluation en cours pour le même chauffeur se termine d'abord.
        alerts.lockDriverLicense(driverId);
        DriverLicense wanted = licenses.currentLicense(driverId)
                .filter(DriverLicenseStatus.License::inNotice)
                .map(license -> new DriverLicense(license.driverDocumentId(), license.expiresOn()))
                .orElse(null);
        Optional<StoredAlert> unresolved = alerts.findUnresolvedDriverLicense(driverId);
        Action action = decide(wanted, unresolved.map(StoredAlert::driverLicense).orElse(null));
        Instant now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        if (action == Action.RESOLVE || action == Action.REPLACE) {
            UUID alertId = unresolved.orElseThrow().id();
            if (alerts.resolve(alertId, now)) {
                log.info("Alerte {} « permis » close : chauffeur {}.", alertId, driverId);
                messages.updated(alertId);
            }
        }
        if (action == Action.OPEN || action == Action.REPLACE) {
            UUID alertId = ids.newId();
            if (alerts.insertDriverLicense(alertId, driverId, wanted, now)) {
                log.info("Alerte {} « permis » ouverte : chauffeur {}, pièce {}.", alertId, driverId,
                        wanted.driverDocumentId());
                messages.raised(alertId);
            }
        }
    }
}
