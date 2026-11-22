package sn.fidju.notification;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Adaptateur FCM HTTP v1 : {@code POST {base}/v1/projects/{projet}/messages:send}, jeton d'accès OAuth2 du compte de
 * service ({@link GoogleServiceAccount}). Client HTTP du JDK : certificat vérifié par le magasin de confiance du JDK,
 * aucune redirection suivie, délais bornés.
 *
 * <p>Résultat sans exception ({@link PushSender}). Jeton invalide : seulement {@code 404} avec le code d'erreur FCM
 * {@code UNREGISTERED}, ou {@code 400 INVALID_ARGUMENT} dont la violation porte sur le champ {@code message.token}. Un
 * {@code 404} sans {@code UNREGISTERED} (projet inconnu, mauvaise adresse) n'est pas un jeton invalide : il ne supprime
 * aucune installation. Les autres refus ({@code 401}, {@code 403}, {@code 429}, {@code 5xx}), un délai dépassé et une
 * erreur réseau rendent {@link PushOutcome#FAILED}.
 *
 * <p>Journal : catégorie et statut seulement ({@code WARN}). Ni le jeton, ni le texte, ni les données, ni le corps ou
 * les en-têtes d'une requête ou d'une réponse n'y entrent, à aucun niveau. Le client du JDK n'écrit aucun journal
 * applicatif.
 */
final class FcmPushSender implements PushSender {

    private static final Logger log = LoggerFactory.getLogger(FcmPushSender.class);
    private static final int MAX_RESPONSE_BYTES = 64 * 1024;
    private static final ObjectMapper JSON = new ObjectMapper();

    private final HttpClient client;
    private final GoogleServiceAccount account;
    private final URI sendUri;
    private final Duration readTimeout;

    FcmPushSender(HttpClient client, GoogleServiceAccount account, URI apiBase, String projectId, Duration readTimeout) {
        this.client = client;
        this.account = account;
        this.readTimeout = readTimeout;
        String base = apiBase.toString().replaceAll("/+$", "");
        this.sendUri = URI.create(base + "/v1/projects/" + projectId + "/messages:send");
    }

    /** Client HTTP du JDK : TLS vérifié, pas de redirection, délai de connexion borné. */
    static HttpClient httpClient(Duration connectTimeout) {
        return HttpClient.newBuilder()
                .connectTimeout(connectTimeout)
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    @Override
    public PushOutcome send(PushMessage message) {
        try {
            String accessToken = account.accessToken(client, readTimeout);
            HttpRequest request = HttpRequest.newBuilder(sendUri)
                    .timeout(readTimeout)
                    .header("Authorization", "Bearer " + accessToken)
                    .header("Content-Type", "application/json; charset=UTF-8")
                    .POST(HttpRequest.BodyPublishers.ofString(body(message), StandardCharsets.UTF_8))
                    .build();
            HttpResponse<InputStream> response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
            String responseBody;
            try (InputStream stream = response.body()) {
                responseBody = new String(stream.readNBytes(MAX_RESPONSE_BYTES), StandardCharsets.UTF_8);
            }
            return outcome(response.statusCode(), responseBody);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return failed("interrompu");
        } catch (IOException e) {
            // Pas de message de l'exception : il peut citer l'adresse ou un fragment de réponse.
            return failed("erreur réseau ou réponse illisible");
        } catch (RuntimeException e) {
            return failed("erreur inattendue " + e.getClass().getSimpleName());
        }
    }

    private PushOutcome outcome(int status, String responseBody) {
        if (status / 100 == 2) {
            return PushOutcome.SENT;
        }
        if (status == 401) {
            account.invalidate();
        }
        if (isInvalidToken(status, responseBody)) {
            log.info("FCM : jeton déclaré invalide (statut {}).", status);
            return PushOutcome.INVALID_TOKEN;
        }
        return failed("statut " + status);
    }

    private static PushOutcome failed(String reason) {
        log.warn("FCM : envoi impossible ({}).", reason);
        return PushOutcome.FAILED;
    }

    /** Corps de la requête ; les clés des données sont des chaînes, comme l'exige FCM. */
    private static String body(PushMessage message) throws IOException {
        ObjectNode root = JSON.createObjectNode();
        ObjectNode fcm = root.putObject("message");
        fcm.put("token", message.token());
        ObjectNode notification = fcm.putObject("notification");
        notification.put("title", message.title());
        notification.put("body", message.body());
        ObjectNode data = fcm.putObject("data");
        message.data().forEach(data::put);
        fcm.putObject("android").put("priority", "HIGH");
        return JSON.writeValueAsString(root);
    }

    static boolean isInvalidToken(int status, String responseBody) {
        if (status != 404 && status != 400) {
            return false;
        }
        JsonNode error;
        try {
            error = JSON.readTree(responseBody).path("error");
        } catch (IOException | RuntimeException e) {
            return false;
        }
        for (JsonNode detail : error.path("details")) {
            if (status == 404 && "UNREGISTERED".equals(detail.path("errorCode").asText())) {
                return true;
            }
            if (status == 400 && "INVALID_ARGUMENT".equals(error.path("status").asText())) {
                for (JsonNode violation : detail.path("fieldViolations")) {
                    if ("message.token".equals(violation.path("field").asText())) {
                        return true;
                    }
                }
            }
        }
        return false;
    }
}
