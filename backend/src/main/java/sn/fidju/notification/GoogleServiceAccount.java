package sn.fidju.notification;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;

/**
 * Compte de service Google lu dans son fichier JSON (hors du dépôt) et jeton d'accès OAuth2 (flux « JWT bearer » :
 * assertion signée en RS256, échangée contre un jeton d'accès de portée {@code firebase.messaging}). Aucune bibliothèque
 * Google : le JDK signe, le client HTTP du JDK appelle le point d'accès des jetons. Le jeton d'accès est gardé en mémoire
 * jusqu'à une minute avant son échéance.
 *
 * <p>Ni la clé privée, ni l'assertion, ni le jeton d'accès, ni le corps des réponses n'entrent dans un message
 * d'erreur, une trace ou un journal : {@link #toString()} les masque et les exceptions ont un message fixe.
 */
final class GoogleServiceAccount {

    static final String SCOPE = "https://www.googleapis.com/auth/firebase.messaging";
    static final URI DEFAULT_TOKEN_URI = URI.create("https://oauth2.googleapis.com/token");
    private static final Duration ASSERTION_VALIDITY = Duration.ofHours(1);
    private static final Duration REFRESH_MARGIN = Duration.ofMinutes(1);
    private static final int MAX_RESPONSE_BYTES = 64 * 1024;
    private static final ObjectMapper JSON = new ObjectMapper();

    private final String clientEmail;
    private final PrivateKey privateKey;
    private final URI tokenUri;
    private final Clock clock;

    private String accessToken;
    private Instant accessTokenExpiry = Instant.MIN;

    GoogleServiceAccount(String clientEmail, PrivateKey privateKey, URI tokenUri, Clock clock) {
        this.clientEmail = clientEmail;
        this.privateKey = privateKey;
        this.tokenUri = tokenUri;
        this.clock = clock;
    }

    /**
     * Lit le fichier JSON d'un compte de service.
     *
     * @throws IllegalStateException si le fichier est illisible ou incomplet ; message fixe, sans valeur du fichier
     */
    static GoogleServiceAccount load(Path file, Clock clock) {
        JsonNode root;
        try {
            root = JSON.readTree(Files.readAllBytes(file));
        } catch (IOException | RuntimeException e) {
            throw new IllegalStateException("Le fichier du compte de service FCM est illisible.");
        }
        String email = text(root, "client_email");
        String pem = text(root, "private_key");
        String tokenUri = text(root, "token_uri");
        if (email == null || pem == null) {
            throw new IllegalStateException("Le fichier du compte de service FCM n'a pas client_email et private_key.");
        }
        try {
            return new GoogleServiceAccount(
                    email, parsePrivateKey(pem), tokenUri == null ? DEFAULT_TOKEN_URI : URI.create(tokenUri), clock);
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            throw new IllegalStateException("La clé privée du compte de service FCM est invalide.");
        }
    }

    URI tokenUri() {
        return tokenUri;
    }

    private static String text(JsonNode root, String field) {
        JsonNode node = root.get(field);
        return node == null || !node.isTextual() || node.asText().isBlank() ? null : node.asText();
    }

    private static PrivateKey parsePrivateKey(String pem) throws GeneralSecurityException {
        String body = pem.replace("-----BEGIN PRIVATE KEY-----", "")
                .replace("-----END PRIVATE KEY-----", "")
                .replaceAll("\\s", "");
        byte[] der = Base64.getDecoder().decode(body);
        return KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(der));
    }

    /**
     * Jeton d'accès valable, demandé au point d'accès des jetons si besoin.
     *
     * @throws IOException si l'échange échoue (réseau, statut non 2xx, réponse sans jeton) ; message fixe
     */
    synchronized String accessToken(HttpClient client, Duration timeout) throws IOException, InterruptedException {
        Instant now = clock.instant();
        if (accessToken != null && now.isBefore(accessTokenExpiry.minus(REFRESH_MARGIN))) {
            return accessToken;
        }
        String form = "grant_type=" + encode("urn:ietf:params:oauth:grant-type:jwt-bearer") + "&assertion="
                + encode(assertion(now));
        HttpRequest request = HttpRequest.newBuilder(tokenUri)
                .timeout(timeout)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form))
                .build();
        HttpResponse<java.io.InputStream> response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
        String body;
        try (java.io.InputStream stream = response.body()) {
            body = new String(stream.readNBytes(MAX_RESPONSE_BYTES), StandardCharsets.UTF_8);
        }
        if (response.statusCode() / 100 != 2) {
            throw new IOException("Jeton d'accès FCM refusé (statut " + response.statusCode() + ").");
        }
        JsonNode json;
        try {
            json = JSON.readTree(body);
        } catch (IOException e) {
            throw new IOException("Réponse du service de jetons illisible.");
        }
        String token = text(json, "access_token");
        long expiresIn = json.path("expires_in").asLong(0);
        if (token == null || expiresIn <= 0) {
            throw new IOException("Réponse du service de jetons sans jeton d'accès.");
        }
        accessToken = token;
        accessTokenExpiry = now.plusSeconds(expiresIn);
        return token;
    }

    /** Oublie le jeton d'accès gardé (par exemple après un refus d'authentification de FCM). */
    synchronized void invalidate() {
        accessToken = null;
        accessTokenExpiry = Instant.MIN;
    }

    private String assertion(Instant now) throws IOException {
        try {
            String header = base64Url(JSON.writeValueAsBytes(Map.of("alg", "RS256", "typ", "JWT")));
            String claims = base64Url(JSON.writeValueAsBytes(Map.of(
                    "iss", clientEmail,
                    "scope", SCOPE,
                    "aud", tokenUri.toString(),
                    "iat", now.getEpochSecond(),
                    "exp", now.plus(ASSERTION_VALIDITY).getEpochSecond())));
            String signingInput = header + "." + claims;
            Signature signature = Signature.getInstance("SHA256withRSA");
            signature.initSign(privateKey);
            signature.update(signingInput.getBytes(StandardCharsets.US_ASCII));
            return signingInput + "." + base64Url(signature.sign());
        } catch (GeneralSecurityException e) {
            throw new IOException("Signature de l'assertion impossible.");
        }
    }

    private static String base64Url(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    @Override
    public String toString() {
        return "GoogleServiceAccount[masqué]";
    }
}
