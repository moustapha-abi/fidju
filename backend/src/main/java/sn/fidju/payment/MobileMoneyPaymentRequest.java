package sn.fidju.payment;

import java.util.UUID;

/** Corps {@code MobileMoneyPaymentCreate} tel que reçu, avant contrôle. Aucun montant : il est fixé par le serveur. */
record MobileMoneyPaymentRequest(UUID rideId, String provider) {}
