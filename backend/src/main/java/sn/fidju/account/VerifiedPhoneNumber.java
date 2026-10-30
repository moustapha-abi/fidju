package sn.fidju.account;

import java.util.Objects;
import java.util.UUID;
import sn.fidju.shared.PhoneNumber;

/**
 * Vérification réussie : le code de la demande était correct et vient d'être consommé. La partie 3 de L1-ACC-01 s'en
 * sert pour créer le compte passager et obtenir ses jetons Keycloak.
 *
 * <p>{@link #toString()} montre le numéro masqué ({@link PhoneNumber#toString()}).
 *
 * @param phoneNumber numéro dont la possession vient d'être prouvée
 * @param otpRequestId demande consommée
 */
public record VerifiedPhoneNumber(PhoneNumber phoneNumber, UUID otpRequestId) {

    public VerifiedPhoneNumber {
        Objects.requireNonNull(phoneNumber, "phoneNumber");
        Objects.requireNonNull(otpRequestId, "otpRequestId");
    }
}
