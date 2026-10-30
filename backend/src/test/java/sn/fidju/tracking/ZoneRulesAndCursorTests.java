package sn.fidju.tracking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Règles de saisie (nom, type, taille de page) et curseur de {@code listZones}, sans base. */
class ZoneRulesAndCursorTests {

    private static final UUID ID = UUID.fromString("0190d0a0-0000-7000-8000-000000000001");

    // ---------------------------------------------------------------- nom

    @Test
    void nameIsStrippedAndKept() {
        assertThat(ZoneRules.name("  Zone de test  ")).isEqualTo("Zone de test");
    }

    @Test
    void nameOfExactly100CharactersIsAcceptedEvenWithCharactersOutsideTheBasicPlane() {
        String hundred = "é".repeat(50) + "🚕".repeat(50);
        assertThat(ZoneRules.name(hundred)).isEqualTo(hundred);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   "})
    void blankNameIsRefused(String name) {
        expectInvalid(() -> ZoneRules.name(name), "name");
    }

    @Test
    void missingNameIsRefused() {
        expectInvalid(() -> ZoneRules.name(null), "name");
    }

    @Test
    void nameLongerThan100CharactersIsRefused() {
        expectInvalid(() -> ZoneRules.name("a".repeat(101)), "name");
    }

    @ParameterizedTest
    @ValueSource(strings = {"Zone\u0000", "\tZone", "Zone\nbis", "Zone\u007F"})
    void controlCharactersAreRefusedEvenAtTheEdges(String name) {
        expectInvalid(() -> ZoneRules.name(name), "name");
    }

    @Test
    void typeIsRequired() {
        expectInvalid(() -> ZoneRules.type(null), "type");
        assertThat(ZoneRules.type(ZoneType.FORBIDDEN)).isEqualTo(ZoneType.FORBIDDEN);
    }

    // ---------------------------------------------------------------- taille de page

    @Test
    void pageLimitDefaultsTo20AndStaysWithin1And100() {
        assertThat(ZoneRules.pageLimit(null)).isEqualTo(20);
        assertThat(ZoneRules.pageLimit(1)).isEqualTo(1);
        assertThat(ZoneRules.pageLimit(100)).isEqualTo(100);
        expectInvalid(() -> ZoneRules.pageLimit(0), "limit");
        expectInvalid(() -> ZoneRules.pageLimit(101), "limit");
    }

    // ---------------------------------------------------------------- curseur

    @Test
    void cursorRoundTripsAndCarriesOnlyTheIdentifier() {
        String cursor = ZoneCursor.of(ID);

        assertThat(cursor).matches("[A-Za-z0-9_-]+").hasSize(52);
        assertThat(decode(cursor)).isEqualTo("z2:" + ID);
        assertThat(ZoneCursor.read(cursor)).isEqualTo(ID);
    }

    @Test
    void cursorLengthIsFixedWhateverTheZone() {
        UUID other = UUID.fromString("ffffffff-ffff-7fff-bfff-ffffffffffff");
        assertThat(ZoneCursor.of(other)).hasSize(ZoneCursor.of(ID).length()).hasSizeLessThanOrEqualTo(
                ZoneCursor.MAX_LENGTH);
    }

    @Test
    void missingOrEmptyCursorMeansFirstPage() {
        assertThat(ZoneCursor.read(null)).isNull();
        assertThat(ZoneCursor.read("")).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"pas un curseur !", "Zm9v", "AAAA"})
    void unreadableCursorIsRefused(String cursor) {
        expectInvalid(() -> ZoneCursor.read(cursor), "cursor");
    }

    @Test
    void cursorOfAnotherListIsRefused() {
        expectInvalid(() -> ZoneCursor.read(encode("v1:" + ID + ":DK-1234-A")), "cursor");
        expectInvalid(() -> ZoneCursor.read(encode("v1:" + ID)), "cursor");
    }

    @Test
    void cursorOfThePreviousFormatWithTheNameIsRefused() {
        expectInvalid(() -> ZoneCursor.read(encode("z1:" + ID + ":Zone de test")), "cursor");
        expectInvalid(() -> ZoneCursor.read(encode("z1:" + ID)), "cursor");
    }

    @Test
    void forgedCursorIsRefused() {
        expectInvalid(() -> ZoneCursor.read(encode("z2:" + ID + ":Zone")), "cursor");
        expectInvalid(() -> ZoneCursor.read(encode("z2:" + ID.toString().substring(1))), "cursor");
        expectInvalid(() -> ZoneCursor.read(encode("z2:")), "cursor");
        expectInvalid(() -> ZoneCursor.read(encode("z2:" + "x".repeat(36))), "cursor");
        expectInvalid(() -> ZoneCursor.read(encode("z2:" + "🚕".repeat(18))), "cursor");
    }

    @Test
    void cursorWithANonCanonicalIdIsRefused() {
        expectInvalid(() -> ZoneCursor.read(encode("z2:" + ID.toString().toUpperCase())), "cursor");
    }

    @Test
    void cursorLongerThan512CharactersIsRefused() {
        expectInvalid(() -> ZoneCursor.read("A".repeat(513)), "cursor");
    }

    @Test
    void unknownZoneRefusalUsesTheSameFieldAndMessage() {
        ZoneException unknown = ZoneCursor.invalid();
        assertThat(unknown.code()).isEqualTo(ZoneErrorCode.VALIDATION_ERROR);
        assertThat(unknown.field()).isEqualTo("cursor");
        assertThatThrownBy(() -> ZoneCursor.read("pas un curseur !"))
                .hasMessage(unknown.getMessage());
    }

    // ---------------------------------------------------------------- outils

    private static String decode(String cursor) {
        return new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8);
    }

    private static String encode(String raw) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    private static void expectInvalid(org.assertj.core.api.ThrowableAssert.ThrowingCallable call, String field) {
        assertThatThrownBy(call).isInstanceOfSatisfying(ZoneException.class, e -> {
            assertThat(e.code()).isEqualTo(ZoneErrorCode.VALIDATION_ERROR);
            assertThat(e.field()).isEqualTo(field);
            assertThat(e.getMessage()).isNotBlank();
        });
    }
}
