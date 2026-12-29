package sn.fidju.payment;

import java.util.UUID;

/** Demande de paiement mobile contrôlée : la course et le moyen ({@code WAVE} ou {@code ORANGE_MONEY}). */
record MobileMoneyPaymentOrder(UUID rideId, PaymentMethod provider) {}
