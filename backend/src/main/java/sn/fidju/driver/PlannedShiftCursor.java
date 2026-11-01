package sn.fidju.driver;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Base64;
import java.util.UUID;

/**
 * Curseur opaque des listes du planning (paramètre {@code cursor} de {@code listPlannedShifts} et de
 * {@code listMyPlannedShifts}) : la clé du dernier élément de la page, encodée en Base64 URL sans remplissage. Forme
 * décodée : {@code p1:<identifiant>:<début du créneau>}. Même forme que {@link ShiftCursor}, avec un autre préfixe :
 * un curseur de la liste des services est refusé ici, et inversement. Un curseur illisible, trop long ou d'une autre
 * liste est refusé par {@code VALIDATION_ERROR} sur le champ {@code cursor}.
 *
 * <p>Le curseur ne porte que la position dans la liste ; les filtres sont renvoyés par le client avec chaque page.
 */
final class PlannedShiftCursor {

    private static final String KIND = "p1";
    private static final int UUID_LENGTH = 36;
    private static final int VALUE_START = KIND.length() + 1 + UUID_LENGTH + 1;

    private PlannedShiftCursor() {}

    record Key(Instant startsAt, UUID id) {}

    static String of(Instant startsAt, UUID id) {
        String raw = KIND + ":" + id + ":" + startsAt;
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
