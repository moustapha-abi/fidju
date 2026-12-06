package sn.fidju.tracking;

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
 * Administration des paramètres de suivi (L1-TRK-01, partie 1) pour les routes du module : consultation et
 * remplacement. Interne au module. Les valeurs enregistrées sont appliquées dès l'enregistrement : la taille maximale
 * d'un lot ({@link PositionService}), le délai de la tablette silencieuse ({@link SilentTabletAlerts},
 * {@link PositionQueriesImpl}) et les cadences et heures rappelées par {@link PositionBatchResult} les relisent à chaque
 * lot ou vérification, sans configuration de repli ; {@code getTabletReportingConfig} les rend à la tablette
 * ({@link TabletReportingConfigService}).
 *
 * <p>Un remplacement prend le verrou de saisie, relit les paramètres en vigueur, écrit les cinq valeurs ensemble
 * (première saisie : création de l'unique ligne) et inscrit au journal {@code tracking_settings_changes} qui, quand,
 * anciennes et nouvelles valeurs, dans la même transaction : si le journal ne s'écrit pas, rien n'est enregistré.
 *
 * <p>Des valeurs identiques à celles en vigueur ne changent rien : même réponse {@code 200}, sans nouvelle ligne de
 * journal ni nouvelle date. Cette classe est appelée dans la transaction de {@link PositionIdempotency} quand la clé
 * d'idempotence est envoyée.
 */
@Service
@Transactional
class TrackingSettingsAdministration {

    private static final Logger log = LoggerFactory.getLogger(TrackingSettingsAdministration.class);

    private final TrackingSettingsStore store;
    private final IdGenerator ids;
    private final Clock clock;

    TrackingSettingsAdministration(TrackingSettingsStore store, IdGenerator ids, Clock clock) {
        this.store = store;
        this.ids = ids;
        this.clock = clock;
    }

    /**
     * Paramètres en vigueur ({@code getTrackingSettings}).
     *
     * @throws PositionException {@code 404 TRACKING_SETTINGS_NOT_SET} si aucune saisie n'a jamais réussi
     */
    @Transactional(readOnly = true)
    public TrackingSettings current() {
        return store.find().orElseThrow(PositionException::settingsNotSet);
    }

    /**
     * Remplace l'ensemble des paramètres ({@code updateTrackingSettings}).
     *
     * <p>L'auteur est le {@code sub} du jeton, obligatoirement un UUID : sans lui, la modification est refusée avant
     * toute lecture ou écriture de la base, et le {@code sub} reçu n'est écrit nulle part.
     *
     * @return les paramètres enregistrés
     * @throws org.springframework.security.access.AccessDeniedException si l'auteur n'est pas identifié ({@code 403})
     */
    public TrackingSettings replace(TrackingSettings requested) {
        UUID author = TrackingActor.requiredUserId();
        store.lock();
        TrackingSettings previous = store.find().orElse(null);
        if (requested.equals(previous)) {
            log.info("Paramètres de suivi inchangés, demandés par le compte {}.", author);
            return requested;
        }
        Instant changedAt = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        if (previous == null) {
            store.insert(requested, author, changedAt);
        } else {
            store.replace(requested, author, changedAt);
        }
        store.journal(ids.newId(), previous, requested, author, changedAt);
        log.info(
                "Paramètres de suivi {} par le compte {}.", previous == null ? "saisis pour la première fois" : "modifiés", author);
        return requested;
    }
}
