package sn.fidju.driver;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;

/**
 * Curseur opaque de {@code listDriverDocuments} : clé de tri de la dernière pièce de la page (type, date de
 * téléversement, identifiant), sans donnée personnelle.
 */
record DriverDocumentCursor(DriverDocumentType type, Instant uploadedAt, UUID id) {

    private static final String KIND = "doc1";

    String encode() {
        String raw = String.join(":", KIND, type.name(), Long.toString(uploadedAt.toEpochMilli()), id.toString());
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    /** {@code null} pour la première page. */
    static DriverDocumentCursor read(String cursor) {
        if (cursor == null || cursor.isEmpty()) {
            return null;
        }
        if (cursor.length() <= DriverListCursor.MAX_LENGTH) {
            try {
                String[] parts =
                        new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8).split(":", -1);
                if (parts.length == 4 && KIND.equals(parts[0])) {
                    return new DriverDocumentCursor(
                            DriverDocumentType.valueOf(parts[1]),
                            Instant.ofEpochMilli(Long.parseLong(parts[2])),
                            UUID.fromString(parts[3]));
                }
            } catch (IllegalArgumentException e) {
                // Base64, type, nombre ou identifiant illisible : même refus.
            }
        }
        throw DriverListCursor.invalid();
    }
}
