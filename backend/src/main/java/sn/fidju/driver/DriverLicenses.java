package sn.fidju.driver;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import sn.fidju.shared.BusinessZone;

/**
 * Suivi de l'expiration des permis en vigueur (L1-DRV-03) : lecture pour le module {@code tracking}
 * ({@link DriverLicenseStatus}) et publication de {@link DriverLicenseExpiryChanged}. Les publications ont lieu dans la
 * transaction de l'écriture qui les cause : le registre de publications y inscrit la livraison, et une transaction
 * annulée ne publie rien.
 *
 * <p>Toute écriture qui change un permis en vigueur appelle {@link #licenseChanged} ; aujourd'hui le téléversement, et
 * les futures {@code updateDriverDocument} et {@code deleteDriverDocument}.
 */
@Component
class DriverLicenses implements DriverLicenseStatus {

    private final DriverDocumentStore documents;
    private final DriverSettingsStore settings;
    private final ApplicationEventPublisher events;
    private final Clock clock;
    private final BusinessZone businessZone;

    DriverLicenses(
            DriverDocumentStore documents,
            DriverSettingsStore settings,
            ApplicationEventPublisher events,
            Clock clock,
            BusinessZone businessZone) {
        this.documents = documents;
        this.settings = settings;
        this.events = events;
        this.clock = clock;
        this.businessZone = businessZone;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<License> currentLicense(UUID driverId) {
        LocalDate today = businessZone.today(clock);
        OptionalInt noticeDays = noticeDays();
        return documents.currentLicense(driverId).map(license -> license(license, today, noticeDays));
    }

    /**
     * Le permis du chauffeur vient d'être enregistré, corrigé ou supprimé.
     *
     * @param driverDocumentId permis écrit ou supprimé
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void licenseChanged(UUID driverId, UUID driverDocumentId) {
        boolean inNotice = currentLicense(driverId).map(License::inNotice).orElse(false);
        publish(driverId, driverDocumentId, inNotice);
    }

    /** Le préavis vient d'être saisi ou modifié : tous les permis en vigueur sont réévalués (question 122, option B). */
    @Transactional(propagation = Propagation.MANDATORY)
    public void noticeChanged() {
        LocalDate today = businessZone.today(clock);
        OptionalInt noticeDays = noticeDays();
        documents.currentLicenses().forEach(current -> publish(
                current.driverId(),
                current.driverDocumentId(),
                license(current, today, noticeDays).inNotice()));
    }

    /**
     * Passage quotidien : publie les seuls permis qui demandent une alerte à la date du jour. Le temps qui passe ne fait
     * jamais sortir un permis du préavis ; les sorties suivent les écritures.
     *
     * @return nombre de permis publiés
     */
    @Transactional
    public int publishDue() {
        LocalDate today = businessZone.today(clock);
        OptionalInt noticeDays = noticeDays();
        var due = documents.currentLicenses().stream()
                .filter(current -> license(current, today, noticeDays).inNotice())
                .toList();
        due.forEach(current -> publish(current.driverId(), current.driverDocumentId(), true));
        return due.size();
    }

    private OptionalInt noticeDays() {
        return settings.find()
                .map(saved -> OptionalInt.of(saved.licenseExpiryNoticeDays()))
                .orElse(OptionalInt.empty());
    }

    private static License license(DriverDocumentStore.CurrentLicense current, LocalDate today, OptionalInt notice) {
        return new License(
                current.driverDocumentId(),
                current.expiresOn(),
                DriverLicenseNoticeRules.needsAlert(current.expiresOn(), today, notice));
    }

    private void publish(UUID driverId, UUID driverDocumentId, boolean inNotice) {
        Instant now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        events.publishEvent(new DriverLicenseExpiryChanged(driverId, driverDocumentId, inNotice, now));
    }
}
