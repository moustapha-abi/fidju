package sn.fidju.account;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Jetons du passager par l'échange d'un ticket signé auprès de Keycloak (ADR 0077, option B ; ADR 0086) : un ticket ES256
 * neuf ({@link PassengerTicketSigner}) est présenté au point de jeton du royaume, flux {@code password} du client
 * {@code fidju-passenger-app}, dont le flux dédié (extension {@code infra/keycloak/extension-ticket}) ne lit que le
 * ticket. Les jetons sont émis et signés par Keycloak ; le cœur les transmet tels quels.
 *
 * <p><b>Requête</b> : {@code POST}, {@code application/x-www-form-urlencoded}, quatre champs : {@code grant_type=password},
 * {@code client_id=fidju-passenger-app}, {@code scope=offline_access} (session hors ligne de l'ADR 0086 ; c'est la valeur
 * jouée par l'essai de l'extension, {@code essayer-ticket.sh}, qui ne demande jamais {@code openid} : sans lui, Keycloak ne
 * rend pas de jeton d'identité, que le contrat laisse facultatif), {@code fidju_ticket}.
 *
 * <p><b>Un seul envoi, jamais deux</b> : un ticket est à usage unique, un second envoi serait refusé (rejeu) et ne ferait
 * que fausser le motif. Ce code ne réessaie jamais, et il écarte les deux rejeux silencieux du client HTTP historique du
 * JDK ({@code HttpURLConnection}) en ne l'utilisant pas : (1) {@code HttpURLConnection} renvoie seul un {@code POST} après
 * une coupure sur une connexion gardée ({@code sun.net.http.retryPost}, réglage global de la JVM, vrai par défaut) ; le
 * client {@code java.net.http} ne renvoie une requête non idempotente que si {@code jdk.httpclient.enableAllMethodRetry}
 * est posé, ce que ce code ne fait pas (essai : {@code KeycloakPassengerTokenIssuerTests}, coupure sur une connexion
 * gardée : une requête par appel, aucun renvoi) ; (2) {@code HttpURLConnection} suit des redirections : le client est ici
 * construit avec {@code Redirect.NEVER}, et un {@code 3xx} est un échec comme un autre. Sans mandataire non plus
 * ({@code NO_PROXY}) : le ticket ne passe que par la connexion directe au Keycloak interne.
 *
 * <p><b>Réponse</b> : seul {@code 200} avec {@code access_token} et {@code refresh_token} non vides et {@code expires_in}
 * et {@code refresh_expires_in} entiers strictement positifs donne des jetons. {@code refresh_expires_in} à {@code 0}
 * (session hors ligne sans durée maximale), absent, texte ou négatif : échec (contrat, {@code TokenResponse}).
 *
 * <p><b>Refus</b> : {@code 400 invalid_grant} dont {@code error_description} est {@code fidju_account_not_passenger} ou
 * {@code fidju_account_disabled} : {@link PassengerLoginException}, comme le contrôle du compte par le cœur. Tout autre
 * résultat (autre refus, dont {@code fidju_ticket_refused} et {@code fidju_account_action_required}, {@code 5xx},
 * redirection, délai dépassé, coupure, corps illisible ou incomplet) : {@link KeycloakAdminException} à message fixe.
 *
 * <p><b>Journaux</b> : ni ticket, ni jeton, ni clé, ni numéro, ni texte de Keycloak. Un échec écrit un avertissement avec
 * son seul motif, pris dans la liste fermée {@link Failure}. Les messages d'exception sont fixes, sans cause chaînée (le
 * message d'une exception du client HTTP peut reprendre l'adresse appelée).
 */
final class KeycloakPassengerTokenIssuer implements PassengerTokenIssuer {

    /** Seul client autorisé à présenter un ticket (réglage {@code client_id} de l'extension). */
    static final String CLIENT_ID = "fidju-passenger-app";

    /** Session hors ligne (ADR 0086). */
    static final String SCOPE = "offline_access";

    static final String ACCOUNT_NOT_PASSENGER = "fidju_account_not_passenger";
    static final String ACCOUNT_DISABLED = "fidju_account_disabled";
    static final String TICKET_REFUSED = "fidju_ticket_refused";
    static final String ACCOUNT_ACTION_REQUIRED = "fidju_account_action_required";

    private static final Logger log = LoggerFactory.getLogger(KeycloakPassengerTokenIssuer.class);
    private static final ObjectMapper JSON = new ObjectMapper();

    /** Motifs d'échec journalisés : liste fermée, jamais un texte de Keycloak. */
    enum Failure {
        UNREACHABLE,
        TIMED_OUT,
        INTERRUPTED,
        SERVER_ERROR,
        UNEXPECTED_STATUS,
        TICKET_REFUSED,
        ACCOUNT_ACTION_REQUIRED,
        OTHER_REFUSAL,
        UNREADABLE_RESPONSE,
        INCOMPLETE_TOKENS
    }

    private final PassengerTicketSigner signer;
    private final HttpClient http;
    private final URI tokenUri;
    private final Duration connectTimeout;
    private final Duration readTimeout;
    private final Clock clock;

