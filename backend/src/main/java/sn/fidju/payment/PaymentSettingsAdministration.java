package sn.fidju.payment;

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
 * Administration des paramètres de paiement (L1-PAY-02, partie 3b) : consultation et modification. Interne au module ;
 * {@link UnpaidRideService} lit la durée de séjour en vigueur par {@link PaymentSettingsStore}.
 *
 * <p>Une modification prend le verrou de saisie, relit les paramètres saisis, écrit les deux valeurs ensemble (première
 * saisie : création de l'unique ligne) et inscrit au journal {@code payment_settings_changes} qui, quand, les anciennes
 * et les nouvelles valeurs, dans la même transaction : si le journal ne s'écrit pas, rien n'est enregistré. À la
 * première saisie, l'ancien délai est absent ({@code null} au journal) et l'ancienne durée de séjour est la valeur en
 * vigueur alors (90). Une durée de séjour absente de la requête laisse la valeur en vigueur inchangée.
 *
 * <p>Des valeurs identiques à celles en vigueur ne changent rien : même réponse {@code 200}, sans nouvelle ligne de
 * journal ni nouvelle date. Cette classe est appelée dans la transaction de {@link PaymentIdempotency} quand la clé
 * d'idempotence est envoyée.
 */
@Service
@Transactional
class PaymentSettingsAdministration {

    private static final Logger log = LoggerFactory.getLogger(PaymentSettingsAdministration.class);

    private final PaymentSettingsStore store;
    private final IdGenerator ids;
    private final Clock clock;

    PaymentSettingsAdministration(PaymentSettingsStore store, IdGenerator ids, Clock clock) {
        this.store = store;
        this.ids = ids;
        this.clock = clock;
    }

    /** Paramètres en vigueur ({@code getPaymentSettings}) : toujours une réponse, même avant toute saisie. */
    @Transactional(readOnly = true)
    public PaymentSettings current() {
        return store.current();
    }

    /**
     * Enregistre une saisie ({@code updatePaymentSettings}).
     *
     * <p>L'auteur est le {@code sub} du jeton, obligatoirement un UUID : sans lui, la modification est refusée avant
     * toute lecture ou écriture de la base.
     *
     * @return les paramètres en vigueur après l'enregistrement, délai renseigné
     * @throws org.springframework.security.access.AccessDeniedException si l'auteur n'est pas identifié ({@code 403})
     */
    public PaymentSettings replace(PaymentSettingsChange requested) {
        UUID author = PaymentCaller.requiredUserId();
        store.lock();
        PaymentSettings previous = store.current();
        int listingDays = requested.unpaidRideListingDays() == null
                ? previous.unpaidRideListingDays()
                : requested.unpaidRideListingDays();
        PaymentSettings next = new PaymentSettings(requested.mobilePaymentTimeoutSeconds(), listingDays);
        if (next.equals(previous)) {
            log.info("Paramètres de paiement inchangés, demandés par le compte {}.", author);
            return previous;
        }
        Instant changedAt = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        if (previous.mobilePaymentTimeoutSeconds() == null) {
            store.insert(next, author, changedAt);
        } else {
            store.replace(next, author, changedAt);
        }
        store.journal(ids.newId(), previous, next, author, changedAt);
        log.info("Paramètres de paiement modifiés par le compte {} : {} -> {}.", author, previous, next);
        String warning = PaymentSettingsRules.warningFor(next.unpaidRideListingDays());
        if (warning != null) {
            log.warn(warning);
        }
        return next;
    }
}
