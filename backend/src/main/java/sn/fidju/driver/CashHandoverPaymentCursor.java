package sn.fidju.driver;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Base64;
import java.util.UUID;
import sn.fidju.driver.ShiftCollections.CashPaymentPosition;

/**
 * Curseur opaque de la liste des encaissements en espèces d'une remise de caisse ({@code listCashHandoverPayments},
 * paramètre {@code cursor} du contrat) : la position du dernier encaissement de la page, encodée en Base64 URL sans
 * remplissage. Forme décodée : {@code p1:<identifiant du paiement>:<heure d'encaissement>}. Un curseur illisible, trop
 * long ou d'une autre liste (celle des remises, par exemple) est refusé par {@code VALIDATION_ERROR} sur le champ
 * {@code cursor}. Même forme que {@link CashHandoverCursor}.
 *
 * <p>Le curseur ne porte que la position dans la liste, pas la remise : il reste valable pour la remise dont il vient.
 */
final class CashHandoverPaymentCursor {

    private static final String KIND = "p1";
    private static final int UUID_LENGTH = 36;
    private static final int VALUE_START = KIND.length() + 1 + UUID_LENGTH + 1;

    private CashHandoverPaymentCursor() {}

    static String of(CashPaymentPosition position) {
        String raw = KIND + ":" + position.paymentId() + ":" + position.collectedAt();
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    /** Position du curseur, ou {@code null} pour la première page (curseur absent ou vide). */
    static CashPaymentPosition read(String cursor) {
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
            return new CashPaymentPosition(Instant.parse(raw.substring(VALUE_START)), id);
        } catch (IllegalArgumentException | DateTimeParseException e) {
            throw invalid();
        }
    }

    private static DriverException invalid() {
        return DriverException.invalid("cursor", "Curseur de pagination invalide : reprendre la liste au début.");
    }
}
