package sn.fidju.account.security;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Admission des appels à {@code requestOtp} (route publique) : limite par adresse IP, en mémoire. La route n'est ouverte
 * que si la limite par adresse ({@link OtpRequestAccessProperties}) et la limite globale de SMS (paramètres du code
 * SMS, fournis par {@code globalLimitMissing}) sont toutes deux configurées ; sinon elle reste fermée et un avertissement
 * nomme les propriétés manquantes au démarrage.
 *
 * <p>Tout appel qui atteint la route est compté pour son adresse, rejeux et refus compris (contrat : un rejeu compte
 * dans la limite par adresse). L'adresse est celle que voit le proxy inverse de confiance
 * ({@code getRemoteAddr}) ; elle n'est ni journalisée ni gardée au-delà de la fenêtre.
 */
final class OtpRequestAccess {

    private static final Logger LOG = LoggerFactory.getLogger(OtpRequestAccess.class);

    private final AnonymousRateLimiter limiter;
    private final Supplier<List<String>> globalLimitMissing;

    /**
     * @param globalLimitMissing propriétés de la limite globale de SMS qui manquent (vide : configurée) ; relue à chaque
     *     appel
     */
    OtpRequestAccess(OtpRequestAccessProperties properties, Clock clock, Supplier<List<String>> globalLimitMissing) {
        this.globalLimitMissing = globalLimitMissing;
        this.limiter = properties.isComplete()
                ? AnonymousRateLimiter.perAddressOnly(clock, properties.perIpLimit(), properties.perIpWindow())
                : null;
        List<String> missing = new ArrayList<>(properties.missing());
        missing.addAll(globalLimitMissing.get());
        if (!missing.isEmpty()) {
            LOG.warn(
                    "Route requestOtp fermée : limites non configurées. Propriétés manquantes : {}. Les appels"
                            + " reçoivent 401 UNAUTHENTICATED.",
                    missing);
        }
    }

    /** Vrai si la limite par adresse et la limite globale de SMS sont configurées : seule condition d'ouverture. */
    boolean isOpen() {
        return limiter != null && globalLimitMissing.get().isEmpty();
    }

    /**
     * Compte un appel venant de {@code remoteAddress} et dit s'il est admis.
     *
     * @throws IllegalStateException si la route est fermée (le filtre vérifie {@link #isOpen} d'abord)
     */
    AnonymousRateLimiter.Decision admit(String remoteAddress) {
        if (limiter == null) {
            throw new IllegalStateException("Route requestOtp fermée.");
        }
        return limiter.tryAcquire(remoteAddress);
    }
}
