package sn.fidju.ride;

import java.util.Optional;
import java.util.UUID;

/**
 * SPI du module Courses, implémentée par le module {@code payment} : le statut de la dernière tentative de paiement
 * d'une course ({@code PaymentStatus} du contrat), pour le champ {@code lastPaymentStatus} du message
 * {@code PAYMENT_TIMEOUT} ({@code websocket.md}, section 3.4).
 *
 * <p>Même raison d'être que {@link MobilePaymentTimeouts} : le module {@code payment} dépend du module {@code ride}, pas
 * l'inverse ; l'interface est donc posée dans le module qui a besoin de la valeur, et celui qui la détient
 * l'implémente. Aucune classe de {@code payment} n'est citée ici.
 */
public interface LastPaymentStatuses {

    /**
     * Statut de la dernière tentative de paiement de la course, lu dans la transaction de l'appelant.
     *
     * @return {@code PENDING}, {@code SUCCEEDED}, {@code FAILED}, {@code CANCELLED} ou {@code EXPIRED} ; vide si
     *     aucun paiement n'a été initié pour la course
     */
    Optional<String> lastStatus(UUID rideId);
}
