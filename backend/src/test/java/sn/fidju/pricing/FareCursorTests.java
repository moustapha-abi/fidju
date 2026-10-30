package sn.fidju.pricing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Curseur opaque de l'historique du tarif, sans base. */
class FareCursorTests {

    private static final UUID ID = UUID.fromString("0190d0a0-0000-7000-8000-000000000001");
    private static final Instant FROM = Instant.parse("2026-10-30T09:15:00.123Z");

    @Test
    void cursorReadsBackItsKey() {
        String cursor = FareCursor.of(FROM, ID);

        assertThat(cursor).matches("[A-Za-z0-9_-]+");
        assertThat(FareCursor.read(cursor)).isEqualTo(new FareCursor.Key(FROM, ID));
    }

    @Test
    void absentOrEmptyCursorMeansFirstPage() {
        assertThat(FareCursor.read(null)).isNull();
        assertThat(FareCursor.read("")).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "pas un curseur !",
        "Zm9v",
        // v1:<identifiant>:ZG-001, curseur de la liste des véhicules.
        "djE6MDE5MGQwYTAtMDAwMC03MDAwLTgwMDAtMDAwMDAwMDAwMDAxOlpHLTAwMQ"
    })
    void unreadableOrForeignCursorIsRefused(String cursor) {
        assertInvalid(cursor);
    }

    @Test
    void cursorWithABadDateOrANonCanonicalIdIsRefused() {
        assertInvalid(encode("f1:" + ID + ":hier"));
        assertInvalid(encode("f1:" + ID.toString().toUpperCase() + ":" + FROM));
        assertInvalid(encode("f1:" + ID + ":"));
    }

    @Test
    void tooLongCursorIsRefused() {
        assertInvalid("A".repeat(FareCursor.MAX_LENGTH + 1));
    }

    private static String encode(String raw) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    private static void assertInvalid(String cursor) {
        assertThatThrownBy(() -> FareCursor.read(cursor))
                .isInstanceOfSatisfying(PricingException.class, e -> assertThat(e.field()).isEqualTo("cursor"));
    }
}
