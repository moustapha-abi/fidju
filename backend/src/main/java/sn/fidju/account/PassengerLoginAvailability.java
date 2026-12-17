package sn.fidju.account;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * Dit si la connexion du passager par code SMS est possible sur ce serveur : un émetteur de jetons existe, c'est-à-dire
 * que la clé de signature du ticket est réglée ({@link PassengerTicketConfiguration}, ADR 0086 : « clé absente : route
 * fermée »).
 *
 * <p>Lu par la sécurité du module ({@code sn.fidju.account.security}) pour garder la route {@code verifyOtp} fermée
 * ({@code 401 UNAUTHENTICATED}, avant toute lecture du corps et de la base) tant que la réponse est {@code false}. Ne
 * donne rien d'autre : ni la clé, ni un réglage voisin.
 */
@Component
public class PassengerLoginAvailability {

    private final ObjectProvider<PassengerTokenIssuer> issuers;

    PassengerLoginAvailability(ObjectProvider<PassengerTokenIssuer> issuers) {
        this.issuers = issuers;
    }

    /** Vrai si un émetteur de jetons du passager est configuré. */
    public boolean isTokenIssuerConfigured() {
        return issuers.getIfAvailable() != null;
    }
}
