package sn.fidju.fleet;

import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;

/**
 * Auteur d'une modification, pour les journaux du module (C59) : le {@code sub} du jeton d'accès, identifiant technique
 * du compte Keycloak (un UUID). Jamais le nom, le matricule, le courriel ni le numéro de téléphone.
 *
 * <p>Ce n'est pas le journal d'audit (décision du product owner en attente) : seulement le journal applicatif.
 */
final class FleetActor {

    /** Appel sans jeton (traitement interne, tests du service) ou {@code sub} qui n'est pas un UUID. */
    static final String UNKNOWN = "inconnu";

    private static final Pattern UUID_FORM =
            Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

    /**
     * Rôles du contrat qui peuvent être auteurs d'un entretien réalisé ou d'un relevé de kilométrage saisi au back-office
     * ({@code x-roles} de {@code recordMaintenance} et {@code recordOdometerReading}).
     */
    static final String FLEET_MANAGER = "FLEET_MANAGER";
    static final String ADMIN = "ADMIN";

    /** Rôle du contrat d'un chauffeur, auteur des relevés de prise et de fin de service. */
    static final String DRIVER = "DRIVER";

    private FleetActor() {}

    /** Auteur d'une écriture : identifiant du compte et rôle du contrat ({@code Actor}). */
    record Author(UUID userId, String role) {}

    /**
     * {@code sub} du jeton de la requête en cours, ou {@link #UNKNOWN}. Une valeur qui n'a pas la forme d'un UUID n'est
     * pas recopiée : rien d'autre qu'un identifiant technique n'entre dans les journaux.
     */
    static String current() {
        String subject = uuidSubject();
        return subject == null ? UNKNOWN : subject;
    }

    /**
     * Auteur obligatoire d'un entretien réalisé ({@code MaintenanceRecord.recordedBy}) : le {@code sub} du jeton, qui
     * doit être un UUID, et le rôle de la route ({@code FLEET_MANAGER}, sinon {@code ADMIN} ; un jeton de développement
     * qui porte les deux compte comme {@code FLEET_MANAGER}). Sinon, refus d'accès rendu {@code 403 FORBIDDEN} par la
     * sécurité du cœur, comme pour l'auteur d'une modification du tarif (C79) : le {@code sub} reçu n'est recopié ni dans
     * l'exception, ni dans la réponse, ni dans les journaux.
     *
     * @throws AccessDeniedException sans jeton, avec un {@code sub} qui n'est pas un UUID, ou sans l'un des deux rôles
     */
    static Author requiredAuthor() {
        UUID userId = requiredUserId();
        Set<String> authorities = currentAuthorities();
        if (authorities.contains("ROLE_" + FLEET_MANAGER)) {
            return new Author(userId, FLEET_MANAGER);
        }
        if (authorities.contains("ROLE_" + ADMIN)) {
            return new Author(userId, ADMIN);
        }
        throw new AccessDeniedException("Rôle de l'auteur non reconnu.");
    }

    /**
     * Auteur obligatoire d'une correction de relevé de kilométrage ({@code correctOdometerReading}, {@code x-roles} :
     * {@code FLEET_MANAGER} seul) : mêmes règles que {@link #requiredAuthor()}, rôle {@code FLEET_MANAGER} exigé.
     *
     * @throws AccessDeniedException sans jeton, avec un {@code sub} qui n'est pas un UUID, ou sans le rôle
     */
    static Author requiredFleetManager() {
        UUID userId = requiredUserId();
        if (!currentAuthorities().contains("ROLE_" + FLEET_MANAGER)) {
            throw new AccessDeniedException("La correction d'un relevé est réservée au gestionnaire de flotte.");
        }
        return new Author(userId, FLEET_MANAGER);
    }

    private static UUID requiredUserId() {
        UUID userId = currentUserId();
        if (userId == null) {
            throw new AccessDeniedException("Auteur non identifié.");
        }
        return userId;
    }

    private static Set<String> currentAuthorities() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        return authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .collect(Collectors.toUnmodifiableSet());
    }

    private static UUID currentUserId() {
        String subject = uuidSubject();
        return subject == null ? null : UUID.fromString(subject);
    }

    /** {@code sub} du jeton de la requête en cours s'il a la forme d'un UUID, sinon {@code null}. */
    private static String uuidSubject() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof Jwt jwt) {
            String subject = jwt.getSubject();
            if (subject != null && UUID_FORM.matcher(subject).matches()) {
                return subject;
            }
        }
        return null;
    }
}
