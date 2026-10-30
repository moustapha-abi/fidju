package sn.fidju.pricing;

import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;

/**
 * Auteur d'une modification du tarif : le {@code sub} du jeton d'accès, identifiant technique du compte Keycloak (un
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

    /** Valeur à écrire dans un journal pour l'auteur {@code userId}. */
    static String forLog(UUID userId) {
        return userId == null ? UNKNOWN : userId.toString();
    }
}
