package sn.fidju.driver;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * Règles de la validation d'une remise de caisse ({@code validateCashHandover}, L1-DRV-02, ADR 0012), reprises du contrat
 * ({@code CashHandoverValidation}) : montant remis en francs CFA entiers, écart calculé par le serveur, commentaire exigé
 * pour un écart non nul. Aucune règle de montant n'est ajoutée au contrat : ni plafond, ni refus d'un excédent.
 */
final class CashHandoverRules {

    static final String RECEIVED_FIELD = "receivedAmountXof";
    static final String COMMENT_FIELD = "comment";

    /** {@code CashHandoverValidation.comment} : au plus 1000 caractères. */
    static final int COMMENT_MAX_LENGTH = 1000;

    private CashHandoverRules() {}

    /** Corps {@code CashHandoverValidation} contrôlé. Le commentaire peut contenir des données personnelles. */
    record Validation(long receivedAmountXof, String comment) {

        @Override
        public String toString() {
            return "Validation[receivedAmountXof=" + receivedAmountXof + ", commentaire masqué]";
        }
    }

    /**
     * Corps {@code CashHandoverValidation} contrôlé : {@code receivedAmountXof} obligatoire, entier JSON qui tient dans un
     * {@code long}, au moins 0 (un décimal, même {@code 500.0}, un texte, un booléen ou {@code null} sont refusés) ;
     * {@code comment} facultatif, au plus 1000 caractères, sans caractère de contrôle autre que la tabulation et les fins
     * de ligne (même règle que le motif d'écart d'un encaissement). Un commentaire vide ou fait seulement d'espaces est
     * tenu pour absent : le contrat ne fixe pas de longueur minimale, et un champ de saisie laissé vide au back-office ne
     * vaut pas commentaire. Les messages ne recopient jamais la valeur reçue.
     *
     * @throws DriverException {@code 400 VALIDATION_ERROR} sur le premier champ en cause
     */
    static Validation validation(JsonNode receivedAmountXof, String comment) {
        long received = receivedAmountXof(receivedAmountXof);
        String kept = comment == null || comment.isBlank() ? null : comment;
        if (kept != null) {
            if (kept.codePointCount(0, kept.length()) > COMMENT_MAX_LENGTH) {
                throw DriverException.invalid(
                        COMMENT_FIELD, "Le commentaire ne doit pas dépasser " + COMMENT_MAX_LENGTH + " caractères.");
            }
            if (hasForbiddenControl(kept)) {
                throw DriverException.invalid(
                        COMMENT_FIELD, "Le commentaire contient un caractère de contrôle non autorisé.");
            }
        }
        return new Validation(received, kept);
    }

    /**
     * Montant remis lu tel qu'il est écrit dans le corps JSON.
     *
     * @throws DriverException {@code 400 VALIDATION_ERROR} sur {@code receivedAmountXof}
     */
    static long receivedAmountXof(JsonNode value) {
        if (value == null || value.isNull() || value.isMissingNode()) {
            throw DriverException.invalid(RECEIVED_FIELD, "Le montant remis est obligatoire.");
        }
        if (!value.isIntegralNumber() || !value.canConvertToLong() || value.longValue() < 0) {
            throw DriverException.invalid(
                    RECEIVED_FIELD, "Le montant remis doit être un nombre entier de francs CFA, au moins 0.");
        }
        return value.longValue();
    }

    /**
     * Écart de la remise : montant remis moins montant attendu ({@code CashHandover.discrepancyXof}), négatif si manque.
     *
     * @throws ArithmeticException si la différence dépasse un {@code long} (jamais d'arrondi ni de troncature)
     */
    static long discrepancy(long receivedAmountXof, long expectedAmountXof) {
        return Math.subtractExact(receivedAmountXof, expectedAmountXof);
    }

    /** Vrai si l'écart est non nul et qu'aucun commentaire n'est donné : {@code 422 DISCREPANCY_COMMENT_REQUIRED}. */
    static boolean commentMissing(long discrepancyXof, String comment) {
        return discrepancyXof != 0 && comment == null;
    }

    /** Caractère de contrôle autre que la tabulation, le saut de ligne et le retour chariot. */
    static boolean hasForbiddenControl(String text) {
        return text.codePoints().anyMatch(c -> Character.isISOControl(c) && c != '\t' && c != '\n' && c != '\r');
    }

    /** Texte précédé de sa longueur, pour qu'aucun texte ne puisse imiter un autre champ ; {@code -} pour absent. */
    static String sized(String text) {
        return text == null ? "-" : text.length() + ":" + text;
    }
}
