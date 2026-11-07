package sn.fidju.ride;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Curseur opaque du journal d'une course ({@code listRideEvents}). */
class RideEventCursorTests {

    private static final UUID RIDE = UUID.fromString("01a1aa0a-d8c0-7828-ab21-e1dc89ba3289");
    private static final UUID OTHER_RIDE = UUID.fromString("01a1aa0a-d8c0-7828-ab21-e1dc89ba3290");

    @Test
    void cursorCarriesOnlyTheRideAndTheRankOfTheLastEvent() {
        String cursor = RideCursor.ofEvents(RIDE, 7);

        assertThat(cursor).matches("[A-Za-z0-9_-]+").hasSizeLessThanOrEqualTo(RideCursor.MAX_LENGTH);
        assertThat(decode(cursor)).isEqualTo("e1:" + RIDE + ":7");
        assertThat(RideCursor.readEvents(cursor, RIDE)).isEqualTo(7L);
        assertThat(RideCursor.readEvents(RideCursor.ofEvents(RIDE, Long.MAX_VALUE), RIDE)).isEqualTo(Long.MAX_VALUE);
    }

    @Test
    void missingOrEmptyCursorMeansFirstPage() {
        assertThat(RideCursor.readEvents(null, RIDE)).isNull();
        assertThat(RideCursor.readEvents("", RIDE)).isNull();
    }

    @Test
    void cursorOfAnotherRideIsRefused() {
        expectInvalid(() -> RideCursor.readEvents(RideCursor.ofEvents(OTHER_RIDE, 2), RIDE));
    }

    @Test
    void cursorOfAnotherListIsRefused() {
        Instant createdAt = Instant.parse("2026-10-30T08:00:00Z");
        expectInvalid(() -> RideCursor.readEvents(RideCursor.of(createdAt, RIDE), RIDE));
        expectInvalid(() -> RideCursor.readEvents(RideCursor.ofUnassigned(createdAt, RIDE), RIDE));
        expectInvalid(() -> RideCursor.readEvents(LandmarkCursor.of(RIDE), RIDE));
        // Et inversement : un curseur du journal n'est pas un curseur de liste.
        expectInvalid(() -> RideCursor.read(RideCursor.ofEvents(RIDE, 2)));
        expectInvalid(() -> RideCursor.readUnassigned(RideCursor.ofEvents(RIDE, 2)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "+3", "03", "1.0", "x", "", " 3", "99999999999999999999"})
    void rankMustBeACanonicalPositiveInteger(String rank) {
        expectInvalid(() -> RideCursor.readEvents(encode("e1:" + RIDE + ":" + rank), RIDE));
    }

    @ParameterizedTest
    @ValueSource(strings = {"pas un curseur !", "Zm9v", "AAAA", "=="})
    void unreadableCursorIsRefused(String cursor) {
        expectInvalid(() -> RideCursor.readEvents(cursor, RIDE));
    }

    @Test
    void tooLongCursorIsRefused() {
        expectInvalid(() -> RideCursor.readEvents("A".repeat(RideCursor.MAX_LENGTH + 1), RIDE));
    }

    @Test
    void cursorWithANonCanonicalRideIdIsRefused() {
        expectInvalid(() -> RideCursor.readEvents(encode("e1:" + RIDE.toString().toUpperCase() + ":2"), RIDE));
    }

    private static void expectInvalid(Runnable call) {
        assertThatThrownBy(call::run)
                .isInstanceOfSatisfying(RideException.class, e -> {
                    assertThat(e.code()).isEqualTo(RideErrorCode.VALIDATION_ERROR);
                    assertThat(e.field()).isEqualTo("cursor");
                });
    }

    private static String encode(String raw) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    private static String decode(String cursor) {
        return new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8);
    }
}
