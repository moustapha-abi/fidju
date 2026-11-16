package sn.fidju.payment;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Base64;
import java.util.UUID;
import sn.fidju.payment.PaymentRepository.PaymentPosition;

/**
 * Curseur opaque de {@code listRidePayments} (paramètre {@code cursor} du contrat) : la course et la clé de tri de la
 * dernière tentative servie (heure de réception, identifiant), encodées en Base64 URL sans remplissage. Forme décodée :
 * {@code r1:<identifiant de la course>:<identifiant du paiement>:<heure de réception>}.
 *
 * <p>Un curseur illisible, trop long, d'une autre liste ou d'une autre course est refusé par
 * {@code 400 VALIDATION_ERROR} sur le champ {@code cursor}. Il ne contient que des identifiants et une heure.
 */
final class PaymentCursor {

    private static final String KIND = "r1";
    private static final int UUID_LENGTH = 36;
    private static final int PAYMENT_START = KIND.length() + 1 + UUID_LENGTH + 1;
    private static final int TIME_START = PAYMENT_START + UUID_LENGTH + 1;

    private PaymentCursor() {}

    /** Curseur de la page qui suit cette tentative de la course. */
    static String of(UUID rideId, PaymentPosition position) {
        String raw = KIND + ":" + rideId + ":" + position.paymentId() + ":" + position.createdAt();
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Position d'un curseur de cette course, ou {@code null} pour la première page (curseur absent ou vide).
     *
     * @throws PaymentException {@code 400 VALIDATION_ERROR} sur {@code cursor}
     */
    static PaymentPosition read(UUID rideId, String cursor) {
        if (cursor == null || cursor.isEmpty()) {
            return null;
        }
        if (cursor.length() > UnpaidRideCursor.MAX_LENGTH) {
            throw invalid();
        }
        String raw;
        try {
            raw = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            throw invalid();
        }
        if (raw.length() <= TIME_START
                || !raw.startsWith(KIND + ":")
                || raw.charAt(PAYMENT_START - 1) != ':'
                || raw.charAt(TIME_START - 1) != ':') {
            throw invalid();
        }
        try {
            UUID cursorRide = uuid(raw.substring(KIND.length() + 1, PAYMENT_START - 1));
            UUID payment = uuid(raw.substring(PAYMENT_START, TIME_START - 1));
            if (!cursorRide.equals(rideId)) {
                throw invalid();
            }
            return new PaymentPosition(Instant.parse(raw.substring(TIME_START)), payment);
        } catch (IllegalArgumentException | DateTimeParseException e) {
            throw invalid();
        }
    }

    private static UUID uuid(String text) {
        UUID id = UUID.fromString(text);
        if (!id.toString().equals(text)) {
            throw new IllegalArgumentException("Identifiant non canonique.");
        }
        return id;
    }

    private static PaymentException invalid() {
        return PaymentException.invalid("cursor", "Curseur de pagination invalide : reprendre la liste au début.");
    }
}
