package sn.fidju.payment;

import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Appelant à qui une réponse REST rend un paiement (schéma {@code Payment}), et ce qu'elle lui en montre.
 *
 * <p><strong>Motif d'écart</strong> ({@code Payment.discrepancyReason}, arbitrage du product owner titulaire du
 * 6 novembre 2026, question 40, contrat 3.5.0) : renseigné seulement pour le chauffeur auteur de l'encaissement (celui
 * de {@code recordedBy}), le gestionnaire de flotte ({@code FLEET_MANAGER}) et l'administrateur ({@code ADMIN}), quelle
 * que soit l'opération qui rend le paiement ({@code recordCashPayment}, et à venir {@code getPayment},
 * {@code listRidePayments}, {@code lastPayment} de {@code listUnpaidRides}). Pour le passager, l'opérateur, le support,
 * tout autre chauffeur et tout autre rôle, le champ est absent de la réponse. Les messages du sujet de la course n'ont
 * pas de lecteur : ils ne portent jamais le motif ({@link PaymentView#forRideTopic}).
 *
 * <p>Les autorités sont celles de Spring Security ({@code ROLE_*}), de même nom que les rôles du contrat
 * ({@code sn.fidju.account.Role#authority()}) ; le module Paiement ne dépend pas du module Comptes.
 *
 * @param userId {@code sub} du jeton de l'appelant
 * @param authorities autorités de l'appelant ({@code ROLE_*})
 */
record PaymentReader(UUID userId, Set<String> authorities) {

    static final String DRIVER_AUTHORITY = "ROLE_DRIVER";
    static final String FLEET_MANAGER_AUTHORITY = "ROLE_FLEET_MANAGER";
    static final String ADMIN_AUTHORITY = "ROLE_ADMIN";

    static final String OPERATOR_AUTHORITY = "ROLE_OPERATOR";
    static final String SUPPORT_AUTHORITY = "ROLE_SUPPORT";

    PaymentReader {
        Objects.requireNonNull(userId, "userId");
        authorities = Set.copyOf(authorities);
    }

    /**
     * Vrai si l'appelant porte l'un des rôles du back-office de {@code getRide} ({@code OPERATOR},
     * {@code FLEET_MANAGER}, {@code SUPPORT}) : la vue {@code Ride} de {@code listUnpaidRides} est la leur. Un
     * administrateur sans autre de ces rôles reçoit la vue sans le numéro du client
     * ({@link sn.fidju.ride.RideQueries.Viewer#ADMIN}).
     */
    boolean seesBackOfficeRide() {
        return authorities.contains(OPERATOR_AUTHORITY)
                || authorities.contains(FLEET_MANAGER_AUTHORITY)
                || authorities.contains(SUPPORT_AUTHORITY);
    }

    /** Vrai si l'appelant porte le rôle {@code SUPPORT} : son accès aux courses servies est journalisé. */
    boolean isSupport() {
        return authorities.contains(SUPPORT_AUTHORITY);
    }

    /**
     * Vrai si la réponse rend à cet appelant le motif d'écart du paiement : gestionnaire de flotte ou administrateur ;
     * ou chauffeur ({@code DRIVER}) qui est l'auteur de l'encaissement ({@code recordedBy}, enregistré avec le rôle
     * {@code DRIVER}). Un paiement sans auteur (action du système, paiement mobile) ne rend son motif qu'au gestionnaire
     * et à l'administrateur.
     */
    boolean seesDiscrepancyReason(StoredPayment payment) {
        if (authorities.contains(FLEET_MANAGER_AUTHORITY) || authorities.contains(ADMIN_AUTHORITY)) {
            return true;
        }
        return authorities.contains(DRIVER_AUTHORITY)
                && StoredPayment.DRIVER_ROLE.equals(payment.recordedByRole())
                && userId.equals(payment.recordedByUserId());
    }
}
