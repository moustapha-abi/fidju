package sn.fidju.account.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandler;

/**
 * Réponses 401 et 403 au format Problem Details (RFC 9457) avec le champ {@code code} du contrat.
 *
 * <p>Le corps est le même quelle que soit la cause (jeton absent, mal formé, expiré, mal signé, client refusé) : il
 * n'aide pas un attaquant à distinguer les cas. Ni le jeton ni son contenu ne sont écrits dans la réponse ou les
 * journaux.
 */
final class ProblemResponses implements AuthenticationEntryPoint, AccessDeniedHandler {

    static final String PROBLEM_TYPE_BASE = "https://fidju.sn/problems/";

    private final ObjectMapper objectMapper;

    ProblemResponses(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Override
    public void commence(
            HttpServletRequest request, HttpServletResponse response, AuthenticationException authException)
            throws IOException {
        response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        write(request, response, HttpStatus.UNAUTHORIZED, "unauthenticated", "Authentification requise",
                "UNAUTHENTICATED", "Jeton d'accès absent, invalide ou expiré.");
    }

    @Override
    public void handle(
            HttpServletRequest request, HttpServletResponse response, AccessDeniedException accessDeniedException)
            throws IOException {
        write(request, response, HttpStatus.FORBIDDEN, "forbidden", "Accès refusé", "FORBIDDEN",
                "Le rôle de l'appelant ne permet pas cette opération.");
    }

    /**
     * Refus {@code 403} d'un contrôle d'entrée d'un jeton {@code DRIVER} ou {@code TABLET} ({@link CallingTabletFilter}),
     * au même format, avec le code du contrat. Le détail est fixe pour chaque code : il ne recopie rien du jeton.
     */
    void tabletRefusal(HttpServletRequest request, HttpServletResponse response, TabletRefusal refusal)
            throws IOException {
        write(request, response, HttpStatus.FORBIDDEN, refusal.slug(), refusal.title(), refusal.name(),
                refusal.detail());
    }

    /**
     * Refus {@code 429 RATE_LIMITED} d'un appel sans compte qui dépasse la limite de débit ({@link AnonymousAccessFilter}),
     * avec l'en-tête {@code Retry-After} en secondes. Le détail est fixe : il ne dit ni l'adresse ni le compteur en cause.
     */
    void rateLimited(HttpServletRequest request, HttpServletResponse response, long retryAfterSeconds)
            throws IOException {
        if (response.isCommitted()) {
            return;
        }
        response.setHeader(HttpHeaders.RETRY_AFTER, Long.toString(retryAfterSeconds));
        write(request, response, HttpStatus.TOO_MANY_REQUESTS, "rate-limited", "Trop de requêtes", "RATE_LIMITED",
                "Trop de requêtes sans compte : réessayer après le délai indiqué par Retry-After.");
    }

    /** {@code 429 RATE_LIMITED} sans {@code Retry-After} : {@code getSharedRide} sans limite configurée. */
    void sharedRideClosed(HttpServletRequest request, HttpServletResponse response) throws IOException {
        write(request, response, HttpStatus.TOO_MANY_REQUESTS, "rate-limited", "Trop de requêtes", "RATE_LIMITED",
                "Le suivi partagé n'est pas encore ouvert.");
    }

    /** Refus {@code 403 ACCOUNT_DISABLED} du jeton d'un compte désactivé ({@link DisabledAccountFilter}). */
    void accountDisabled(HttpServletRequest request, HttpServletResponse response) throws IOException {
        write(request, response, HttpStatus.FORBIDDEN, "account-disabled", "Compte désactivé", "ACCOUNT_DISABLED",
                "Ce compte est désactivé.");
    }

    /** Refus des contrôles d'entrée des jetons {@code DRIVER} et {@code TABLET} (contrat 3.2.0, codes d'erreur). */
    enum TabletRefusal {
        /** Rôle non admis selon le flux du jeton (point 1 des contrôles). */
        FORBIDDEN("forbidden", "Accès refusé", "Le rôle de l'appelant ne permet pas cette opération."),
        /** Jeton qui n'identifie aucune tablette de la flotte (point 2). */
        TABLET_IDENTITY_REQUIRED(
                "tablet-identity-required",
                "Tablette non identifiée",
                "Le jeton n'identifie aucune tablette de la flotte."),
        /** Jeton émis par le client d'une tablette révoquée (point 3). */
        TABLET_REVOKED("tablet-revoked", "Tablette révoquée", "Cette tablette est révoquée.");

        private final String slug;
        private final String title;
        private final String detail;

        TabletRefusal(String slug, String title, String detail) {
            this.slug = slug;
            this.title = title;
            this.detail = detail;
        }

        String slug() {
            return slug;
        }

        String title() {
            return title;
        }

        String detail() {
            return detail;
        }
    }

    private void write(
            HttpServletRequest request,
            HttpServletResponse response,
            HttpStatus status,
            String slug,
            String title,
            String code,
            String detail)
            throws IOException {
        if (response.isCommitted()) {
            return;
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("type", PROBLEM_TYPE_BASE + slug);
        body.put("title", title);
        body.put("status", status.value());
        body.put("detail", detail);
        body.put("instance", request.getRequestURI());
        body.put("code", code);
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        objectMapper.writeValue(response.getOutputStream(), body);
    }
}
