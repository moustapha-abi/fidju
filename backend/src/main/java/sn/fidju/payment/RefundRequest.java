package sn.fidju.payment;

import com.fasterxml.jackson.databind.JsonNode;

/** Corps {@code RefundCreate} tel que reçu, contrôlé par {@link RefundRules}. */
record RefundRequest(JsonNode amountXof, String reason, String mode, String manualDetails) {

    @Override
    public String toString() {
        return "RefundRequest[masquée]";
    }
}