    /**
     * @param http client construit sans redirection ni mandataire (voir {@link PassengerTicketConfiguration})
     */
    KeycloakPassengerTokenIssuer(
            PassengerTicketSigner signer,
            HttpClient http,
            URI tokenUri,
            Duration connectTimeout,
            Duration readTimeout,
            Clock clock) {
        this.signer = Objects.requireNonNull(signer, "signer");
        this.http = Objects.requireNonNull(http, "http");
        this.tokenUri = Objects.requireNonNull(tokenUri, "tokenUri");
        this.connectTimeout = Objects.requireNonNull(connectTimeout, "connectTimeout");
        this.readTimeout = Objects.requireNonNull(readTimeout, "readTimeout");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public PassengerTokens issueFor(UUID userId) {
        Objects.requireNonNull(userId, "userId");
        // Ticket neuf, fabriqué juste avant l'envoi, à l'heure de l'horloge du cœur.
        String ticket = signer.sign(userId, clock.instant());
        String form = "grant_type=password"
                + "&client_id=" + CLIENT_ID
                + "&scope=" + SCOPE
                + "&fidju_ticket=" + URLEncoder.encode(ticket, StandardCharsets.UTF_8);
        HttpRequest request = HttpRequest.newBuilder(tokenUri)
                .timeout(readTimeout)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(form))
                .build();
        HttpResponse<byte[]> response = exchange(request);
        return interpret(response.statusCode(), response.body());
    }

    /** Un seul envoi, borné dans le temps (connexion et réponse, corps compris). */
    private HttpResponse<byte[]> exchange(HttpRequest request) {
        CompletableFuture<HttpResponse<byte[]>> pending = http.sendAsync(request, HttpResponse.BodyHandlers.ofByteArray());
        try {
            return pending.get(connectTimeout.plus(readTimeout).toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            pending.cancel(true);
            throw failure(Failure.TIMED_OUT, null);
        } catch (InterruptedException e) {
            pending.cancel(true);
            Thread.currentThread().interrupt();
            throw failure(Failure.INTERRUPTED, null);
        } catch (ExecutionException e) {
            // Coupure, connexion refusée, délai du client : jamais de nouvel envoi. Ni message ni cause gardés.
            throw failure(e.getCause() instanceof java.net.http.HttpTimeoutException ? Failure.TIMED_OUT
                    : Failure.UNREACHABLE, null);
        }
    }

    private PassengerTokens interpret(int status, byte[] body) {
        if (status == 200) {
            return tokens(body);
        }
        if (status == 400) {
            JsonNode error = parse(body);
            if (error != null && error.path("error").isTextual() && "invalid_grant".equals(error.get("error").textValue())) {
                String code = error.path("error_description").isTextual() ? error.get("error_description").textValue() : "";
                switch (code) {
                    case ACCOUNT_NOT_PASSENGER:
                        throw new PassengerLoginException(PassengerLoginException.Reason.NOT_A_PASSENGER_ACCOUNT);
                    case ACCOUNT_DISABLED:
                        throw new PassengerLoginException(PassengerLoginException.Reason.ACCOUNT_DISABLED);
                    case TICKET_REFUSED:
                        throw failure(Failure.TICKET_REFUSED, status);
                    case ACCOUNT_ACTION_REQUIRED:
                        throw failure(Failure.ACCOUNT_ACTION_REQUIRED, status);
                    default:
                        throw failure(Failure.OTHER_REFUSAL, status);
                }
            }
            throw failure(Failure.OTHER_REFUSAL, status);
        }
        throw failure(status >= 500 ? Failure.SERVER_ERROR : Failure.UNEXPECTED_STATUS, status);
    }

    private PassengerTokens tokens(byte[] body) {
        JsonNode json = parse(body);
        if (json == null) {
            throw failure(Failure.UNREADABLE_RESPONSE, 200);
        }
        String accessToken = text(json, "access_token");
        String refreshToken = text(json, "refresh_token");
        Integer expiresIn = positiveSeconds(json, "expires_in");
        Integer refreshExpiresIn = positiveSeconds(json, "refresh_expires_in");
        if (accessToken == null || refreshToken == null || expiresIn == null || refreshExpiresIn == null) {
            throw failure(Failure.INCOMPLETE_TOKENS, 200);
        }
        return new PassengerTokens(accessToken, refreshToken, text(json, "id_token"), expiresIn, refreshExpiresIn);
    }

    private static JsonNode parse(byte[] body) {
        try {
            JsonNode node = JSON.readTree(body);
            return node != null && node.isObject() ? node : null;
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    /** Texte non vide, ou {@code null}. */
    private static String text(JsonNode json, String field) {
        JsonNode node = json.get(field);
        return node != null && node.isTextual() && !node.textValue().isBlank() ? node.textValue() : null;
    }

    /** Entier de 1 à {@link Integer#MAX_VALUE}, ou {@code null} (absent, texte, décimal, nul, négatif, trop grand). */
    private static Integer positiveSeconds(JsonNode json, String field) {
        JsonNode node = json.get(field);
        if (node == null || !node.isIntegralNumber() || !node.canConvertToInt() || node.intValue() < 1) {
            return null;
        }
        return node.intValue();
    }

    /** Échec à message fixe, sans cause ; le seul motif est journalisé. */
    private static KeycloakAdminException failure(Failure reason, Integer status) {
        log.warn("Échange du ticket du passager en échec (motif : {}).", reason);
        String message = status == null
                ? "Keycloak injoignable : échange du ticket du passager."
                : "Échec de Keycloak : échange du ticket du passager (statut " + status + ").";
        return new KeycloakAdminException(message, status);
    }
}
