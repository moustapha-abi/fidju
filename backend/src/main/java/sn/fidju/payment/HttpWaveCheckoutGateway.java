package sn.fidju.payment;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Adaptateur HTTP de l'API Checkout de Wave : {@code POST {base-url}/v1/checkout/sessions}, {@code Authorization:
 * Bearer}, en-tête {@code Idempotency-Key} égal à l'identifiant du paiement, corps JSON {@code amount} (entier de francs
 * CFA écrit en texte), {@code currency} {@code XOF}, {@code client_reference}, {@code success_url} et {@code error_url}.
 * Réponse lue : {@code id}, {@code wave_launch_url} et, s'il est donné, {@code when_expires}. Format à confirmer avec la
 * documentation marchande de Wave (L0-H3).
 *
 * <p>L'appel a lieu dans la transaction du paiement, course verrouillée : une seule échéance, {@code read-timeout},
 * couvre la connexion, l'envoi et la réception complète de la réponse. Aucune redirection n'est suivie. Les messages
 * d'erreur ne reprennent ni l'adresse, ni la clé, ni le corps de la réponse.
 */
final class HttpWaveCheckoutGateway implements WaveCheckoutGateway {

    static final String SESSIONS_PATH = "/v1/checkout/sessions";

    /** Longueurs des colonnes {@code provider_reference} et {@code checkout_url} (V63). */
    private static final int MAX_ID_LENGTH = 100;

    private static final int MAX_URL_LENGTH = 2048;

    private static final ObjectMapper JSON = new ObjectMapper();

    private final HttpClient client;
    private final URI sessionsUri;
    private final String apiKey;
    private final String successUrl;
    private final String errorUrl;
    private final Duration deadline;

    HttpWaveCheckoutGateway(WaveCheckoutProperties properties) {
        this.client = HttpClient.newBuilder()
                .connectTimeout(properties.connectTimeout())
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        String base = properties.baseUrl().trim();
        this.sessionsUri = URI.create((base.endsWith("/") ? base.substring(0, base.length() - 1) : base) + SESSIONS_PATH);
        this.apiKey = properties.apiKey().trim();
        this.successUrl = properties.successUrl();
        this.errorUrl = properties.errorUrl();
        this.deadline = properties.readTimeout();
    }

    @Override
    public Session createSession(UUID paymentId, long amountXof) {
        Map<String, String> body = new LinkedHashMap<>();
        body.put("amount", Long.toString(amountXof));
        body.put("currency", "XOF");
        body.put("client_reference", paymentId.toString());
        body.put("success_url", successUrl);
        body.put("error_url", errorUrl);
        HttpResponse<String> response = exchange(HttpRequest.newBuilder(sessionsUri)
                .timeout(deadline)
                .header("Authorization", "Bearer " + apiKey)
                .header("Idempotency-Key", paymentId.toString())
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json(body), StandardCharsets.UTF_8))
                .build());
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new PaymentProviderException("statut HTTP " + response.statusCode());
        }
        return session(response.body());
    }

    private HttpResponse<String> exchange(HttpRequest request) {
        CompletableFuture<HttpResponse<String>> future =
                client.sendAsync(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        try {
            return future.get(deadline.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            future.cancel(true);
            throw new PaymentProviderException("délai dépassé");
        } catch (ExecutionException e) {
            throw new PaymentProviderException(
                    e.getCause() instanceof IOException cause
                            ? "échange impossible (" + cause.getClass().getSimpleName() + ")"
                            : "échange impossible");
        } catch (InterruptedException e) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            throw new PaymentProviderException("appel interrompu");
        }
    }

    private static Session session(String body) {
        JsonNode node;
        try {
            node = JSON.readTree(body);
        } catch (JsonProcessingException e) {
            throw new PaymentProviderException("réponse illisible");
        }
        String id = node.path("id").asText("");
        String launchUrl = node.path("wave_launch_url").asText("");
        if (id.isBlank()
                || id.length() > MAX_ID_LENGTH
                || !launchUrl.startsWith("https://")
                || launchUrl.length() > MAX_URL_LENGTH) {
            throw new PaymentProviderException("réponse sans identifiant de session ou sans adresse de paiement");
        }
        return new Session(id, launchUrl, expiry(node.path("when_expires").asText("")));
    }

    /** Expiration lue, ou {@code null} si elle est absente ou illisible : le cœur applique la durée par défaut. */
    private static Instant expiry(String value) {
        try {
            return value.isBlank() ? null : OffsetDateTime.parse(value).toInstant();
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private static String json(Map<String, String> body) {
        try {
            return JSON.writeValueAsString(body);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Corps de la session Wave non sérialisable.", e);
        }
    }
}
