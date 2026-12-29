package sn.fidju.account;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Base64;
import java.util.UUID;

/**
 * Curseur opaque de {@code listUsers} : la clé du dernier compte de la page, encodée en Base64 URL sans remplissage.
 * Forme décodée : {@code u1:<identifiant>:<date de création>}, même forme que les curseurs du module {@code driver}. Un
 * curseur illisible, trop long ou d'une autre liste est refusé par {@code VALIDATION_ERROR} sur le champ
 * {@code cursor}. Il ne porte que la position dans la liste : les filtres sont renvoyés par le client avec chaque page.
 */
final class UserCursor {

    /** {@code maxLength} du paramètre {@code Cursor} du contrat. */
    static final int MAX_LENGTH = 512;

    private static final String KIND = "u1";
    private static final int UUID_LENGTH = 36;
    private static final int VALUE_START = KIND.length() + 1 + UUID_LENGTH + 1;

    private UserCursor() {}

    record Key(Instant createdAt, UUID id) {}

    static String of(Instant createdAt, UUID id) {
        return of(KIND, createdAt, id);
    }

    /** Même forme pour une autre liste du module ; {@code kind}, deux caractères, distingue les listes. */
    static String of(String kind, Instant createdAt, UUID id) {
        String raw = kind + ":" + id + ":" + createdAt;
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    /** Clé du curseur, ou {@code null} pour la première page (curseur absent ou vide). */
    static Key read(String cursor) {
        return read(KIND, cursor);
    }

    static Key read(String kind, String cursor) {
        if (cursor == null || cursor.isEmpty()) {
            return null;
        }
        if (cursor.length() > MAX_LENGTH) {
            throw invalid();
        }
        String raw;
        try {
            raw = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            throw invalid();
        }
        if (raw.length() <= VALUE_START || !raw.startsWith(kind + ":") || raw.charAt(VALUE_START - 1) != ':') {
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

    private static AccountException invalid() {
        return AccountException.invalid("cursor", "Curseur de pagination invalide : reprendre la liste au début.");
    }
}
