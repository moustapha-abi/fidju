package sn.fidju.ride;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Base64;
import java.util.UUID;

/**
 * Curseur opaque des listes de courses (paramètre {@code cursor} du contrat) : la clé de tri du dernier élément de la
 * page (heure de création, identifiant), encodée en Base64 URL sans remplissage. Forme décodée :
 * {@code <liste>:<identifiant>:<heure de création>}, où {@code <liste>} vaut {@code r1} pour {@code listRides} (tri
 * décroissant) et {@code u1} pour {@code listUnassignedRides} (tri croissant).
 *
 * <p>Journal d'une course ({@code listRideEvents}, tri par {@code sequence} croissant) : forme décodée
 * {@code e1:<identifiant de la course>:<rang du dernier événement servi>}. Le curseur n'est valable que pour la course
 * dont il vient : servi sur une autre course, il est refusé comme un curseur illisible.
 *
 * <p>Un curseur illisible, trop long ou d'une autre liste est refusé par {@code 400 VALIDATION_ERROR} sur le champ
 * {@code cursor}. Il ne contient aucun filtre ni donnée personnelle.
 */
final class RideCursor {

    /** Longueur maximale du paramètre {@code cursor} ({@code maxLength} du contrat). */
    static final int MAX_LENGTH = 512;

    /** Liste des courses ({@code listRides}). */
    private static final String RIDES_KIND = "r1";

    /** File des demandes sans chauffeur ({@code listUnassignedRides}). */
    private static final String UNASSIGNED_KIND = "u1";

    /** Journal des transitions d'une course ({@code listRideEvents}). */
    private static final String EVENTS_KIND = "e1";

    /** Longueur commune des préfixes de liste. */
    private static final int KIND_LENGTH = 2;

    private static final int UUID_LENGTH = 36;
    private static final int VALUE_START = KIND_LENGTH + 1 + UUID_LENGTH + 1;

    private RideCursor() {}

    /** Clé de tri du dernier élément servi : la page suivante commence strictement après. */
    record Key(Instant createdAt, UUID id) {}

    /** Curseur de {@code listRides}. */
    static String of(Instant createdAt, UUID id) {
        return encode(RIDES_KIND, createdAt, id);
    }

    /** Clé d'un curseur de {@code listRides}, ou {@code null} pour la première page (curseur absent ou vide). */
    static Key read(String cursor) {
        return decode(RIDES_KIND, cursor);
    }

    /** Curseur de {@code listUnassignedRides}. */
    static String ofUnassigned(Instant createdAt, UUID id) {
        return encode(UNASSIGNED_KIND, createdAt, id);
    }

    /**
     * Clé d'un curseur de {@code listUnassignedRides}, ou {@code null} pour la première page (curseur absent ou vide).
     */
    static Key readUnassigned(String cursor) {
        return decode(UNASSIGNED_KIND, cursor);
    }

    /** Curseur de {@code listRideEvents} : rang du dernier événement servi de la course {@code rideId}. */
    static String ofEvents(UUID rideId, long sequence) {
        return encode(EVENTS_KIND, rideId, Long.toString(sequence));
    }

    /**
     * Rang du dernier événement servi d'un curseur de {@code listRideEvents}, ou {@code null} pour la première page
     * (curseur absent ou vide). Un curseur d'une autre course, d'une autre liste ou dont le rang n'est pas un entier
     * d'au moins 1 écrit sans signe ni zéro de tête est refusé.
     *
     * @param rideId course de la requête ({@code rideId} du chemin)
     */
    static Long readEvents(String cursor, UUID rideId) {
        Parts parts = decodeParts(EVENTS_KIND, cursor);
        if (parts == null) {
            return null;
        }
        if (!parts.id().equals(rideId)) {
            throw invalid();
        }
        try {
            long sequence = Long.parseLong(parts.value());
            if (sequence < 1 || !Long.toString(sequence).equals(parts.value())) {
                throw invalid();
            }
            return sequence;
        } catch (NumberFormatException e) {
            throw invalid();
        }
    }

    private static String encode(String kind, Instant createdAt, UUID id) {
        return encode(kind, id, createdAt.toString());
    }

    private static String encode(String kind, UUID id, String value) {
        String raw = kind + ":" + id + ":" + value;
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    private static Key decode(String kind, String cursor) {
        Parts parts = decodeParts(kind, cursor);
        if (parts == null) {
            return null;
        }
        try {
            return new Key(Instant.parse(parts.value()), parts.id());
        } catch (DateTimeParseException e) {
            throw invalid();
        }
    }

    /** Identifiant et valeur décodés d'un curseur de la liste {@code kind}. */
    private record Parts(UUID id, String value) {}

    /** Parties d'un curseur de la liste {@code kind}, ou {@code null} pour la première page (absent ou vide). */
    private static Parts decodeParts(String kind, String cursor) {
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
        String idText = raw.substring(KIND_LENGTH + 1, VALUE_START - 1);
        try {
            UUID id = UUID.fromString(idText);
            if (!id.toString().equals(idText)) {
                throw invalid();
            }
            return new Parts(id, raw.substring(VALUE_START));
        } catch (IllegalArgumentException e) {
            throw invalid();
        }
    }

    private static RideException invalid() {
        return RideException.invalid("cursor", "Curseur de pagination invalide : reprendre la liste au début.");
    }
}
