package sn.fidju.tracking;

import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;

/**
 * Appelant d'une route du module : auteur d'une modification des zones, ou chauffeur qui envoie ses positions (clé
 * {@code Idempotency-Key} rattachée à lui). C'est le {@code sub} du jeton d'accès, identifiant technique du compte
 * Keycloak (un UUID). Jamais le nom, le courriel ni le numéro de téléphone (même règle que les modules Flotte, C59, et
 * Tarification, C79).
 */
final class TrackingActor {

    private static final Pattern UUID_FORM =
            Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

    private TrackingActor() {}

    /**
     * Appelant obligatoire : auteur d'une création ou d'une modification de zone (même règle que le tarif, constat C79),
     * ou chauffeur qui envoie ses positions. C'est le {@code sub} du jeton de la requête en cours, qui doit être un UUID.
     * Sinon, refus d'accès, rendu
     * {@code 403 FORBIDDEN} par la sécurité du cœur avec le corps habituel, avant toute lecture ou écriture de la base :
     * le {@code sub} reçu n'est recopié ni dans l'exception, ni dans la réponse, ni dans les journaux.
     *
     * @throws AccessDeniedException si l'appel n'a pas de jeton ou si son {@code sub} n'est pas un UUID
     */
    static UUID requiredUserId() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof Jwt jwt) {
            String subject = jwt.getSubject();
            if (subject != null && UUID_FORM.matcher(subject).matches()) {
                return UUID.fromString(subject);
            }
        }
        throw new AccessDeniedException("Appelant non identifié.");
    }
}
