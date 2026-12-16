package sn.fidju.account.security;

import java.time.Clock;
import java.util.function.BooleanSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Admission des appels à {@code verifyOtp} (route publique) : limite par adresse IP, en mémoire, <b>indépendante</b> de
 * celle de {@code requestOtp} (son propre compteur et ses propres réglages, {@link PassengerLoginAccessProperties}).
 *
 * <p>La route n'est ouverte que si <b>les deux</b> conditions sont réunies : la limite par adresse est configurée, et un
 * émetteur de jetons du passager existe (clé de signature du ticket réglée, {@code issuerConfigured}). Sinon elle reste
 * fermée : {@code 401 UNAUTHENTICATED}, aucune lecture du corps ni de la base, code non consommé, rien compté. Un
 * avertissement nomme les propriétés de limite manquantes au démarrage.
 *
 * <p>Tout appel qui atteint la route est compté pour son adresse, refus compris. L'adresse est celle que voit le proxy
 * inverse de confiance ({@code getRemoteAddr}, même règle que {@code requestOtp}) ; elle n'est ni journalisée ni gardée
 * au-delà de la fenêtre.
 */
final class PassengerLoginAccess {

    private static final Logger LOG = LoggerFactory.getLogger(PassengerLoginAccess.class);

    private final AnonymousRateLimiter limiter;
    private final BooleanSupplier issuerConfigured;

    /**
     * @param issuerConfigured vrai si un émetteur de jetons du passager existe ; relu à chaque appel
     */
    PassengerLoginAccess(PassengerLoginAccessProperties properties, Clock clock, BooleanSupplier issuerConfigured) {
        this.issuerConfigured = issuerConfigured;
        this.limiter = properties.isComplete()
                ? AnonymousRateLimiter.perAddressOnly(clock, properties.perIpLimit(), properties.perIpWindow())
                : null;
        if (!properties.isComplete()) {
            LOG.warn(
                    "Route verifyOtp fermée : limite par adresse non configurée. Propriétés manquantes : {}. Les appels"
                            + " reçoivent 401 UNAUTHENTICATED.",
                    properties.missing());
        }
    }

    /** Vrai si la limite par adresse est configurée et qu'un émetteur de jetons existe : seule condition d'ouverture. */
    boolean isOpen() {
        return limiter != null && issuerConfigured.getAsBoolean();
    }

    /**
     * Compte un appel venant de {@code remoteAddress} et dit s'il est admis.
     *
     * @throws IllegalStateException si la route est fermée (le filtre vérifie {@link #isOpen} d'abord)
     */
    AnonymousRateLimiter.Decision admit(String remoteAddress) {
        if (limiter == null) {
            throw new IllegalStateException("Route verifyOtp fermée.");
        }
        return limiter.tryAcquire(remoteAddress);
    }
}
