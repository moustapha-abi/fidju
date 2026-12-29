package sn.fidju.payment;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Base64;
import java.util.UUID;

/**
 * Curseur opaque de {@code listRefunds} : heure de création et identifiant du dernier remboursement servi, en Base64 URL.
 * Forme décodée : {@code f1:<identifiant>:<heure>}. Aucun filtre ni donnée personnelle.
 */
final class RefundCursor {

    private static final String KIND = "f1";
    private static final int VALUE_START = KIND.length() + 1 + 36 + 1;

    private RefundCursor() {}

    record Position(Instant createdAt, UUID refundId) {}

    static String of(Position position) {
        String raw = KIND + ":" + position.refundId() + ":" + position.createdAt();
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    /** Position du curseur, ou {@code null} pour la première page ; {@code 400} sur {@code cursor} s'il est illisible. */
    static Position read(String cursor) {
        if (cursor == null || cursor.isEmpty()) {
            return null;
        }
        if (cursor.length() > UnpaidRideCursor.MAX_LENGTH) {
            throw invalid();
        }
        try {
            String raw = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8);
            if (raw.length() <= VALUE_START || !raw.startsWith(KIND + ":") || raw.charAt(VALUE_START - 1) != ':') {
                throw invalid();
            }
            UUID id = UUID.fromString(raw.substring(KIND.length() + 1, VALUE_START - 1));
            return new Position(Instant.parse(raw.substring(VALUE_START)), id);
        } catch (IllegalArgumentException | DateTimeParseException e) {
            throw invalid();
        }
    }

    private static PaymentException invalid() {
        return PaymentException.invalid("cursor", "Curseur de pagination invalide : reprendre la liste au début.");
    }
}
