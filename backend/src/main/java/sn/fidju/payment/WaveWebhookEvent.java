package sn.fidju.payment;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.math.BigDecimal;
import java.util.Optional;
import java.util.Set;

/**
 * Événement de la notification serveur de Wave, réduit à ce que le cœur lit. Le contrat ne fixe pas le format
 * ({@code ProviderWebhookPayload}) et le compte marchand n'est pas ouvert (L0-H3) : les noms de champs supposés sont
 * {@code id}, {@code type}, {@code data.id} (session), {@code data.amount}, {@code data.currency},
 * {@code data.payment_status}, {@code data.transaction_id} et {@code data.last_payment_error.code}, <strong>à confirmer
 * sur la documentation marchande</strong>. Tout autre champ (numéro, nom du payeur) n'est jamais lu, gardé ni
 * journalisé.
 *
 * @param amountXof montant en francs CFA entiers ; {@code null} hors d'un succès, ou s'il n'est pas un entier
 * @param failureReason cause normalisée d'un échec, {@code null} pour tout autre événement ; le code brut de Wave, lu ici
 *     seulement, n'est ni gardé ni journalisé
 */
record WaveWebhookEvent(
        String id,
        String type,
        Kind kind,
        String sessionId,
        Long amountXof,
        String currency,
        String transactionId,
        PaymentFailureReason failureReason) {

    enum Kind {
        SUCCESS,
        FAILURE,
        OTHER
    }

    /** Ni la référence de session ni celle de la transaction : jamais dans un journal. */
    @Override
    public String toString() {
        return "WaveWebhookEvent[id=" + id + ", type=" + type + ", amountXof=" + amountXof + ", currency=" + currency
                + ", failureReason=" + failureReason + "]";
    }

    static final String COMPLETED = "checkout.session.completed";
    static final String PAYMENT_FAILED = "checkout.session.payment_failed";

    /**
     * Codes de {@code last_payment_error} par lesquels Wave nomme la cause d'un refus, relevés sur sa documentation
     * (L0-H3, section 10). Le code générique {@code payment-failure} n'en est pas un.
     */
    private static final Set<String> DECLINE_CODES = Set.of(
            "blocked-account",
            "cross-border-payment-not-allowed",
            "customer-age-restricted",
            "insufficient-funds",
            "kyb-limits-exceeded",
            "payer-mobile-mismatch");

    /** Longueur des colonnes de texte de V66. */
    private static final int MAX_LENGTH = 100;

    private static final ObjectMapper JSON = new ObjectMapper();

    /**
     * Vide si le corps est illisible : pas un objet JSON, sans {@code id} ni {@code type}, ou événement de session sans
     * {@code data.id} ; succès sans montant lisible.
     */
    static Optional<WaveWebhookEvent> parse(byte[] body) {
        JsonNode root;
        try {
            root = JSON.readTree(body);
        } catch (IOException e) {
            return Optional.empty();
        }
        if (root == null || !root.isObject()) {
            return Optional.empty();
        }
        String id = text(root.path("id"));
        String type = text(root.path("type"));
        if (id == null || type == null) {
            return Optional.empty();
        }
        JsonNode data = root.path("data");
        String sessionId = text(data.path("id"));
        String transactionId = text(data.path("transaction_id"));
        Kind kind = Kind.OTHER;
        Long amount = null;
        PaymentFailureReason failure = null;
        if (COMPLETED.equals(type) && "succeeded".equals(text(data.path("payment_status")))) {
            kind = Kind.SUCCESS;
            amount = amount(data.path("amount"));
            if (sessionId == null || amount == null) {
                return Optional.empty();
            }
        } else if (PAYMENT_FAILED.equals(type)) {
            kind = Kind.FAILURE;
            if (sessionId == null) {
                return Optional.empty();
            }
            failure = failureReason(text(data.path("last_payment_error").path("code")));
        }
        return Optional.of(new WaveWebhookEvent(
                id, type, kind, sessionId, amount, text(data.path("currency")), transactionId, failure));
    }

    private static PaymentFailureReason failureReason(String code) {
        return code != null && DECLINE_CODES.contains(code)
                ? PaymentFailureReason.PROVIDER_DECLINED
                : PaymentFailureReason.PROVIDER_ERROR;
    }

    /** Texte non vide, assez court, fait de caractères d'identifiant seulement ; sinon {@code null}. */
    private static String text(JsonNode node) {
        String value = node.isTextual() ? node.asText() : "";
        return value.length() <= MAX_LENGTH && value.matches("[A-Za-z0-9._:-]+") ? value : null;
    }

    /** Entier de francs CFA, écrit en texte ou en nombre ; {@code null} s'il n'est pas un entier positif. */
    private static Long amount(JsonNode node) {
        String value = node.isTextual() || node.isNumber() ? node.asText() : "";
        if (!value.matches("[0-9]{1,15}(\\.0{1,2})?")) {
            return null;
        }
        return new BigDecimal(value).longValueExact();
    }
}
