package sn.fidju.ride;

import java.util.Objects;

/**
 * Course d'un service, réduite à ce qu'il faut pour les compteurs du récapitulatif ({@link RideShiftStatistics}) :
 * origine, statut et statut du dernier paiement. Ni client, ni lieu, ni montant.
 *
 * @param paymentStatus statut du dernier paiement écrit sur la course ({@code PaymentStatus} du contrat), {@code null}
 *     sans paiement
 */
record ShiftRideLine(RideOrigin origin, RideStatus status, String paymentStatus) {

    ShiftRideLine {
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(status, "status");
    }
}
