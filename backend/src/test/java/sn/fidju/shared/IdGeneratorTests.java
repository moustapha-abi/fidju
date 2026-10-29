package sn.fidju.shared;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;

/** UUID version 7 croissants (ADR 0015, conséquences : « génération d'UUID v7 croissants »). */
class IdGeneratorTests {

    private final IdGenerator generator = new IdGenerator();

    @Test
    void generatesVersion7RfcVariantIdentifiers() {
        UUID id = generator.newId();

        assertThat(id.version()).isEqualTo(7);
        assertThat(id.variant()).isEqualTo(2);
        assertThat(id.toString()).matches("[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}");
    }

    @Test
    void embedsTheCurrentTimeInMilliseconds() {
        Instant before = Instant.now();
        UUID id = generator.newId();
        Instant after = Instant.now();

        Instant embedded = Instant.ofEpochMilli(id.getMostSignificantBits() >>> 16);
        assertThat(embedded).isBetween(before.minus(Duration.ofMillis(1)), after.plus(Duration.ofMillis(1)));
    }

    @Test
    void identifiersStrictlyIncreaseEvenWithinTheSameMillisecond() {
        List<String> ids = new ArrayList<>();
        for (int i = 0; i < 10_000; i++) {
            ids.add(generator.newId().toString());
        }

        // La forme canonique en minuscules se trie comme les 128 bits non signés.
        for (int i = 1; i < ids.size(); i++) {
            assertThat(ids.get(i)).isGreaterThan(ids.get(i - 1));
        }
    }

    @Test
    void identifiersStayUniqueAcrossThreads() throws Exception {
        Set<UUID> ids = ConcurrentHashMap.newKeySet();
        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            List<Future<?>> tasks = new ArrayList<>();
            for (int t = 0; t < 4; t++) {
                tasks.add(pool.submit(() -> {
                    for (int i = 0; i < 5_000; i++) {
                        ids.add(generator.newId());
                    }
                }));
            }
            for (Future<?> task : tasks) {
                task.get();
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(ids).hasSize(20_000);
    }
}
