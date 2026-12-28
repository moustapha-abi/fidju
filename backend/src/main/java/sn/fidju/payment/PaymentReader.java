package sn.fidju.payment;

import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import sn.fidju.ride.RideQueries;
import sn.fidju.shared.PassengerAccountMask;

/**
 * Appelant à qui une réponse REST rend un paiement (schéma {@code Payment}), et ce qu'elle lui en montre.
 *
 * <p><strong>Motif d'écart</strong> ({@code Payment.discrepancyReason}, arbitrage du product owner titulaire du
 * 6 novembre 2026, question 40, contrat 3.5.0) : renseigné seulement pour le chauffeur auteur de l'encaissement (celui
 * de {@code recordedBy}), le gestionnaire de flotte ({@code FLEET_MANAGER}) et l'administrateur ({@code ADMIN}), quelle
 * que soit l'opération qui rend le paiement ({@code recordCashPayment}, {@code getPayment},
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

    static final String SUPPORT_AUTHORITY = "ROLE_SUPPORT";

    PaymentReader {
        Objects.requireNonNull(userId, "userId");
        authorities = Set.copyOf(authorities);
    }

    static final String PASSENGER_AUTHORITY = "ROLE_PASSENGER";

    /** Autorités du back-office : leurs porteurs consultent les paiements de toutes les courses. */
    private static final Set<String> BACK_OFFICE_AUTHORITIES =
            Set.of("ROLE_OPERATOR", FLEET_MANAGER_AUTHORITY, SUPPORT_AUTHORITY, ADMIN_AUTHORITY);

    /**
     * Vrai si l'appelant peut consulter les paiements de cette course ({@code getPayment}, {@code listRidePayments}) :
     * le back-office ({@code OPERATOR}, {@code FLEET_MANAGER}, {@code SUPPORT}, {@code ADMIN}) pour toute course ; le
     * chauffeur attribué à la course, depuis la tablette du véhicule de la course (règle « Tablette appelante » du
     * contrat) ; le passager de la course. Sinon la course et ses paiements sont traités comme inconnus.
     *
     * @param callingVehicleId véhicule de la tablette appelante, {@code null} sans tablette associée
     */
    boolean canSeePaymentsOf(RideQueries.RideParties ride, UUID callingVehicleId) {
        if (authorities.stream().anyMatch(BACK_OFFICE_AUTHORITIES::contains)) {
            return true;
        }
        if (authorities.contains(DRIVER_AUTHORITY)
                && userId.equals(ride.driverId())
                && callingVehicleId != null
                && callingVehicleId.equals(ride.vehicleId())) {
            return true;
        }
        return authorities.contains(PASSENGER_AUTHORITY) && userId.equals(ride.passengerId());
    }

    /**
     * Vrai si l'appelant peut consulter le reçu d'une course ({@code getRideReceipt}, {@code x-roles:
     * [PASSENGER, OPERATOR, SUPPORT]}) : l'opérateur et le support pour toute course ; le passager pour la sienne. Plus
     * étroit que {@link #canSeePaymentsOf} : ni chauffeur, ni gestionnaire de flotte, ni administrateur.
     *
     * @param ridePassengerId compte du passager de la course, {@code null} sans compte
     */
    boolean canSeeReceiptOf(UUID ridePassengerId) {
        if (authorities.contains("ROLE_OPERATOR") || authorities.contains(SUPPORT_AUTHORITY)) {
            return true;
        }
        return authorities.contains(PASSENGER_AUTHORITY) && userId.equals(ridePassengerId);
    }

    static final String PASSENGER_ROLE = "PASSENGER";

    private static final String ROLE_PREFIX = "ROLE_";

    /**
     * Vrai si l'appelant porte le rôle {@code DRIVER}, même avec un rôle du back-office (option A) : il ne reçoit
     * jamais l'identifiant du compte d'un passager (ADR 0069, décision 3 ; contrat 3.15.0).
     */
    boolean hidesPassengerAccount() {
        return PassengerAccountMask.appliesTo(authorities.stream()
                .map(authority -> authority.startsWith(ROLE_PREFIX) ? authority.substring(ROLE_PREFIX.length()) : authority)
                .collect(Collectors.toUnmodifiableSet()));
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

    /**
     * Vrai si la lecture de ce paiement par cet appelant laisse une ligne dans la trace des lectures du motif (ADR 0063,
     * décision 18) : le motif est non nul, rendu à l'appelant, et l'appelant est gestionnaire de flotte ou
     * administrateur. Le chauffeur auteur n'est pas tracé (sa propre donnée) ; les autres rôles ne reçoivent pas le
     * motif.
     */
    boolean discrepancyReasonIsTraced(StoredPayment payment) {
        return payment.discrepancyReason() != null
                && (authorities.contains(FLEET_MANAGER_AUTHORITY) || authorities.contains(ADMIN_AUTHORITY))
                && seesDiscrepancyReason(payment);
    }
}
