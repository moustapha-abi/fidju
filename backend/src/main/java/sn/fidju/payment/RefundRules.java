package sn.fidju.payment;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.UUID;

/** Règles de {@code createRefund} et de {@code recordRefundOutcome}, reprises du contrat 3.38.0. */
final class RefundRules {

    /** {@code RefundCreate.reason} et {@code manualDetails} : de 1 à 1 000 caractères. */
    static final int TEXT_MAX_LENGTH = 1000;

    /** {@code RefundOutcomeRecord.providerReference} : de 1 à 100 caractères. */
    static final int PROVIDER_REFERENCE_MAX_LENGTH = 100;

    private RefundRules() {}

    /**
     * Forme du corps {@code RefundCreate} : {@code 400 VALIDATION_ERROR} sur le premier champ en cause, sans reprendre
     * la valeur reçue.
     */
    static RefundOrder order(UUID paymentId, RefundRequest body) {
        if (body == null) {
            throw PaymentException.invalid(null, "Corps de requête absent : un objet JSON est attendu.");
        }
        JsonNode amount = body.amountXof();
        if (amount == null || !amount.isIntegralNumber() || !amount.canConvertToLong() || amount.longValue() < 1) {
            throw PaymentException.invalid(
                    "amountXof", "Le montant à rembourser doit être un nombre entier de francs CFA, au moins 1.");
        }
        if (body.reason() == null || body.reason().isBlank()) {
            throw PaymentException.invalid("reason", "Le motif est obligatoire.");
        }
        checkText("reason", body.reason());
        RefundMode mode = mode(body.mode());
        if (body.manualDetails() != null) {
            if (body.manualDetails().isEmpty()) {
                throw PaymentException.invalid("manualDetails", "La description, si elle est donnée, est non vide.");
            }
            checkText("manualDetails", body.manualDetails());
        }
        // La description d'une opération manuelle n'est pas gardée pour un remboursement par le fournisseur.
        String details = mode == RefundMode.MANUAL && body.manualDetails() != null && !body.manualDetails().isBlank()
                ? body.manualDetails()
                : null;
        return new RefundOrder(paymentId, amount.longValue(), mode, body.reason(), details);
    }

    /**
     * Forme du corps {@code RefundOutcomeRecord} : {@code 400 VALIDATION_ERROR} sur le premier champ en cause, sans
     * reprendre la valeur reçue. L'absence de la référence avec {@code SUCCEEDED} est un refus métier, contrôlé par
     * {@link #checkOutcome}.
     */
    static RefundOutcomeOrder outcomeOrder(UUID refundId, RefundOutcomeRequest body) {
        if (body == null) {
            throw PaymentException.invalid(null, "Corps de requête absent : un objet JSON est attendu.");
        }
        RefundRecordedOutcome outcome = recordedOutcome(body.outcome());
        if (body.comment() == null || body.comment().isBlank()) {
            throw PaymentException.invalid("comment", "Le commentaire est obligatoire.");
        }
        checkText("comment", body.comment());
        String reference = body.providerReference();
        if (reference != null) {
            if (outcome == RefundRecordedOutcome.FAILED) {
                throw PaymentException.invalid(
                        "providerReference", "La référence chez Wave ne se donne qu'avec l'issue SUCCEEDED.");
            }
            if (reference.isBlank()
                    || reference.codePointCount(0, reference.length()) > PROVIDER_REFERENCE_MAX_LENGTH
                    || PaymentRules.hasForbiddenControl(reference)) {
                throw PaymentException.invalid(
                        "providerReference",
                        "La référence chez Wave compte de 1 à " + PROVIDER_REFERENCE_MAX_LENGTH + " caractères.");
            }
        }
        return new RefundOutcomeOrder(refundId, outcome, body.comment(), reference);
    }

    private static RefundRecordedOutcome recordedOutcome(String value) {
        for (RefundRecordedOutcome outcome : RefundRecordedOutcome.values()) {
            if (outcome.name().equals(value)) {
                return outcome;
            }
        }
        throw PaymentException.invalid("outcome", "L'issue vaut SUCCEEDED ou FAILED.");
    }

