package sn.fidju.account.security;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.time.Clock;
import java.util.Arrays;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Limite de débit des appels sans compte d'une opération : un compteur par adresse IP et un compteur global, chacun
 * avec son seuil et sa fenêtre fixe ({@link AnonymousAccessProperties.Limits}).
 *
 * <p>Tout est en mémoire et rien n'est écrit en base ni dans un journal : une adresse IP n'est gardée que le temps de sa
 * fenêtre. La table des adresses est bornée : les entrées dont la fenêtre est écoulée sont purgées (au plus une fois par
 * fenêtre, et aussitôt que la table atteint {@link #MAX_TRACKED_ADDRESSES}) ; si elle reste pleine, une adresse
 * nouvelle est refusée (refus par défaut) plutôt que d'agrandir la table. Le compteur global borne de toute façon le
 * rythme d'arrivée des adresses nouvelles.
 *
 * <p>Ordre des contrôles : l'adresse d'abord, puis le total. Un appel refusé pour son adresse ne consomme donc pas le
 * compteur global : une adresse abusive ne l'épuise pas au-delà de son propre seuil.
 *
 * <p>Une adresse IPv6 est comptée par préfixe de 64 bits (sous-réseau d'un abonné) : un abonné qui change d'adresse dans
 * son sous-réseau ne contourne pas son seuil.
 */
final class AnonymousRateLimiter {

    /** Nombre maximal d'adresses suivies en même temps. */
    static final int MAX_TRACKED_ADDRESSES = 50_000;

    /** Résultat d'un contrôle : admis, ou refusé avec le délai avant de pouvoir réessayer. */
    record Decision(boolean allowed, long retryAfterSeconds) {

        static final Decision ADMITTED = new Decision(true, 0);

        static Decision refusedFor(long millis) {
            return new Decision(false, Math.max(1, (millis + 999) / 1000));
        }
    }

    private final Clock clock;
    private final int perIpLimit;
    private final long perIpWindowMillis;
    private final int globalLimit;
    private final long globalWindowMillis;
    private final ConcurrentHashMap<String, Counter> byAddress = new ConcurrentHashMap<>();
    private final Counter global;
    private long nextPurgeMillis;

    AnonymousRateLimiter(Clock clock, AnonymousAccessProperties.Limits limits) {
        if (!limits.isComplete()) {
            throw new IllegalArgumentException("Limites incomplètes : le limiteur ne s'ouvre pas sans valeur.");
        }
        this.clock = clock;
        this.perIpLimit = limits.perIpLimit();
        this.perIpWindowMillis = limits.perIpWindow().toMillis();
        this.globalLimit = limits.globalLimit();
        this.globalWindowMillis = limits.globalWindow().toMillis();
        long now = clock.millis();
        this.global = new Counter(now);
        this.nextPurgeMillis = now + perIpWindowMillis;
    }

    /** Compte un appel venant de {@code remoteAddress} et dit s'il est admis. */
    Decision tryAcquire(String remoteAddress) {
        long now = clock.millis();
        String key = addressKey(remoteAddress);
        purgeIfDue(now);
        if (byAddress.size() >= MAX_TRACKED_ADDRESSES && !byAddress.containsKey(key)) {
            purgeExpired(now);
            if (byAddress.size() >= MAX_TRACKED_ADDRESSES) {
                return Decision.refusedFor(perIpWindowMillis);
            }
        }
        long[] retryMillis = new long[1];
        byAddress.compute(key, (k, counter) -> {
            Counter current = counter == null ? new Counter(now) : counter;
            retryMillis[0] = current.acquire(now, perIpLimit, perIpWindowMillis);
            return current;
        });
        if (retryMillis[0] > 0) {
            return Decision.refusedFor(retryMillis[0]);
        }
        long globalRetry = global.acquire(now, globalLimit, globalWindowMillis);
        return globalRetry > 0 ? Decision.refusedFor(globalRetry) : Decision.ADMITTED;
    }

    /** Nombre d'adresses suivies en ce moment (pour les tests). */
    int trackedAddresses() {
        return byAddress.size();
    }

    private synchronized void purgeIfDue(long now) {
        if (now >= nextPurgeMillis) {
            nextPurgeMillis = now + perIpWindowMillis;
            purgeExpired(now);
        }
    }

    private void purgeExpired(long now) {
        byAddress.entrySet().removeIf(entry -> entry.getValue().expired(now, perIpWindowMillis));
    }

    /**
     * Clé de comptage d'une adresse : l'adresse elle-même en IPv4, les 64 premiers bits en IPv6. Une chaîne qui n'est
     * pas une adresse littérale sert de clé telle quelle (une adresse littérale n'entraîne aucune résolution de nom).
     */
    static String addressKey(String remoteAddress) {
        if (remoteAddress == null || remoteAddress.isBlank()) {
            return "";
        }
        if (remoteAddress.indexOf(':') < 0) {
            return remoteAddress;
        }
        try {
            byte[] bytes = InetAddress.getByName(remoteAddress).getAddress();
            if (bytes.length == 16) {
                return "v6:" + Arrays.toString(Arrays.copyOf(bytes, 8));
            }
        } catch (UnknownHostException | SecurityException e) {
            // Adresse illisible : comptée telle quelle.
        }
        return remoteAddress;
    }

    /** Compteur à fenêtre fixe. */
    private static final class Counter {

        private long windowStartMillis;
        private int count;

        Counter(long now) {
            this.windowStartMillis = now;
        }

        /** Compte un appel : {@code 0} s'il est admis, sinon le délai en millisecondes avant la fin de la fenêtre. */
        synchronized long acquire(long now, int limit, long windowMillis) {
            if (now - windowStartMillis >= windowMillis) {
                windowStartMillis = now;
                count = 0;
            }
            if (count < limit) {
                count++;
                return 0;
            }
            return Math.max(1, windowStartMillis + windowMillis - now);
        }

        synchronized boolean expired(long now, long windowMillis) {
            return now - windowStartMillis >= windowMillis;
        }
    }
}
