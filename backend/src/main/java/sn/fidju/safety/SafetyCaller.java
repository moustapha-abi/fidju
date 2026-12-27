package sn.fidju.safety;

import java.util.Arrays;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import sn.fidju.account.Role;
import sn.fidju.shared.CallingTablet;

/**
 * Appelant de {@code triggerSafetyAlert} : le {@code sub} du jeton d'accès (identifiant technique du compte Keycloak,
 * un UUID : celui du chauffeur attribué ou du passager d'une course, et l'appelant auquel une clé
 * {@code Idempotency-Key} est rattachée), ses rôles du contrat et, pour le rôle {@code DRIVER}, le véhicule de la
 * tablette appelante (règle « Tablette appelante » du contrat). Jamais le nom, le matricule ni le numéro.
 *
 * @param roles rôles du contrat portés par le jeton
 * @param callingVehicleId véhicule de la tablette appelante, pour le rôle {@code DRIVER} ; {@code null} sinon, ou pour
 *     une tablette libre
 * @param callingTabletId tablette appelante, pour le rôle {@code DRIVER}, même libre ; {@code null} sinon
 */
record SafetyCaller(UUID userId, Set<Role> roles, UUID callingVehicleId, UUID callingTabletId) {

    private static final Pattern UUID_FORM =
            Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

    SafetyCaller {
        Objects.requireNonNull(userId, "userId");
        roles = Set.copyOf(roles);
    }

    /** Appelant sans tablette identifiée. */
    SafetyCaller(UUID userId, Set<Role> roles, UUID callingVehicleId) {
        this(userId, roles, callingVehicleId, null);
    }

    /**
     * Appelant de la requête en cours. Un {@code sub} absent ou qui n'est pas un UUID est un refus d'accès, rendu
     * {@code 403 FORBIDDEN} par la sécurité du cœur ; le {@code sub} reçu n'est recopié ni dans la réponse ni dans les
     * journaux.
     *
     * @throws AccessDeniedException si l'appel n'a pas de jeton ou si son {@code sub} n'est pas un UUID
     */
    static SafetyCaller current() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        String subject = authentication != null && authentication.getPrincipal() instanceof Jwt jwt
                ? jwt.getSubject()
                : null;
        if (subject == null || !UUID_FORM.matcher(subject).matches()) {
            throw new AccessDeniedException("Appelant non identifié.");
        }
        Set<String> authorities = authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .collect(Collectors.toUnmodifiableSet());
        Set<Role> roles = Arrays.stream(Role.values())
                .filter(role -> authorities.contains(role.authority()))
                .collect(Collectors.toUnmodifiableSet());
        Optional<CallingTablet> tablet =
                roles.contains(Role.DRIVER) ? CallingTablet.current() : Optional.empty();
        return new SafetyCaller(
                UUID.fromString(subject),
                roles,
                tablet.map(CallingTablet::vehicleId).orElse(null),
                tablet.map(CallingTablet::tabletId).orElse(null));
    }

    @Override
    public String toString() {
        return "SafetyCaller[userId=" + userId + ", roles=" + roles + "]";
    }
}
