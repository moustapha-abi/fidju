package sn.fidju.tracking;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.UUID;

/**
 * Curseur opaque de {@code listZones} (paramètre {@code cursor} du contrat) : l'identifiant de la dernière zone de la
 * page, encodé en Base64 URL sans remplissage. Forme décodée : {@code z2:<identifiant>}, soit 39 caractères, et 52 une
 * fois encodée, quel que soit le nom de la zone.
 *
 * <p>Le nom n'est pas dans le curseur : {@link ZoneService} relit en base le nom de la zone désignée pour reprendre la
 * pagination par clé (nom, identifiant). Un curseur illisible, trop long, d'une autre liste ou d'un format antérieur
 * ({@code z1:} avec le nom), ou qui désigne une zone inconnue, est refusé par {@code VALIDATION_ERROR} sur le champ
 * {@code cursor}.
 */
final class ZoneCursor {

    /** Longueur maximale du paramètre {@code cursor} ({@code maxLength} du contrat). */
    static final int MAX_LENGTH = 512;

    private static final String PREFIX = "z2:";
    private static final int UUID_LENGTH = 36;

    private ZoneCursor() {}

    static String of(UUID id) {
        String raw = PREFIX + id;
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw.getBytes(StandardCharsets.US_ASCII));
    }

    /** Identifiant de la dernière zone de la page précédente, ou {@code null} pour la première page. */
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
        if (raw.length() != PREFIX.length() + UUID_LENGTH || !raw.startsWith(PREFIX)) {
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

    /** Refus du curseur, avec le message fixe du contrôle de lecture (zone inconnue comprise). */
    static ZoneException invalid() {
        return ZoneException.invalid("cursor", "Curseur de pagination invalide : reprendre la liste au début.");
    }
}
