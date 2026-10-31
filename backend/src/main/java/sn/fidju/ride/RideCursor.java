package sn.fidju.ride;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Base64;
import java.util.UUID;

/**
 * Curseur opaque de {@code listRides} (paramètre {@code cursor} du contrat) : la clé de tri du dernier élément de la
 * page (heure de création, identifiant), encodée en Base64 URL sans remplissage. Forme décodée :
 * {@code r1:<identifiant>:<heure de création>}. Un curseur illisible, trop long ou d'une autre liste est refusé par
 * {@code 400 VALIDATION_ERROR} sur le champ {@code cursor}. Il ne contient aucun filtre ni donnée personnelle.
 */
final class RideCursor {

    /** Longueur maximale du paramètre {@code cursor} ({@code maxLength} du contrat). */
    static final int MAX_LENGTH = 512;

    private static final String KIND = "r1";
    private static final int UUID_LENGTH = 36;
    private static final int VALUE_START = KIND.length() + 1 + UUID_LENGTH + 1;

    private RideCursor() {}

    /** Clé de tri du dernier élément servi : la page suivante commence strictement après. */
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
        if (cursor.length() > MAX_LENGTH) {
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

    private static RideException invalid() {
        return RideException.invalid("cursor", "Curseur de pagination invalide : reprendre la liste au début.");
    }
}
