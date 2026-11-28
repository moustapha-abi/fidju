package sn.fidju.payment;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Base64;
import java.util.UUID;
import sn.fidju.ride.RideQueries.UnpaidRidePosition;

/**
 * Curseur opaque de {@code listUnpaidRides} (paramètre {@code cursor} du contrat) : la clé de tri de la dernière course
 * servie (heure de fin de course, identifiant), encodée en Base64 URL sans remplissage. Forme décodée :
 * {@code n1:<identifiant>:<heure de fin de course>}.
 *
 * <p>Un curseur illisible, trop long ou d'une autre liste est refusé par {@code 400 VALIDATION_ERROR} sur le champ
 * {@code cursor}. Il ne contient aucun filtre ni donnée personnelle : servi avec d'autres filtres, il reprend la liste
 * filtrée après la même position.
 */
final class UnpaidRideCursor {

    /** Longueur maximale du paramètre {@code cursor} ({@code maxLength} du contrat). */
    static final int MAX_LENGTH = 512;

    private static final String KIND = "n1";
    private static final int UUID_LENGTH = 36;
    private static final int VALUE_START = KIND.length() + 1 + UUID_LENGTH + 1;

    private UnpaidRideCursor() {}

    /** Curseur de la page qui suit la course à cette position. */
    static String of(UnpaidRidePosition position) {
        String raw = KIND + ":" + position.rideId() + ":" + position.endedAt();
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Position d'un curseur, ou {@code null} pour la première page (curseur absent ou vide).
     *
     * @throws PaymentException {@code 400 VALIDATION_ERROR} sur {@code cursor}
     */
    static UnpaidRidePosition read(String cursor) {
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
            return new UnpaidRidePosition(Instant.parse(raw.substring(VALUE_START)), id);
        } catch (IllegalArgumentException | DateTimeParseException e) {
            throw invalid();
        }
    }

    private static PaymentException invalid() {
        return PaymentException.invalid("cursor", "Curseur de pagination invalide : reprendre la liste au début.");
    }
}
