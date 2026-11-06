package sn.fidju.driver;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Base64;
import java.util.UUID;

/**
 * Curseur opaque de la liste des remises de caisse (paramètre {@code cursor} du contrat) : la clé du dernier élément de
 * la page, encodée en Base64 URL sans remplissage. Forme décodée : {@code h1:<identifiant>:<heure de création>}. Un
 * curseur illisible, trop long ou d'une autre liste (celle des services, par exemple) est refusé par
 * {@code VALIDATION_ERROR} sur le champ {@code cursor}. Même forme que {@link ShiftCursor}.
 *
 * <p>Le curseur ne porte que la position dans la liste ; les filtres sont renvoyés par le client avec chaque page.
 */
final class CashHandoverCursor {

    private static final String KIND = "h1";
    private static final int UUID_LENGTH = 36;
    private static final int VALUE_START = KIND.length() + 1 + UUID_LENGTH + 1;

    private CashHandoverCursor() {}

    record Key(Instant createdAt, UUID id) {}

    static String of(Instant createdAt, UUID id) {
        String raw = KIND + ":" + id + ":" + createdAt;
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    /** Clé du curseur, ou {@code null} pour la première page (curseur absent ou vide). */
    static Key read(String cursor) {
        if (cursor == null || cursor.isEmpty()) {
            return null;
        }
        if (cursor.length() > ShiftCursor.MAX_LENGTH) {
            throw invalid();
        }
        String raw;
        try {
            raw = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            throw invalid();
        }
        if (raw.length() <= VALUE_START || !raw.startsWith(KIND + ":") || raw.charAt(VALUE_START - 1) != ':') {
            throw invalid();
        }
        String idText = raw.substring(KIND.length() + 1, VALUE_START - 1);
        try {
            UUID id = UUID.fromString(idText);
            if (!id.toString().equals(idText)) {
                throw invalid();
            }
            return new Key(Instant.parse(raw.substring(VALUE_START)), id);
        } catch (IllegalArgumentException | DateTimeParseException e) {
            throw invalid();
        }
    }

    private static DriverException invalid() {
        return DriverException.invalid("cursor", "Curseur de pagination invalide : reprendre la liste au début.");
    }
}
