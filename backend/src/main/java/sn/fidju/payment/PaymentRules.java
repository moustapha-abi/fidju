package sn.fidju.payment;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import sn.fidju.ride.RideStatus;

/**
 * Règles de l'encaissement en espèces ({@code recordCashPayment}), reprises du contrat ({@code CashPaymentCreate}) et de
 * l'ADR 0009. Aucune règle de montant n'est ajoutée au contrat : ni plafond, ni refus d'un trop-perçu (question ouverte
 * de L1-PAY-01) ; tout écart avec le montant dû est accepté avec un motif.
 */
final class PaymentRules {

    static final String AMOUNT_FIELD = "amountXof";
    static final String REASON_FIELD = "discrepancyReason";

    /** {@code CashPaymentCreate.discrepancyReason} : de 1 à 500 caractères. */
    static final int DISCREPANCY_REASON_MAX_LENGTH = 500;

    private PaymentRules() {}

    /**
     * Corps {@code CashPaymentCreate} contrôlé : {@code rideId} obligatoire ; {@code amountXof} obligatoire, entier JSON
     * qui tient dans un {@code long}, au moins 0 (un décimal, même {@code 500.0}, un texte, un booléen ou {@code null}
     * sont refusés) ; {@code discrepancyReason} facultatif, de 1 à 500 caractères, sans caractère de contrôle autre
     * que la tabulation et les fins de ligne (même règle que le motif d'annulation d'une course) ;
     * {@code occurredAt} facultatif, contrôlé dans son seul format à la lecture du corps, tronqué à la milliseconde.
     * Les messages ne recopient jamais la valeur reçue.
     *
     * @throws PaymentException {@code 400 VALIDATION_ERROR} sur le premier champ en cause
     */
    static CashPaymentOrder cashPayment(CashPaymentRequest body) {
        if (body == null) {
            throw PaymentException.invalid(null, "Corps de requête absent : un objet JSON est attendu.");
        }
        if (body.rideId() == null) {
            throw PaymentException.invalid("rideId", "La course est obligatoire.");
        }
        long amount = amountXof(body.amountXof());
        String reason = body.discrepancyReason();
        if (reason != null) {
            if (reason.isEmpty()) {
                throw PaymentException.invalid(REASON_FIELD, "Le motif d'écart, s'il est donné, ne peut pas être vide.");
            }
            if (reason.codePointCount(0, reason.length()) > DISCREPANCY_REASON_MAX_LENGTH) {
                throw PaymentException.invalid(
                        REASON_FIELD,
                        "Le motif d'écart ne doit pas dépasser " + DISCREPANCY_REASON_MAX_LENGTH + " caractères.");
            }
            if (hasForbiddenControl(reason)) {
                throw PaymentException.invalid(
                        REASON_FIELD, "Le motif d'écart contient un caractère de contrôle non autorisé.");
            }
        }
        return new CashPaymentOrder(body.rideId(), amount, reason, truncated(body.occurredAt()));
    }

    /**
     * Montant encaissé lu tel qu'il est écrit dans le corps JSON.
     *
     * @throws PaymentException {@code 400 VALIDATION_ERROR} sur {@code amountXof}
     */
    static long amountXof(JsonNode value) {
        if (value == null || value.isNull() || value.isMissingNode()) {
            throw PaymentException.invalid(AMOUNT_FIELD, "Le montant encaissé est obligatoire.");
        }
        if (!value.isIntegralNumber() || !value.canConvertToLong() || value.longValue() < 0) {
            throw PaymentException.invalid(
                    AMOUNT_FIELD, "Le montant encaissé doit être un nombre entier de francs CFA, au moins 0.");
        }
        return value.longValue();
    }

    /**
     * Vrai si le montant encaissé diffère du montant dû et qu'aucun motif n'est donné :
     * {@code 422 CASH_DISCREPANCY_REASON_REQUIRED}. Un écart en dessous comme au-dessus du montant dû est accepté avec un
     * motif (contrat ; le trop-perçu reste une question ouverte de L1-PAY-01, non tranchée ici).
     */
    static boolean discrepancyReasonMissing(long amountXof, long amountDueXof, String discrepancyReason) {
        return amountXof != amountDueXof && discrepancyReason == null;
    }

    /** Vrai si une course au statut donné peut être encaissée : {@code TERMINEE} seulement (ADR 0009). */
    static boolean isPayable(RideStatus status) {
        return status == RideStatus.TERMINEE;
    }

    /**
     * Forme canonique d'un encaissement contrôlé, pour l'idempotence : la course, le montant, le motif et l'heure du
     * geste. Seule son empreinte SHA-256 est conservée, jamais cette forme.
     */
    static String fingerprint(CashPaymentOrder order) {
        return new StringBuilder()
                .append("rideId=").append(order.rideId())
                .append("|amountXof=").append(order.amountXof())
                .append("|discrepancyReason=").append(sized(order.discrepancyReason()))
                .append("|occurredAt=").append(order.occurredAt() == null ? "-" : order.occurredAt())
                .toString();
    }

    static Instant truncated(Instant value) {
        return value == null ? null : value.truncatedTo(ChronoUnit.MILLIS);
    }

    /** Caractère de contrôle autre que la tabulation, le saut de ligne et le retour chariot. */
    static boolean hasForbiddenControl(String text) {
        return text.codePoints().anyMatch(c -> Character.isISOControl(c) && c != '\t' && c != '\n' && c != '\r');
    }

    /** Texte précédé de sa longueur, pour qu'aucun texte ne puisse imiter un autre champ ; {@code -} pour absent. */
    private static String sized(String text) {
        return text == null ? "-" : text.length() + ":" + text;
    }
}
