package sn.fidju.account.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/**
 * Limiteur de débit des appels sans compte, sans Spring, avec une horloge que le test avance à la main. Les adresses
 * sont des adresses de documentation (RFC 5737 et RFC 3849) : elles ne désignent personne.
 */
class AnonymousRateLimiterTests {

    private static final String ADDRESS = "203.0.113.7";
    private static final String OTHER_ADDRESS = "203.0.113.8";

    private final TestClock clock = new TestClock(Instant.parse("2026-11-21T10:00:00Z"));

    private AnonymousRateLimiter limiter(int perIpLimit, Duration perIpWindow, int globalLimit, Duration globalWindow) {
        return new AnonymousRateLimiter(
                clock, new AnonymousAccessProperties.Limits(perIpLimit, perIpWindow, globalLimit, globalWindow));
    }

    @Test
    void anAddressIsAdmittedUpToItsThresholdThenRefusedWithTheTimeLeftInTheWindow() {
        AnonymousRateLimiter limiter = limiter(3, Duration.ofMinutes(1), 1000, Duration.ofMinutes(1));
        for (int i = 0; i < 3; i++) {
            assertThat(limiter.tryAcquire(ADDRESS).allowed()).as("appel %d", i + 1).isTrue();
        }
        clock.advance(Duration.ofSeconds(20));
        AnonymousRateLimiter.Decision refused = limiter.tryAcquire(ADDRESS);
        assertThat(refused.allowed()).isFalse();
        assertThat(refused.retryAfterSeconds()).isEqualTo(40);
    }

    @Test
    void theRetryDelayIsRoundedUpToWholeSecondsAndIsAtLeastOne() {
        AnonymousRateLimiter limiter = limiter(1, Duration.ofSeconds(10), 1000, Duration.ofMinutes(1));
        assertThat(limiter.tryAcquire(ADDRESS).allowed()).isTrue();
        clock.advance(Duration.ofMillis(1500));
        assertThat(limiter.tryAcquire(ADDRESS).retryAfterSeconds()).isEqualTo(9);
        clock.advance(Duration.ofMillis(8499));
        assertThat(limiter.tryAcquire(ADDRESS).retryAfterSeconds()).isEqualTo(1);
    }

    @Test
    void theCounterRestartsWhenTheWindowHasPassed() {
        AnonymousRateLimiter limiter = limiter(1, Duration.ofMinutes(1), 1000, Duration.ofMinutes(1));
        assertThat(limiter.tryAcquire(ADDRESS).allowed()).isTrue();
        assertThat(limiter.tryAcquire(ADDRESS).allowed()).isFalse();
        clock.advance(Duration.ofMinutes(1));
        assertThat(limiter.tryAcquire(ADDRESS).allowed()).isTrue();
    }

    @Test
    void eachAddressHasItsOwnCounter() {
        AnonymousRateLimiter limiter = limiter(1, Duration.ofMinutes(1), 1000, Duration.ofMinutes(1));
        assertThat(limiter.tryAcquire(ADDRESS).allowed()).isTrue();
        assertThat(limiter.tryAcquire(ADDRESS).allowed()).isFalse();
        assertThat(limiter.tryAcquire(OTHER_ADDRESS).allowed()).isTrue();
    }

    @Test
    void theGlobalCounterRefusesAllAddressesOnceItsThresholdIsReached() {
        AnonymousRateLimiter limiter = limiter(10, Duration.ofMinutes(1), 3, Duration.ofMinutes(5));
        assertThat(limiter.tryAcquire("203.0.113.1").allowed()).isTrue();
        assertThat(limiter.tryAcquire("203.0.113.2").allowed()).isTrue();
        assertThat(limiter.tryAcquire("203.0.113.3").allowed()).isTrue();
        clock.advance(Duration.ofMinutes(1));
        AnonymousRateLimiter.Decision refused = limiter.tryAcquire("203.0.113.4");
        assertThat(refused.allowed()).isFalse();
        assertThat(refused.retryAfterSeconds()).isEqualTo(240);
        clock.advance(Duration.ofMinutes(4));
        assertThat(limiter.tryAcquire("203.0.113.4").allowed()).isTrue();
    }

