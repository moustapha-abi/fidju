package sn.fidju.safety;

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
 * Administration des paramètres d'escalade des alertes (L1-SAF-01, partie 2b-1) pour les routes du module :
 * consultation et remplacement. Interne au module ; l'envoi du SMS d'escalade lira les paramètres par
 * {@link SafetyEscalationSettingsService}.
 *
 * <p>Un remplacement prend le verrou de saisie, relit les paramètres en vigueur, écrit le délai et la liste ensemble
 * (première saisie : création de l'unique ligne) et inscrit au journal {@code safety_escalation_settings_changes} qui,
 * quand, ancien et nouveau délai, nombre de numéros avant et après, numéros masqués, dans la même transaction : si le
 * journal ne s'écrit pas, rien n'est enregistré.
 *
 * <p>Des valeurs identiques à celles en vigueur ne changent rien : même réponse {@code 200}, sans nouvelle ligne de
 * journal ni nouvelle date. Cette classe est appelée dans la transaction de {@link SafetyIdempotency} quand la clé
 * d'idempotence est envoyée.
 *
 * <p>Aucun numéro en clair dans les journaux techniques : seuls l'auteur, les délais et le nombre de numéros y sont
 * écrits.
 */
@Service
@Transactional
class SafetySettingsAdministration {

    private static final Logger log = LoggerFactory.getLogger(SafetySettingsAdministration.class);

    private final SafetySettingsStore store;
    private final IdGenerator ids;
    private final Clock clock;

    SafetySettingsAdministration(SafetySettingsStore store, IdGenerator ids, Clock clock) {
        this.store = store;
        this.ids = ids;
        this.clock = clock;
    }

    /**
     * Paramètres en vigueur ({@code getSafetySettings}).
     *
     * @throws SafetyException {@code 404 SAFETY_SETTINGS_NOT_SET} si aucune saisie n'a jamais réussi
     */
    @Transactional(readOnly = true)
    public SafetySettings current() {
        return store.find().map(SafetySettings::of).orElseThrow(SafetyException::settingsNotSet);
    }

    /**
     * Remplace l'ensemble des paramètres ({@code updateSafetySettings}).
     *
     * <p>L'auteur est le {@code sub} du jeton, obligatoirement un UUID : sans lui, la modification est refusée avant
     * toute lecture ou écriture de la base, et le {@code sub} reçu n'est écrit nulle part.
     *
     * @return les paramètres enregistrés
     * @throws org.springframework.security.access.AccessDeniedException si l'auteur n'est pas identifié ({@code 403})
     */
    public SafetySettings replace(SafetyEscalationSettings requested) {
        UUID author = SafetyCaller.current().userId();
        store.lock();
        SafetyEscalationSettings previous = store.find().orElse(null);
        if (requested.equals(previous)) {
            log.info("Paramètres d'escalade des alertes inchangés, demandés par le compte {}.", author);
            return SafetySettings.of(requested);
        }
        Instant changedAt = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        if (previous == null) {
            store.insert(requested, author, changedAt);
        } else {
            store.replace(requested, author, changedAt);
        }
        store.journal(ids.newId(), previous, requested, author, changedAt);
        log.info(
                "Paramètres d'escalade des alertes modifiés par le compte {} : délai {} -> {} s, {} -> {} numéros.",
                author,
                previous == null ? null : previous.acknowledgementTimeoutSeconds(),
                requested.acknowledgementTimeoutSeconds(),
                previous == null ? 0 : previous.phoneNumbers().size(),
                requested.phoneNumbers().size());
        return SafetySettings.of(requested);
    }
}
