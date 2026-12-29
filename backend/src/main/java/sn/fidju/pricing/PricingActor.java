package sn.fidju.pricing;

import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;

/**
 * Auteur d'une modification du tarif ou d'une estimation du prix : le {@code sub} du jeton d'accès, identifiant technique du compte Keycloak (un
 * UUID). Jamais le nom, le courriel ni le numéro de téléphone (même règle que le module Flotte, C59).
 */
final class PricingActor {

    /** Texte des journaux pour un appel sans jeton ou un {@code sub} qui n'est pas un UUID. */
    static final String UNKNOWN = "inconnu";

    private static final Pattern UUID_FORM =
            Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

    private PricingActor() {}

    /** {@code sub} du jeton de la requête en cours, ou {@code null} s'il est absent ou n'a pas la forme d'un UUID. */
    static UUID currentUserId() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof Jwt jwt) {
            String subject = jwt.getSubject();
            if (subject != null && UUID_FORM.matcher(subject).matches()) {
                return UUID.fromString(subject);
            }
        }
        return null;
    }

    /**
     * Auteur obligatoire d'une modification (tarif, code promotionnel ; constat C79) : le {@code sub} du jeton de la requête en cours, qui
     * doit être un UUID. Sinon, refus d'accès, rendu {@code 403 FORBIDDEN} par la sécurité du cœur, avec le corps
     * habituel : le {@code sub} reçu n'est recopié ni dans l'exception, ni dans la réponse, ni dans les journaux.
     *
     * @throws AccessDeniedException si l'appel n'a pas de jeton ou si son {@code sub} n'est pas un UUID
     */
    static UUID requiredUserId() {
        UUID userId = currentUserId();
        if (userId == null) {
            throw new AccessDeniedException("Auteur de la modification non identifié.");
        }
        return userId;
    }

    /**
     * Auteur obligatoire d'une estimation du prix : le {@code sub} du jeton, qui doit être un UUID (même règle que
     * {@link #requiredUserId()}, avec un message propre à l'estimation).
     *
     * @throws AccessDeniedException si l'appel n'a pas de jeton ou si son {@code sub} n'est pas un UUID
     */
    static UUID requiredCallerId() {
        UUID userId = currentUserId();
        if (userId == null) {
            throw new AccessDeniedException("Appelant non identifié.");
        }
        return userId;
    }

    /**
     * Vrai si la requête en cours n'est pas authentifiée par un jeton (appel sans compte, admis par la sécurité du
     * cœur) : aucun identifiant d'appelant n'existe alors.
     */
    static boolean isAnonymous() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        return authentication == null || authentication instanceof AnonymousAuthenticationToken;
    }

    /** Autorités de la requête en cours ({@code ROLE_*}) ; vide sans authentification. */
    static Set<String> currentAuthorities() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null) {
            return Set.of();
        }
        return authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .collect(Collectors.toUnmodifiableSet());
    }

    /** Valeur à écrire dans un journal pour l'auteur {@code userId}. */
    static String forLog(UUID userId) {
        return userId == null ? UNKNOWN : userId.toString();
    }
}
