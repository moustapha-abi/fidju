package sn.fidju.driver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class DriverDocumentRulesTests {

    private static final byte[] PDF = "%PDF-1.7 test".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] JPEG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 0};
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n', 0};

    private static void refuses(Runnable action, DriverErrorCode code) {
        assertThatThrownBy(action::run)
                .isInstanceOfSatisfying(DriverException.class, e -> assertThat(e.code()).isEqualTo(code));
    }

    @Test
    void theFormatComesFromTheContent() {
        assertThat(DriverDocumentRules.contentType(PDF, 100)).isEqualTo("application/pdf");
        assertThat(DriverDocumentRules.contentType(JPEG, 100)).isEqualTo("image/jpeg");
        assertThat(DriverDocumentRules.contentType(PNG, 100)).isEqualTo("image/png");
    }

    @Test
    void emptyTooLargeOrOtherFilesAreRefused() {
        refuses(() -> DriverDocumentRules.contentType(new byte[0], 100), DriverErrorCode.DOCUMENT_FILE_INVALID);
        refuses(() -> DriverDocumentRules.contentType(PDF, PDF.length - 1), DriverErrorCode.DOCUMENT_FILE_INVALID);
        refuses(() -> DriverDocumentRules.contentType("GIF89a".getBytes(StandardCharsets.US_ASCII), 100),
                DriverErrorCode.DOCUMENT_FILE_INVALID);
        assertThat(DriverDocumentRules.contentType(PDF, PDF.length)).isEqualTo("application/pdf");
    }

    @Test
    void onlyTheLicenseRequiresAnExpiryDate() {
        refuses(() -> DriverDocumentRules.requireLicenseExpiry(DriverDocumentType.DRIVING_LICENSE, null),
                DriverErrorCode.DOCUMENT_EXPIRY_REQUIRED);
        DriverDocumentRules.requireLicenseExpiry(DriverDocumentType.ID_CARD, null);
        DriverDocumentRules.requireLicenseExpiry(DriverDocumentType.PHOTO, null);
    }

    @Test
    void fieldsAreRead() {
        assertThat(DriverDocumentRules.number("  AB-1 ")).isEqualTo("AB-1");
        assertThat(DriverDocumentRules.number(" ")).isNull();
        refuses(() -> DriverDocumentRules.number("x".repeat(51)), DriverErrorCode.VALIDATION_ERROR);
        assertThat(DriverDocumentRules.date("expiresOn", "2028-02-29")).isEqualTo(LocalDate.of(2028, 2, 29));
        refuses(() -> DriverDocumentRules.date("expiresOn", "29/02/2028"), DriverErrorCode.VALIDATION_ERROR);
        refuses(() -> DriverDocumentRules.date("expiresOn", "+20000-01-01"), DriverErrorCode.VALIDATION_ERROR);
        refuses(() -> DriverDocumentRules.type("PASSPORT"), DriverErrorCode.VALIDATION_ERROR);
        refuses(() -> DriverDocumentRules.type(null), DriverErrorCode.VALIDATION_ERROR);
    }

    @Test
    void theCursorComesBackAsWrittenAndRefusesAnythingElse() {
        DriverDocumentCursor cursor = new DriverDocumentCursor(
                DriverDocumentType.PHOTO, Instant.parse("2026-12-28T10:00:00.123Z"), UUID.randomUUID());

        assertThat(DriverDocumentCursor.read(cursor.encode())).isEqualTo(cursor);
        assertThat(DriverDocumentCursor.read(null)).isNull();
        refuses(() -> DriverDocumentCursor.read("abc"), DriverErrorCode.VALIDATION_ERROR);
        refuses(() -> DriverDocumentCursor.read("%%%"), DriverErrorCode.VALIDATION_ERROR);
        refuses(() -> DriverDocumentCursor.read("a".repeat(600)), DriverErrorCode.VALIDATION_ERROR);
    }

    private static DriverDocumentRules.Changes changes(String json) {
        try {
            return DriverDocumentRules.changes(json == null ? null : new ObjectMapper().readTree(json));
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException(e);
        }
    }

    @Test
    void anAbsentFieldIsKeptAndANullOneIsCleared() {
        var changes = changes("{\"documentNumber\":\"  AB-2 \",\"expiresOn\":null,\"autre\":1}");

        assertThat(changes).isEqualTo(new DriverDocumentRules.Changes(true, "AB-2", false, null, true, null));
        assertThat(changes.toString()).doesNotContain("AB-2");
        assertThat(changes("{\"issuedOn\":\"2026-02-03\",\"documentNumber\":\" \"}"))
                .isEqualTo(new DriverDocumentRules.Changes(
                        true, null, true, LocalDate.of(2026, 2, 3), false, null));
        assertThat(changes("{\"documentNumber\":\"\"}"))
                .isEqualTo(new DriverDocumentRules.Changes(true, null, false, null, false, null));
    }

    @Test
    void anUnusableCorrectionIsRefused() {
        for (String body : new String[] {
            null, "[]", "null", "{}", "{\"type\":\"PHOTO\"}", "{\"documentNumber\":3}", "{\"issuedOn\":\"\"}",
            "{\"expiresOn\":\"31/01/2028\"}", "{\"documentNumber\":\"" + "1".repeat(51) + "\"}"
        }) {
            refuses(() -> changes(body), DriverErrorCode.VALIDATION_ERROR);
        }
    }
}
