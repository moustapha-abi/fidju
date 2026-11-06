/**
 * Module Paiement : espèces, Wave, Orange Money, webhooks.
 *
 * <p>L1-PAY-01, partie 1 : encaissement en espèces d'une course {@code TERMINEE} par le chauffeur attribué
 * ({@code POST /api/v1/payments/cash}, {@code recordCashPayment}). Le paiement est écrit au statut {@code SUCCEEDED}
 * (table {@code payments}, migration V21) et la course passe à {@code PAYEE} dans la même transaction, par l'API
 * publique du module Courses ({@link sn.fidju.ride.RidePaymentUpdates}), conformément à
 * {@code docs/conception/evenements-modules.md}, section 3.8. Contrôleur, service, dépôt, règles, idempotence et corps
 * de requête et de réponse restent en visibilité package.
 *
 * <p>Pas encore : contrôle et recalcul de la remise de caisse du service ({@code CashHandovers} du module Chauffeurs,
 * {@code 409 CASH_HANDOVER_ALREADY_VALIDATED}, L1-DRV-02), annulation du paiement mobile {@code PENDING} de la course
 * (L1-PAY-02 : aucun paiement mobile n'existe encore), lecture des paiements ({@code getPayment},
 * {@code listRidePayments}), courses non payées, paiement Wave, webhooks, remboursements, reçus, messages WebSocket.
 *
 * <p>Dépend du module Courses par son API publique ({@link sn.fidju.ride.RidePaymentUpdates},
 * {@link sn.fidju.ride.RideStatus}) et du paquet technique partagé ({@link sn.fidju.shared.CallingTablet},
 * {@link sn.fidju.shared.IdGenerator}). La dépendance au module Chauffeurs prévue par {@code evenements-modules.md}
 * (section 2) viendra avec la remise de caisse.
 */
@ApplicationModule(displayName = "Paiement", allowedDependencies = {"shared", "ride"})
package sn.fidju.payment;

import org.springframework.modulith.ApplicationModule;
