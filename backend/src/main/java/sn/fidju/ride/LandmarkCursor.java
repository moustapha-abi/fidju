package sn.fidju.ride;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.UUID;

/**
 * Curseur opaque de {@code listLandmarks} (paramètre {@code cursor} du contrat) : l'identifiant du dernier repère de la
 * page, encodé en Base64 URL sans remplissage. Forme décodée : {@code l1:<identifiant>}, soit 39 caractères, et 52 une
 * fois encodée, quel que soit le nom du repère.
 *
 * <p>Même principe que le curseur des zones : le nom, clé de tri, n'est pas dans le curseur ; {@link LandmarkService}
 * le relit en base pour reprendre la pagination par clé (nom, identifiant). Un curseur illisible, trop long, d'une autre
 * liste (courses, file des demandes, zones…), ou qui désigne un repère inconnu, est refusé par
 * {@code 400 VALIDATION_ERROR} sur le champ {@code cursor}.
 */
final class LandmarkCursor {

    /** Longueur maximale du paramètre {@code cursor} ({@code maxLength} du contrat). */
    static final int MAX_LENGTH = 512;

    private static final String PREFIX = "l1:";
    private static final int UUID_LENGTH = 36;

    private LandmarkCursor() {}

    static String of(UUID id) {
        String raw = PREFIX + id;
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw.getBytes(StandardCharsets.US_ASCII));
    }

    /** Identifiant du dernier repère de la page précédente, ou {@code null} pour la première page. */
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

    /** Refus du curseur, avec un message fixe (repère inconnu compris). */
    static RideException invalid() {
        return RideException.invalid("cursor", "Curseur de pagination invalide : reprendre la liste au début.");
    }
}
