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

/** Curseur opaque de {@code listLandmarks} et taille de page (règles partagées avec les listes de courses). */
class LandmarkCursorTests {

    private static final UUID ID = UUID.fromString("01a1aa0a-d8c0-7828-ab21-e1dc89ba3289");

    @Test
    void cursorCarriesOnlyTheIdentifierOfTheLastLandmark() {
        String cursor = LandmarkCursor.of(ID);

        assertThat(cursor).matches("[A-Za-z0-9_-]+").hasSize(52);
        assertThat(decode(cursor)).isEqualTo("l1:" + ID);
        assertThat(LandmarkCursor.read(cursor)).isEqualTo(ID);
    }

    @Test
    void cursorLengthIsFixedAndWithinTheContractLimit() {
        UUID other = UUID.fromString("ffffffff-ffff-7fff-bfff-ffffffffffff");
        assertThat(LandmarkCursor.of(other))
                .hasSize(LandmarkCursor.of(ID).length())
                .hasSizeLessThanOrEqualTo(LandmarkCursor.MAX_LENGTH);
    }

    @Test
    void missingOrEmptyCursorMeansFirstPage() {
        assertThat(LandmarkCursor.read(null)).isNull();
        assertThat(LandmarkCursor.read("")).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"pas un curseur !", "Zm9v", "AAAA", "=="})
    void unreadableCursorIsRefused(String cursor) {
        expectInvalid(() -> LandmarkCursor.read(cursor), "cursor");
    }

    @Test
    void tooLongCursorIsRefused() {
        expectInvalid(() -> LandmarkCursor.read("A".repeat(LandmarkCursor.MAX_LENGTH + 1)), "cursor");
    }

    @Test
    void cursorOfAnotherListIsRefused() {
        Instant createdAt = Instant.parse("2026-11-05T08:00:00Z");
        expectInvalid(() -> LandmarkCursor.read(RideCursor.of(createdAt, ID)), "cursor");
        expectInvalid(() -> LandmarkCursor.read(RideCursor.ofUnassigned(createdAt, ID)), "cursor");
        // Curseur des zones (module Suivi) : même forme, autre préfixe.
        expectInvalid(() -> LandmarkCursor.read(encode("z2:" + ID)), "cursor");
    }

    @Test
    void forgedCursorIsRefused() {
        expectInvalid(() -> LandmarkCursor.read(encode("l1:" + ID + ":Gare")), "cursor");
        expectInvalid(() -> LandmarkCursor.read(encode("l1:" + ID.toString().substring(1))), "cursor");
        expectInvalid(() -> LandmarkCursor.read(encode("l1:")), "cursor");
        expectInvalid(() -> LandmarkCursor.read(encode("l1:" + "x".repeat(36))), "cursor");
        expectInvalid(() -> LandmarkCursor.read(encode("l2:" + ID)), "cursor");
    }

    @Test
    void cursorWithANonCanonicalIdIsRefused() {
        expectInvalid(() -> LandmarkCursor.read(encode("l1:" + ID.toString().toUpperCase())), "cursor");
    }

    @Test
    void pageLimitDefaultsTo20AndStaysBetween1And100() {
        assertThat(RideRules.pageLimit(null)).isEqualTo(20);
        assertThat(RideRules.pageLimit(1)).isEqualTo(1);
        assertThat(RideRules.pageLimit(100)).isEqualTo(100);
        expectInvalid(() -> RideRules.pageLimit(0), "limit");
        expectInvalid(() -> RideRules.pageLimit(101), "limit");
        expectInvalid(() -> RideRules.pageLimit(-1), "limit");
    }

    private static void expectInvalid(Runnable call, String field) {
        assertThatThrownBy(call::run)
                .isInstanceOfSatisfying(RideException.class, e -> {
                    assertThat(e.code()).isEqualTo(RideErrorCode.VALIDATION_ERROR);
                    assertThat(e.field()).isEqualTo(field);
                });
    }

    private static String encode(String raw) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    private static String decode(String cursor) {
        return new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8);
    }
}
