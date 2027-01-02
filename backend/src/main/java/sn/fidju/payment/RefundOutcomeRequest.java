package sn.fidju.payment;

/** Corps {@code RefundOutcomeRecord} tel que reçu, contrôlé par {@link RefundRules}. */
record RefundOutcomeRequest(String outcome, String comment, String providerReference) {

    @Override
    public String toString() {
        return "RefundOutcomeRequest[masquée]";
    }
}