    @Test
    void aCallRefusedForItsAddressDoesNotConsumeTheGlobalCounter() {
        AnonymousRateLimiter limiter = limiter(1, Duration.ofMinutes(1), 2, Duration.ofMinutes(1));
        assertThat(limiter.tryAcquire(ADDRESS).allowed()).isTrue();
        for (int i = 0; i < 10; i++) {
            assertThat(limiter.tryAcquire(ADDRESS).allowed()).isFalse();
        }
        assertThat(limiter.tryAcquire(OTHER_ADDRESS).allowed()).isTrue();
    }

    @Test
    void expiredAddressesArePurgedSoTheTableStaysBounded() {
        AnonymousRateLimiter limiter = limiter(5, Duration.ofMinutes(1), 1_000_000, Duration.ofMinutes(1));
        for (int i = 0; i < 100; i++) {
            limiter.tryAcquire("198.51.100." + i);
        }
        assertThat(limiter.trackedAddresses()).isEqualTo(100);
        clock.advance(Duration.ofMinutes(2));
        limiter.tryAcquire(ADDRESS);
        assertThat(limiter.trackedAddresses()).isEqualTo(1);
    }

    @Test
    void aFullTableRefusesNewAddressesUntilEntriesExpireButKeepsServingKnownOnes() {
        AnonymousRateLimiter limiter =
                limiter(100, Duration.ofMinutes(10), Integer.MAX_VALUE, Duration.ofMinutes(10));
        for (int i = 0; i < AnonymousRateLimiter.MAX_TRACKED_ADDRESSES; i++) {
            assertThat(limiter.tryAcquire(syntheticAddress(i)).allowed()).isTrue();
        }
        assertThat(limiter.trackedAddresses()).isEqualTo(AnonymousRateLimiter.MAX_TRACKED_ADDRESSES);

        AnonymousRateLimiter.Decision refused = limiter.tryAcquire("203.0.113.250");
        assertThat(refused.allowed()).isFalse();
        assertThat(refused.retryAfterSeconds()).isEqualTo(600);
        assertThat(limiter.trackedAddresses()).isEqualTo(AnonymousRateLimiter.MAX_TRACKED_ADDRESSES);
        // Une adresse déjà suivie reste servie.
        assertThat(limiter.tryAcquire(syntheticAddress(0)).allowed()).isTrue();

        clock.advance(Duration.ofMinutes(10));
        assertThat(limiter.tryAcquire("203.0.113.250").allowed()).isTrue();
        assertThat(limiter.trackedAddresses()).isEqualTo(1);
    }

    @Test
    void anIpv6AddressIsCountedByItsSixtyFourBitPrefix() {
        AnonymousRateLimiter limiter = limiter(1, Duration.ofMinutes(1), 1000, Duration.ofMinutes(1));
        assertThat(limiter.tryAcquire("2001:db8:1:2::1").allowed()).isTrue();
        assertThat(limiter.tryAcquire("2001:db8:1:2:aaaa:bbbb:cccc:dddd").allowed()).isFalse();
        assertThat(limiter.tryAcquire("2001:db8:1:3::1").allowed()).isTrue();
    }

