package sn.fidju.ride;

import java.util.UUID;

/**
 * Corps {@code ManualAssignment} du contrat ({@code assignRideManually}), tel que reçu : contrôlé par
 * {@link RideRules#manualAssignment}.
 *
 * @param driverId chauffeur choisi par l'opérateur
 */
record ManualAssignmentRequest(UUID driverId) {}
