package sn.fidju.pricing;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Base64;
import java.util.UUID;

/**
 * Curseur opaque de l'historique du tarif (paramètre {@code cursor} du contrat) : la clé du dernier élément de la page,
 * encodée en Base64 URL sans remplissage. Forme décodée : {@code f1:<identifiant>:<date d'effet>}. Un curseur
 * illisible, trop long ou d'une autre liste est refusé par {@code VALIDATION_ERROR} sur le champ {@code cursor}.
 */
final class FareCursor {

    /** Longueur maximale du paramètre {@code cursor} ({@code maxLength} du contrat). */
    static final int MAX_LENGTH = 512;

    /** Clé de départ de la première page, tri décroissant : toute date d'effet la précède. */
    static final Instant LAST_INSTANT = Instant.parse("9999-12-31T23:59:59.999Z");
    static final UUID MAX_ID = new UUID(-1L, -1L);

    private static final String KIND = "f1";
    private static final int UUID_LENGTH = 36;
    private static final int VALUE_START = KIND.length() + 1 + UUID_LENGTH + 1;

    private FareCursor() {}

    record Key(Instant effectiveFrom, UUID id) {}

    static String of(Instant effectiveFrom, UUID id) {
        String raw = KIND + ":" + id + ":" + effectiveFrom;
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

    private static PricingException invalid() {
        return PricingException.invalid("cursor", "Curseur de pagination invalide : reprendre la liste au début.");
    }
}
