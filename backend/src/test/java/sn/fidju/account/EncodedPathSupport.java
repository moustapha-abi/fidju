package sn.fidju.account;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse.BodyHandlers;
import java.util.List;
import java.util.UUID;

/**
 * Client HTTP brut pour les tests de chemin : {@link java.net.http.HttpClient} envoie le chemin tel qu'écrit (aucune
 * normalisation, aucun décodage), contrairement à MockMvc. Sert à vérifier que {@code requestOtp} et {@code verifyOtp}
 * ne sont pas servies par un chemin qui désigne la même route une fois décodé ou normalisé.
 */
final class EncodedPathSupport {

    static final String REQUESTS = "/api/v1/auth/otp/requests";
    static final String VERIFICATIONS = "/api/v1/auth/otp/verifications";

    private static final HttpClient CLIENT = HttpClient.newHttpClient();

    private EncodedPathSupport() {}

    /** Écritures du chemin de {@code verifyOtp} qui ne sont pas son chemin exact. */
    static List<String> variantsOfVerifications() {
        return List.of(
                "/api/v1/auth/otp/verificat%69ons",
                "/api/v1/auth/otp/%76erifications",
                "/api/v1/auth/otp/verifications;x=1",
                "/api/v1/auth/otp/verifications/",
                "/api/v1/auth/otp//verifications",
                "/api/v1/auth/otp/./verifications");
    }

    /** Écritures du chemin de {@code requestOtp} qui ne sont pas son chemin exact. */
    static List<String> variantsOfRequests() {
        return List.of(
                "/api/v1/auth/otp/reque%73ts",
                "/api/v1/auth/otp/%72equests",
                "/api/v1/auth/otp/requests;x=1",
                "/api/v1/auth/otp/requests/",
                "/api/v1/auth/otp//requests",
                "/api/v1/auth/otp/./requests");
    }

    /** Statut de la réponse à un {@code POST} du chemin tel quel, ou -1 si la connexion est coupée (appel non servi). */
    static int post(int port, String rawPath, String body) {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + rawPath))
                .header("Content-Type", "application/json")
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .POST(BodyPublishers.ofString(body))
                .build();
        try {
            return CLIENT.send(request, BodyHandlers.ofString()).statusCode();
        } catch (IOException e) {
            return -1;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return -1;
        }
    }

    static String verifyBody(UUID otpRequestId, String phone, String code) {
        return "{\"otpRequestId\":\"" + otpRequestId + "\",\"phoneNumber\":\"" + phone + "\",\"code\":\"" + code + "\"}";
    }

    static String requestBody(String phone) {
        return "{\"phoneNumber\":\"" + phone + "\"}";
    }
}
