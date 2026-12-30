package sn.fidju.driver;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.fidju.shared.IdGenerator;

/**
 * Consultation et remplacement des paramètres du module chauffeurs. Un remplacement prend le verrou de saisie, relit les
 * paramètres en vigueur, écrit les deux valeurs ensemble et inscrit au journal {@code driver_settings_changes} qui,
 * quand, les anciennes et les nouvelles valeurs, dans la même transaction. Des valeurs identiques à celles en vigueur ne
 * changent rien. Un préavis saisi ou modifié réévalue aussitôt les permis en vigueur. Avec une {@code Idempotency-Key}, l'appel a lieu dans la transaction de {@link ShiftIdempotency}.
 */
@Service
@Transactional
class DriverSettingsAdministration {

    private static final Logger log = LoggerFactory.getLogger(DriverSettingsAdministration.class);

    private final DriverSettingsStore store;
    private final DriverLicenses licenses;
    private final IdGenerator ids;
    private final Clock clock;

    DriverSettingsAdministration(DriverSettingsStore store, DriverLicenses licenses, IdGenerator ids, Clock clock) {
        this.store = store;
        this.licenses = licenses;
        this.ids = ids;
        this.clock = clock;
    }

    /**
     * Paramètres en vigueur ({@code getDriverSettings}).
     *
     * @throws DriverException {@code 404 DRIVER_SETTINGS_NOT_SET} si aucune saisie n'a jamais réussi
     */
    @Transactional(readOnly = true)
    public DriverSettings current() {
        return store.find()
                .orElseThrow(() -> new DriverException(
                        DriverErrorCode.DRIVER_SETTINGS_NOT_SET,
                        "Aucun paramètre du module chauffeurs n'a encore été enregistré."));
    }

    /**
     * Remplace l'ensemble des paramètres ({@code updateDriverSettings}). L'auteur est le {@code sub} du jeton,
     * obligatoirement un UUID : sans lui, refus avant toute lecture ou écriture de la base.
     *
     * @return les paramètres enregistrés
     * @throws org.springframework.security.access.AccessDeniedException si l'auteur n'est pas identifié ({@code 403})
     */
    public DriverSettings replace(DriverSettings requested) {
        UUID author = DriverActor.requiredUserId();
        store.lock();
        DriverSettings previous = store.find().orElse(null);
        if (requested.equals(previous)) {
            log.info("Paramètres du module chauffeurs inchangés, demandés par le compte {}.", author);
            return previous;
        }
        Instant changedAt = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        if (previous == null) {
            store.insert(requested, author, changedAt);
        } else {
            store.replace(requested, author, changedAt);
        }
        store.journal(ids.newId(), previous, requested, author, changedAt);
        if (previous == null || previous.licenseExpiryNoticeDays() != requested.licenseExpiryNoticeDays()) {
            licenses.noticeChanged();
        }
        log.info("Paramètres du module chauffeurs modifiés par le compte {} : {} -> {}.", author, previous, requested);
        return requested;
    }
}
