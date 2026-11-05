package sn.fidju.driver;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.UUID;

/**
 * Curseur opaque de {@code listDrivers} (paramètre {@code cursor} du contrat) : l'identifiant du dernier chauffeur de la
 * page, encodé en Base64 URL sans remplissage. Forme décodée : {@code d1:<identifiant>}. Le nom et le prénom, qui
 * forment la clé de tri, ne voyagent pas dans le curseur (ni dans l'adresse, ni dans les journaux d'accès) : l'annuaire
 * les relit à partir de l'identifiant. Un curseur illisible, trop long ou d'une autre liste est refusé par
 * {@code VALIDATION_ERROR} sur le champ {@code cursor}.
 *
 * <p>Le curseur ne porte que la position dans la liste ; le filtre {@code availability} est renvoyé par le client avec
 * chaque page.
 */
final class DriverListCursor {

    /** Longueur maximale du paramètre {@code cursor} ({@code maxLength} du contrat). */
    static final int MAX_LENGTH = 512;

    private static final String KIND = "d1";
    private static final String PREFIX = KIND + ":";

    private DriverListCursor() {}

    static String of(UUID driverId) {
        String raw = PREFIX + driverId;
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    /** Identifiant du dernier chauffeur de la page précédente, ou {@code null} pour la première page. */
    static UUID read(String cursor) {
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
        if (!raw.startsWith(PREFIX)) {
            throw invalid();
        }
        String idText = raw.substring(PREFIX.length());
        try {
            UUID id = UUID.fromString(idText);
            if (!id.toString().equals(idText)) {
                throw invalid();
            }
            return id;
        } catch (IllegalArgumentException e) {
            throw invalid();
        }
    }

    static DriverException invalid() {
        return DriverException.invalid("cursor", "Curseur de pagination invalide : reprendre la liste au début.");
    }
}
