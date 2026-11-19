package sn.fidju.dispatch;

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
 * Administration des paramètres d'attribution (L1-DSP-01, partie 2) pour les routes du module : consultation et
 * remplacement. Interne au module ; les autres parties du module lisent les paramètres par
 * {@link DispatchSettingsService}.
 *
 * <p>Un remplacement prend le verrou de saisie, relit les paramètres en vigueur, écrit les trois valeurs ensemble
 * (première saisie : création de l'unique ligne) et inscrit au journal {@code dispatch_settings_changes} qui, quand,
 * les anciennes et les nouvelles valeurs, dans la même transaction : si le journal ne s'écrit pas, rien n'est
 * enregistré.
 *
 * <p>Des valeurs identiques à celles en vigueur ne changent rien : la réponse est la même {@code 200}, sans nouvelle
 * ligne de journal ni nouvelle date. Sans {@code Idempotency-Key}, c'est ce qui rend un renvoi de la même requête sans
 * effet en double. Avec la clé, {@link DispatchIdempotency} mémorise la réponse et la rejoue : un renvoi tardif d'une
 * ancienne requête n'est plus réappliqué après une saisie plus récente. Cette classe est appelée dans la transaction
 * de {@link DispatchIdempotency} (même transaction que la mémorisation).
 */
@Service
@Transactional
class DispatchSettingsAdministration {

    private static final Logger log = LoggerFactory.getLogger(DispatchSettingsAdministration.class);

    private final DispatchSettingsStore store;
    private final IdGenerator ids;
    private final Clock clock;

    DispatchSettingsAdministration(DispatchSettingsStore store, IdGenerator ids, Clock clock) {
        this.store = store;
        this.ids = ids;
        this.clock = clock;
    }

    /**
     * Paramètres en vigueur ({@code getDispatchSettings}).
     *
     * @throws DispatchException {@code 404 DISPATCH_SETTINGS_NOT_SET} si aucune saisie n'a jamais réussi
     */
    @Transactional(readOnly = true)
    public DispatchSettings current() {
        return store.find().orElseThrow(DispatchException::settingsNotSet);
    }

    /**
     * Remplace l'ensemble des paramètres ({@code updateDispatchSettings}).
     *
     * <p>L'auteur est le {@code sub} du jeton, obligatoirement un UUID : sans lui, la modification est refusée avant
     * toute lecture ou écriture de la base, et le {@code sub} reçu n'est écrit nulle part.
     *
     * @return les paramètres enregistrés
     * @throws org.springframework.security.access.AccessDeniedException si l'auteur n'est pas identifié ({@code 403})
     */
    public DispatchSettings replace(DispatchSettings requested) {
        UUID author = DispatchActor.requiredUserId();
        store.lock();
        DispatchSettings previous = store.find().orElse(null);
        if (requested.equals(previous)) {
            log.info("Paramètres d'attribution inchangés, demandés par le compte {}.", author);
            return previous;
        }
        Instant changedAt = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        if (previous == null) {
            store.insert(requested, author, changedAt);
        } else {
            store.replace(requested, author, changedAt);
        }
        store.journal(ids.newId(), previous, requested, author, changedAt);
        log.info("Paramètres d'attribution modifiés par le compte {} : {} -> {}.", author, previous, requested);
        return requested;
    }
}
