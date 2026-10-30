package sn.fidju.tracking;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.UUID;

/**
 * Curseur opaque de {@code listZones} (paramètre {@code cursor} du contrat) : la clé du dernier élément de la page,
 * encodée en Base64 URL sans remplissage. Forme décodée : {@code z1:<identifiant>:<nom>}. Un curseur illisible, trop
 * long ou d'une autre liste est refusé par {@code VALIDATION_ERROR} sur le champ {@code cursor}.
 */
final class ZoneCursor {

    /** Longueur maximale du paramètre {@code cursor} ({@code maxLength} du contrat). */
    static final int MAX_LENGTH = 512;

    private static final String KIND = "z1";
    private static final int UUID_LENGTH = 36;
    private static final int VALUE_START = KIND.length() + 1 + UUID_LENGTH + 1;

    private ZoneCursor() {}

    record Key(String name, UUID id) {}

    static String of(String name, UUID id) {
        String raw = KIND + ":" + id + ":" + name;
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
        String name = raw.substring(VALUE_START);
        if (name.codePointCount(0, name.length()) > ZoneRules.NAME_MAX || name.indexOf('\0') >= 0) {
            throw invalid();
        }
        String idText = raw.substring(KIND.length() + 1, VALUE_START - 1);
        try {
            UUID id = UUID.fromString(idText);
            if (!id.toString().equals(idText)) {
                throw invalid();
            }
            return new Key(name, id);
        } catch (IllegalArgumentException e) {
            throw invalid();
        }
    }

    private static ZoneException invalid() {
        return ZoneException.invalid("cursor", "Curseur de pagination invalide : reprendre la liste au début.");
    }
}
