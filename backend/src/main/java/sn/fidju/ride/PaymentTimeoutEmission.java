package sn.fidju.ride;

import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Émission du message {@code PAYMENT_TIMEOUT} à l'échéance du paiement mobile (L1-PAY-02, partie 5 ; {@code
 * docs/api/websocket.md}, sections 3.2 et 3.4).
 *
 * <p>Une course est concernée si elle est {@code TERMINEE}, sans paiement réussi, avec une échéance
 * ({@code mobilePaymentDeadlineAt}, posée à la fin de course, V43) atteinte et sans marqueur d'émission
 * ({@code ride_payment_timeouts}, V51). Aucune valeur n'est supposée : une course sans échéance (espèces, montant dû
 * nul, délai jamais saisi à la fin de course) n'est jamais sélectionnée, donc n'émet rien.
 *
 * <p>{@link #emitNext} traite une course par transaction : verrou de la ligne ({@code FOR UPDATE SKIP LOCKED}), relecture
 * de la course verrouillée, pose du marqueur (clé primaire), puis message après validation. La course n'est pas
 * modifiée. Garanties :
 * <ul>
 *   <li>une seule émission par course : la clé primaire du marqueur écarte la seconde insertion, quelle que soit
 *       l'instance du cœur ou la passe, y compris après un redémarrage (le marqueur est en base) ;
 *   <li>course payée entre-temps : un paiement verrouille la course ; si ce verrou est pris, la course est sautée, et
 *       une fois payée ({@code PAYEE}) elle n'est plus sélectionnée ;
 *   <li>message envoyé seulement si la transaction est validée (donc marqueur posé) ; une transaction annulée ne laisse
 *       ni marqueur ni message, la course est reprise à la passe suivante. À l'inverse, un échec d'envoi après validation
 *       n'est pas rejoué : l'émission reste « au plus une fois », et l'écran se reconstitue par la relecture REST
 *       (échéance dépassée, {@code websocket.md}, section 3.4).
 * </ul>
 */
@Service
class PaymentTimeoutEmission {

    private final RideRepository rides;
    private final RideRealtimeMessages messages;
    private final LastPaymentStatuses lastPaymentStatuses;
    private final Clock clock;

    PaymentTimeoutEmission(
            RideRepository rides,
            RideRealtimeMessages messages,
            LastPaymentStatuses lastPaymentStatuses,
            Clock clock) {
        this.rides = rides;
        this.messages = messages;
        this.lastPaymentStatuses = lastPaymentStatuses;
        this.clock = clock;
    }

    /**
     * Traite la prochaine course dont le délai est atteint, dans la transaction en cours ou dans une nouvelle.
     *
     * @param excluded courses écartées pour le reste de la passe (échec de leur traitement), jamais sélectionnées
     * @return vrai s'il y avait une course à traiter (émise, ou déjà émise par une autre instance) : l'appelant
     *     recommence ; faux s'il n'en reste aucune
     */
    @Transactional(propagation = Propagation.REQUIRED)
    public boolean emitNext(Set<UUID> excluded) {
        Instant now = clock.instant();
        Optional<UUID> due = rides.lockNextMobilePaymentTimeout(now, excluded);
        if (due.isEmpty()) {
            return false;
        }
        UUID rideId = due.get();
        try {
            // Relue après le verrou, par une requête distincte (voir RideRepository#lockById).
            Optional<StoredRide> locked = rides.findById(rideId);
            if (locked.isEmpty() || !RideRules.isMobilePaymentTimedOut(locked.get(), now)) {
                // Impossible tant que la ligne est verrouillée (mêmes conditions que la sélection) : la passe s'arrête
                // plutôt que de boucler sur la même course.
                return false;
            }
            if (!rides.markPaymentTimeoutEmitted(rideId, now)) {
                // Marqueur déjà posé par une autre instance validée entre la sélection et le verrou : rien à émettre.
                return true;
            }
            messages.paymentTimeout(locked.get(), lastPaymentStatuses.lastStatus(rideId).orElse(null));
            return true;
        } catch (RuntimeException e) {
            throw new EmissionFailed(rideId, e);
        }
    }

    /**
     * Échec du traitement d'une course identifiée : la transaction est annulée (ni marqueur, ni message) et la tâche
     * écarte cette course pour le reste de la passe, pour qu'elle ne bloque pas les suivantes. Elle est reprise à la
     * passe suivante. Ne porte que l'identifiant de la course, plus la cause (dont seule la classe est journalisée).
     */
    static final class EmissionFailed extends RuntimeException {

        private static final long serialVersionUID = 1L;

        private final transient UUID rideId;

        EmissionFailed(UUID rideId, RuntimeException cause) {
            super("Émission de PAYMENT_TIMEOUT en échec.", cause);
            this.rideId = rideId;
        }

        UUID rideId() {
            return rideId;
        }
    }
}
