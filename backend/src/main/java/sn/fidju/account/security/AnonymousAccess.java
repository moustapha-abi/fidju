package sn.fidju.account.security;

import java.time.Clock;
import java.util.EnumMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Accès sans compte aux deux opérations ouvertes ({@link AnonymousOperation}) : un limiteur de débit par opération
 * ({@link AnonymousRateLimiter}), construit seulement si les seuils et les fenêtres de l'opération sont tous configurés
 * ({@link AnonymousAccessProperties}). Sans limiteur, l'opération reste fermée aux appels sans jeton.
 *
 * <p>Au démarrage, chaque opération fermée est signalée par un avertissement qui nomme les propriétés manquantes.
 * Aucune adresse IP n'est écrite dans un journal.
 */
final class AnonymousAccess {

    private static final Logger LOG = LoggerFactory.getLogger(AnonymousAccess.class);

    private final Map<AnonymousOperation, AnonymousRateLimiter> limiters = new EnumMap<>(AnonymousOperation.class);

    AnonymousAccess(AnonymousAccessProperties properties, Clock clock) {
        for (AnonymousOperation operation : AnonymousOperation.values()) {
            AnonymousAccessProperties.Limits limits = properties.of(operation);
            if (limits.isComplete()) {
                limiters.put(operation, new AnonymousRateLimiter(clock, limits));
            } else {
                LOG.warn(
                        "Accès sans compte à {} fermé : limite de débit non configurée ({}). Propriétés manquantes :"
                                + " {}. Les appels sans jeton reçoivent 401 UNAUTHENTICATED.",
                        operation.operationId(),
                        AnonymousAccessProperties.prefix(operation),
                        limits.missing());
            }
        }
    }

    /** Vrai si la limite de débit de l'opération est configurée, seule condition pour admettre un appel sans jeton. */
    boolean isOpen(AnonymousOperation operation) {
        return limiters.containsKey(operation);
    }

    /**
     * Compte un appel sans jeton et dit s'il est admis.
     *
     * @throws IllegalStateException si l'opération est fermée (le filtre vérifie {@link #isOpen} d'abord)
     */
    AnonymousRateLimiter.Decision admit(AnonymousOperation operation, String remoteAddress) {
        AnonymousRateLimiter limiter = limiters.get(operation);
        if (limiter == null) {
            throw new IllegalStateException("Accès sans compte fermé pour " + operation.operationId());
        }
        return limiter.tryAcquire(remoteAddress);
    }
}
