package sn.fidju.tracking;

import java.util.regex.Pattern;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;

/**
 * Auteur d'une modification, pour le journal applicatif du module (même règle que le module Flotte, C59) : le
 * {@code sub} du jeton d'accès, identifiant technique du compte Keycloak (un UUID). Jamais le nom, le courriel ni le
 * numéro de téléphone.
 */
final class TrackingActor {

    /** Appel sans jeton (traitement interne, tests du service) ou {@code sub} qui n'est pas un UUID. */
    static final String UNKNOWN = "inconnu";

    private static final Pattern UUID_FORM =
            Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

    private TrackingActor() {}

    /** {@code sub} du jeton de la requête en cours, ou {@link #UNKNOWN} ; une autre forme n'est jamais recopiée. */
    static String current() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof Jwt jwt) {
            String subject = jwt.getSubject();
            if (subject != null && UUID_FORM.matcher(subject).matches()) {
                return subject;
            }
        }
        return UNKNOWN;
    }
}
