package sn.fidju.account;

import java.time.Instant;
import java.util.UUID;

/**
 * Demande de code servie (schéma {@code OtpRequestCreated} du contrat). Ne contient aucun secret.
 *
 * @param otpRequestId identifiant de la demande, à renvoyer avec le code
 * @param expiresAt fin de validité du code
 * @param resendAvailableAt heure à partir de laquelle un nouveau code peut être demandé ; égale à l'heure de la
 *     demande quand aucun délai avant renvoi n'est paramétré
 */
public record OtpRequestCreated(UUID otpRequestId, Instant expiresAt, Instant resendAvailableAt) {}