    /**
     * Refus métier d'une saisie, dans l'ordre du contrat : {@code 409 REFUND_OUTCOME_NOT_ALLOWED} (remboursement pas
     * {@code UNCONFIRMED}, {@code MANUAL}, ou renvois par le cœur pas encore épuisés), puis
     * {@code 422 REFUND_PROVIDER_REFERENCE_REQUIRED}.
     */
    static void checkOutcome(StoredRefund refund, RefundOutcomeOrder order) {
        if (refund.mode() != RefundMode.PROVIDER
                || refund.status() != RefundStatus.UNCONFIRMED
                || refund.supportCheckRequiredAt() == null) {
            throw new PaymentException(
                    PaymentErrorCode.REFUND_OUTCOME_NOT_ALLOWED,
                    "L'issue de ce remboursement ne peut pas être notée.");
        }
        if (order.outcome() == RefundRecordedOutcome.SUCCEEDED && order.providerReference() == null) {
            throw new PaymentException(
                    PaymentErrorCode.REFUND_PROVIDER_REFERENCE_REQUIRED,
                    "La référence du remboursement chez Wave est obligatoire.");
        }
    }

    /** Forme canonique d'une saisie, pour l'idempotence ; seule son empreinte est conservée. */
    static String outcomeFingerprint(RefundOutcomeOrder order) {
        return "refundId=" + order.refundId()
                + "|outcome=" + order.outcome()
                + "|comment=" + sized(order.comment())
                + "|providerReference=" + sized(order.providerReference());
    }

    private static RefundMode mode(String value) {
        for (RefundMode mode : RefundMode.values()) {
            if (mode.name().equals(value)) {
                return mode;
            }
        }
        throw PaymentException.invalid("mode", "Le mode vaut PROVIDER ou MANUAL.");
    }

    private static void checkText(String field, String text) {
        if (text.codePointCount(0, text.length()) > TEXT_MAX_LENGTH) {
            throw PaymentException.invalid(
                    field, "Le champ " + field + " ne doit pas dépasser " + TEXT_MAX_LENGTH + " caractères.");
        }
        if (PaymentRules.hasForbiddenControl(text)) {
            throw PaymentException.invalid(field, "Le champ " + field + " contient un caractère non autorisé.");
        }
    }

    /**
     * Refus métier, dans l'ordre du contrat : {@code 409 REFUND_NOT_ALLOWED}, {@code 422
     * REFUND_PROVIDER_NOT_SUPPORTED}, {@code 422 REFUND_PARTIAL_NOT_ALLOWED}, {@code 409 REFUND_ALREADY_REFUNDED},
     * {@code 409 REFUND_PENDING} ; puis {@code 422 REFUND_DETAILS_REQUIRED}, que l'ordre du contrat ne cite pas.
     */
    static void check(StoredPayment payment, RefundOrder order, boolean providerAvailable) {
        if (payment.status() != PaymentStatus.SUCCEEDED) {
            throw new PaymentException(
                    PaymentErrorCode.REFUND_NOT_ALLOWED, "Ce paiement n'a pas réussi : rien à rembourser.");
        }
        if (order.mode() == RefundMode.PROVIDER
                && (!providerAvailable
                        || payment.method() != PaymentMethod.WAVE
                        || payment.channel() != PaymentChannel.ONLINE_CHECKOUT
                        || payment.providerReference() == null)) {
            throw new PaymentException(
                    PaymentErrorCode.REFUND_PROVIDER_NOT_SUPPORTED,
                    "Le remboursement par le fournisseur n'est pas disponible pour ce paiement : saisir un"
                            + " remboursement manuel.");
        }
        if (order.amountXof() != payment.amountXof()) {
            throw new PaymentException(
                    PaymentErrorCode.REFUND_PARTIAL_NOT_ALLOWED, "Seul le montant payé en entier se rembourse.");
        }
        if (payment.refundedAmountXof() > 0) {
            throw new PaymentException(PaymentErrorCode.REFUND_ALREADY_REFUNDED, "Ce paiement est déjà remboursé.");
        }
        if (payment.pendingRefundAmountXof() > 0) {
            throw new PaymentException(
                    PaymentErrorCode.REFUND_PENDING,
                    "Un remboursement de ce paiement est en attente ou à vérifier.");
        }
        if (order.mode() == RefundMode.MANUAL && order.manualDetails() == null) {
            throw new PaymentException(
                    PaymentErrorCode.REFUND_DETAILS_REQUIRED,
                    "Un remboursement manuel exige la description de l'opération.");
        }
    }

    /** Forme canonique d'une demande, pour l'idempotence ; seule son empreinte est conservée. */
    static String fingerprint(RefundOrder order) {
        return "paymentId=" + order.paymentId()
                + "|amountXof=" + order.amountXof()
                + "|mode=" + order.mode()
                + "|reason=" + sized(order.reason())
                + "|manualDetails=" + sized(order.manualDetails());
    }

    private static String sized(String text) {
        return text == null ? "-" : text.length() + ":" + text;
    }
}