    @Test
    void addressKeyKeepsIpv4AndSharesAFixedKeyForUnreadableValues() {
        assertThat(AnonymousRateLimiter.addressKey(ADDRESS)).isEqualTo(ADDRESS);
        assertThat(AnonymousRateLimiter.addressKey("2001:db8:1:2::1"))
                .isEqualTo(AnonymousRateLimiter.addressKey("2001:db8:1:2::ffff"))
                .isEqualTo(AnonymousRateLimiter.addressKey("2001:DB8:1:2:0:0:0:0"));
        for (String unreadable : new String[] {
            null, "", " ", "pas-une-adresse", "a:b.example.com", "gateway:80", "1.2.3", "1.2.3.256", "1.2.3.4.5",
            "2001:db8::1::2", "2001:db8:1:2:3:4:5:6:7", "12345::1", ":::", "1:2:3:4:5:6:7:8:9", "fe80::1.2.3"
        }) {
            assertThat(AnonymousRateLimiter.addressKey(unreadable))
                    .as("valeur %s", unreadable)
                    .isEqualTo(AnonymousRateLimiter.UNREADABLE_ADDRESS_KEY);
        }
    }

    @Test
    void anIpv4AddressWrittenAsIpv6IsCountedAsTheIpv4Address() {
        assertThat(AnonymousRateLimiter.addressKey("::ffff:203.0.113.7")).isEqualTo(ADDRESS);
        assertThat(AnonymousRateLimiter.addressKey("::ffff:cb00:7107")).isEqualTo(ADDRESS);
        AnonymousRateLimiter limiter = limiter(1, Duration.ofMinutes(1), 1000, Duration.ofMinutes(1));
        assertThat(limiter.tryAcquire(ADDRESS).allowed()).isTrue();
        assertThat(limiter.tryAcquire("::ffff:203.0.113.7").allowed()).isFalse();
    }

    @Test
    void theForcedPurgeOfAFullTableRunsAtMostOncePerSecond() {
        AnonymousRateLimiter limiter =
                limiter(100, Duration.ofMinutes(10), Integer.MAX_VALUE, Duration.ofMinutes(10));
        for (int i = 0; i < AnonymousRateLimiter.MAX_TRACKED_ADDRESSES; i++) {
            limiter.tryAcquire(syntheticAddress(i));
        }
        long before = limiter.purgeCount();
        for (int i = 0; i < 1000; i++) {
            assertThat(limiter.tryAcquire("2001:db8:1:" + i + "::1").allowed()).isFalse();
        }
        assertThat(limiter.purgeCount() - before).isEqualTo(1);
        clock.advance(Duration.ofMillis(AnonymousRateLimiter.FORCED_PURGE_INTERVAL_MILLIS));
        assertThat(limiter.tryAcquire("2001:db8:2::1").allowed()).isFalse();
        assertThat(limiter.purgeCount() - before).isEqualTo(2);
    }

    @Test
    void noAddressEntryIsCreatedWhileTheGlobalCounterIsExhausted() {
        AnonymousRateLimiter limiter = limiter(10, Duration.ofMinutes(1), 1, Duration.ofMinutes(5));
        assertThat(limiter.tryAcquire(ADDRESS).allowed()).isTrue();
        assertThat(limiter.trackedAddresses()).isEqualTo(1);
        for (int i = 0; i < 100; i++) {
            assertThat(limiter.tryAcquire("198.51.100." + i).allowed()).isFalse();
        }
        assertThat(limiter.trackedAddresses()).isEqualTo(1);
    }

    @Test
    void incompleteLimitsDoNotBuildALimiter() {
        assertThatThrownBy(() -> new AnonymousRateLimiter(clock, AnonymousAccessProperties.Limits.EMPTY))
                .isInstanceOf(IllegalArgumentException.class);
    }

    /** Adresse IPv4 distincte pour chaque rang, dans la plage 10.0.0.0/8 (jamais routée). */
    private static String syntheticAddress(int index) {
        return "10." + (index >> 16 & 0xFF) + "." + (index >> 8 & 0xFF) + "." + (index & 0xFF);
    }

    /** Horloge de test, en UTC, que le test avance à la main. */
    static final class TestClock extends Clock {

        private final AtomicReference<Instant> now;

        TestClock(Instant start) {
            this.now = new AtomicReference<>(start);
        }

        void advance(Duration duration) {
            now.updateAndGet(current -> current.plus(duration));
        }

        @Override
        public Instant instant() {
            return now.get();
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }
    }
}
