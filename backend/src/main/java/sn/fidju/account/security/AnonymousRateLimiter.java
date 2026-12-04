package sn.fidju.account.security;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Limite de débit des appels sans compte d'une opération : un compteur par adresse IP et un compteur global, chacun
 * avec son seuil et sa fenêtre fixe ({@link AnonymousAccessProperties.Limits}).
 *
 * <p>Tout est en mémoire et rien n'est écrit en base ni dans un journal : une adresse IP n'est gardée que le temps de sa
 * fenêtre. La table des adresses est bornée : les entrées dont la fenêtre est écoulée sont purgées (au plus une fois par
 * fenêtre, et, quand la table atteint {@link #MAX_TRACKED_ADDRESSES}, par une purge forcée au plus une fois par
 * {@link #FORCED_PURGE_INTERVAL_MILLIS} millisecondes) ; si elle reste pleine, une adresse nouvelle est refusée (refus
 * par défaut) plutôt que d'agrandir la table. Le parcours de la table coûte cher : le limiter à une fois par seconde
 * empêche un attaquant qui varie ses adresses (un préfixe IPv6 entier) d'en faire un coût de calcul. Tant que le
 * compteur global est épuisé, aucune entrée d'adresse n'est créée : l'appel est refusé sans toucher à la table.
 *
 * <p>Ordre des contrôles : le compteur global est consulté sans être consommé, puis l'adresse, puis le total est
 * consommé. Un appel refusé pour son adresse ne consomme donc pas le compteur global : une adresse abusive ne l'épuise
 * pas au-delà de son propre seuil.
 *
 * <p>L'adresse est lue sans aucune résolution de nom. Une adresse IPv6 est comptée par préfixe de 64 bits (sous-réseau
 * d'un abonné) ; une adresse IPv4 écrite en IPv6 ({@code ::ffff:a.b.c.d}) est comptée comme l'adresse IPv4. Une valeur
 * qui n'est pas une adresse littérale reçoit une clé fixe commune.
 */
final class AnonymousRateLimiter {

    /** Nombre maximal d'adresses suivies en même temps. */
    static final int MAX_TRACKED_ADDRESSES = 50_000;

    /** Intervalle minimal, en millisecondes, entre deux purges forcées d'une table pleine. */
    static final long FORCED_PURGE_INTERVAL_MILLIS = 1000;

    /** Clé commune des valeurs qui ne sont pas des adresses littérales. */
    static final String UNREADABLE_ADDRESS_KEY = "illisible";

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
    /** Compteur global ; {@code null} pour un limiteur par adresse seulement ({@link #perAddressOnly}). */
    private final Counter global;
    private final AtomicLong purges = new AtomicLong();
    private long nextPurgeMillis;
    private long lastForcedPurgeMillis = Long.MIN_VALUE / 2;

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

    private AnonymousRateLimiter(Clock clock, int perIpLimit, Duration perIpWindow) {
        this.clock = clock;
        this.perIpLimit = perIpLimit;
        this.perIpWindowMillis = perIpWindow.toMillis();
        this.globalLimit = 0;
        this.globalWindowMillis = 0;
        this.global = null;
        this.nextPurgeMillis = clock.millis() + perIpWindowMillis;
    }

    /**
     * Limiteur par adresse seulement, sans compteur global : mêmes règles de table bornée, de purge et de clé d'adresse
     * que {@link #AnonymousRateLimiter(Clock, AnonymousAccessProperties.Limits)}. Sert à {@code requestOtp}, dont la
     * limite globale compte les SMS envoyés et non les appels ({@code OtpSmsBudget}).
     */
    static AnonymousRateLimiter perAddressOnly(Clock clock, int perIpLimit, Duration perIpWindow) {
        return new AnonymousRateLimiter(clock, perIpLimit, perIpWindow);
    }

    /** Compte un appel venant de {@code remoteAddress} et dit s'il est admis. */
    Decision tryAcquire(String remoteAddress) {
        long now = clock.millis();
        long globalRetry = global == null ? 0 : global.peek(now, globalLimit, globalWindowMillis);
        if (globalRetry > 0) {
            return Decision.refusedFor(globalRetry);
        }
        String key = addressKey(remoteAddress);
        purgeIfDue(now);
        if (byAddress.size() >= MAX_TRACKED_ADDRESSES && !byAddress.containsKey(key)) {
            forcePurgeIfAllowed(now);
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
        if (global == null) {
            return Decision.ADMITTED;
        }
        globalRetry = global.acquire(now, globalLimit, globalWindowMillis);
        return globalRetry > 0 ? Decision.refusedFor(globalRetry) : Decision.ADMITTED;
    }

    /** Nombre d'adresses suivies en ce moment (pour les tests). */
    int trackedAddresses() {
        return byAddress.size();
    }

    /** Nombre de parcours de la table faits pour purger les entrées expirées (pour les tests). */
    long purgeCount() {
        return purges.get();
    }

    private synchronized void purgeIfDue(long now) {
        if (now >= nextPurgeMillis) {
            nextPurgeMillis = now + perIpWindowMillis;
            purgeExpired(now);
        }
    }

    private synchronized void forcePurgeIfAllowed(long now) {
        if (now - lastForcedPurgeMillis >= FORCED_PURGE_INTERVAL_MILLIS) {
            lastForcedPurgeMillis = now;
            purgeExpired(now);
        }
    }

    private void purgeExpired(long now) {
        purges.incrementAndGet();
        byAddress.entrySet().removeIf(entry -> entry.getValue().expired(now, perIpWindowMillis));
    }

    /**
     * Clé de comptage d'une adresse : l'adresse en IPv4 (et en IPv4 écrite en IPv6, {@code ::ffff:a.b.c.d}), les 64
     * premiers bits en IPv6, {@link #UNREADABLE_ADDRESS_KEY} pour toute valeur qui n'est pas une adresse littérale.
     * Aucune résolution de nom n'est faite : l'adresse est lue à la main.
     */
    static String addressKey(String remoteAddress) {
        if (remoteAddress == null) {
            return UNREADABLE_ADDRESS_KEY;
        }
        String address = remoteAddress.trim();
        int[] v4 = parseIpv4(address);
        if (v4 != null) {
            return ipv4Key(v4);
        }
        int[] groups = parseIpv6(address);
        if (groups == null) {
            return UNREADABLE_ADDRESS_KEY;
        }
        boolean mapped = groups[0] == 0 && groups[1] == 0 && groups[2] == 0 && groups[3] == 0 && groups[4] == 0
                && groups[5] == 0xFFFF;
        if (mapped) {
            return ipv4Key(new int[] {groups[6] >> 8, groups[6] & 0xFF, groups[7] >> 8, groups[7] & 0xFF});
        }
        return String.format("v6:%x:%x:%x:%x", groups[0], groups[1], groups[2], groups[3]);
    }

    private static String ipv4Key(int[] parts) {
        return parts[0] + "." + parts[1] + "." + parts[2] + "." + parts[3];
    }

    /** Quatre nombres décimaux de 0 à 255 séparés par des points, ou {@code null}. */
    private static int[] parseIpv4(String text) {
        String[] parts = text.split("\\.", -1);
        if (parts.length != 4) {
            return null;
        }
        int[] out = new int[4];
        for (int i = 0; i < 4; i++) {
            String part = parts[i];
            if (part.isEmpty() || part.length() > 3) {
                return null;
            }
            int value = 0;
            for (int k = 0; k < part.length(); k++) {
                char c = part.charAt(k);
                if (c < '0' || c > '9') {
                    return null;
                }
                value = value * 10 + (c - '0');
            }
            if (value > 255) {
                return null;
            }
            out[i] = value;
        }
        return out;
    }

    /** Huit groupes de 16 bits d'une adresse IPv6 littérale ({@code ::} et IPv4 finale admis), ou {@code null}. */
    private static int[] parseIpv6(String text) {
        String address = text;
        int zone = address.indexOf('%');
        if (zone >= 0) {
            address = address.substring(0, zone);
        }
        if (address.indexOf(':') < 0) {
            return null;
        }
        int compression = address.indexOf("::");
        if (compression >= 0 && address.indexOf("::", compression + 1) >= 0) {
            return null;
        }
        String head = compression >= 0 ? address.substring(0, compression) : address;
        String tail = compression >= 0 ? address.substring(compression + 2) : "";
        List<Integer> before = groupsOf(head, compression < 0);
        List<Integer> after = groupsOf(tail, true);
        if (before == null || after == null) {
            return null;
        }
        int total = before.size() + after.size();
        if (compression < 0 ? total != 8 : total > 7) {
            return null;
        }
        int[] out = new int[8];
        for (int i = 0; i < before.size(); i++) {
            out[i] = before.get(i);
        }
        for (int i = 0; i < after.size(); i++) {
            out[8 - after.size() + i] = after.get(i);
        }
        return out;
    }

    /** Groupes d'une partie d'adresse IPv6 ; {@code ipv4Allowed} admet une IPv4 en dernier élément. */
    private static List<Integer> groupsOf(String part, boolean ipv4Allowed) {
        List<Integer> groups = new ArrayList<>();
        if (part.isEmpty()) {
            return groups;
        }
        String[] tokens = part.split(":", -1);
        for (int i = 0; i < tokens.length; i++) {
            String token = tokens[i];
            if (token.indexOf('.') >= 0) {
                int[] v4 = ipv4Allowed && i == tokens.length - 1 ? parseIpv4(token) : null;
                if (v4 == null) {
                    return null;
                }
                groups.add(v4[0] << 8 | v4[1]);
                groups.add(v4[2] << 8 | v4[3]);
                continue;
            }
            if (token.isEmpty() || token.length() > 4) {
                return null;
            }
            int value = 0;
            for (int k = 0; k < token.length(); k++) {
                int digit = hexDigit(token.charAt(k));
                if (digit < 0) {
                    return null;
                }
                value = value * 16 + digit;
            }
            groups.add(value);
        }
        return groups;
    }

    private static int hexDigit(char c) {
        if (c >= '0' && c <= '9') {
            return c - '0';
        }
        if (c >= 'a' && c <= 'f') {
            return c - 'a' + 10;
        }
        if (c >= 'A' && c <= 'F') {
            return c - 'A' + 10;
        }
        return -1;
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

        /** Comme {@link #acquire} sans compter l'appel : {@code 0} s'il serait admis, sinon le délai en ms. */
        synchronized long peek(long now, int limit, long windowMillis) {
            if (now - windowStartMillis >= windowMillis) {
                return 0;
            }
            return count < limit ? 0 : Math.max(1, windowStartMillis + windowMillis - now);
        }

        synchronized boolean expired(long now, long windowMillis) {
            return now - windowStartMillis >= windowMillis;
        }
    }
}
