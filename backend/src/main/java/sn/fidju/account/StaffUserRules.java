package sn.fidju.account;

import java.time.Duration;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import sn.fidju.shared.Language;
import sn.fidju.shared.PhoneNumber;

/**
 * Contrôles du corps {@code UserCreate} et des paramètres de {@code listUsers}, d'après le contrat seul : aucune règle
 * de format n'est ajoutée au-delà du schéma (longueurs, énumérations, motif du numéro, format du courriel).
 */
final class StaffUserRules {

    /** Schéma {@code StaffRole} du contrat : rôles attribuables par l'administrateur. */
    static final Set<Role> STAFF_ROLES =
            Set.copyOf(EnumSet.of(Role.DRIVER, Role.OPERATOR, Role.FLEET_MANAGER, Role.SUPPORT, Role.ADMIN));

    static final int NAME_MAX_LENGTH = 100;
    static final int DRIVER_FIELD_MAX_LENGTH = 50;
    /** Longueur maximale d'une adresse électronique (RFC 5321). */
    static final int EMAIL_MAX_LENGTH = 254;
    static final int PAGE_LIMIT_DEFAULT = 20;
    static final int PAGE_LIMIT_MAX = 100;

    /** Contrôle de forme seulement ({@code format: email}) : une arobase, sans espace, parties non vides. */
    private static final Pattern EMAIL = Pattern.compile("[^\\s@]+@[^\\s@]+");

    /**
     * Écart toléré entre l'horloge du cœur et celle de Keycloak pour reconnaître un compte créé par la requête en cours
     * ({@link #isLostCreation}).
     */
    static final Duration KEYCLOAK_CLOCK_TOLERANCE = Duration.ofMinutes(1);

    private StaffUserRules() {}

    /**
     * Le compte {@code found}, retrouvé par son nom d'utilisateur après une création à l'issue inconnue, est-il celui
     * que la requête en cours vient de créer ? Il faut tout à la fois : aucune ligne locale ({@code inDirectory}
     * faux) ; aucun rôle du contrat ({@link Role} entier : rôles du personnel, mais aussi {@code PASSENGER} et
     * {@code TABLET}), un compte de passager ou de tablette ne devant jamais recevoir de rôle du personnel ; une
     * création connue, postérieure au début de la requête (à {@link #KEYCLOAK_CLOCK_TOLERANCE} près) ; le prénom, le
     * nom et le courriel envoyés (courriel sans tenir compte de la casse, Keycloak le met en minuscules).
     *
     * <p>Un compte créé plus de {@link #KEYCLOAK_CLOCK_TOLERANCE} avant la requête (hors du cœur, ou laissé par une
     * requête antérieure) n'est jamais repris, ni un compte qui porte déjà un rôle du contrat ou une ligne locale : le
     * conflit de nom d'utilisateur reste un refus. Les créations du cœur étant sérialisées par le verrou de l'annuaire,
     * aucune autre requête du cœur ne peut créer ce nom pendant celle-ci.
     */
    static boolean isLostCreation(
            KeycloakAdmin.ExistingKeycloakUser found,
            KeycloakAdmin.NewKeycloakUser sent,
            Instant requestedAt,
            boolean inDirectory) {
        if (inDirectory || !found.realmRoles().isEmpty()) {
            return false;
        }
        if (found.createdAt() == null || found.createdAt().isBefore(requestedAt.minus(KEYCLOAK_CLOCK_TOLERANCE))) {
            return false;
        }
        String sentEmail = sent.email() == null ? null : sent.email().toLowerCase(Locale.ROOT);
        String foundEmail = found.email() == null ? null : found.email().toLowerCase(Locale.ROOT);
        return Objects.equals(found.firstName(), sent.firstName())
                && Objects.equals(found.lastName(), sent.lastName())
                && Objects.equals(foundEmail, sentEmail);
    }

    /** Matricule et numéro de permis reçus ({@code DriverProfile}). */
    record DriverProfileInput(String employeeNumber, String licenseNumber) {}

    /**
     * Corps {@code UserCreate} validé.
     *
     * @throws AccountException {@code 400 VALIDATION_ERROR} sur un champ absent ou invalide, {@code driverProfile}
     *     compris s'il accompagne un compte sans rôle {@code DRIVER} ; {@code 422 DRIVER_PROFILE_REQUIRED} pour un rôle
     *     {@code DRIVER} sans profil chauffeur
     */
    static NewStaffUser newUser(
            String phoneNumber,
            String email,
            String firstName,
            String lastName,
            String language,
            List<String> roles,
            DriverProfileInput driverProfile) {
        if (!PhoneNumber.isValid(phoneNumber)) {
            throw AccountException.invalid(
                    "phoneNumber", "Numéro de téléphone attendu au format +221 suivi de 9 chiffres.");
        }
        if (email != null && (email.length() > EMAIL_MAX_LENGTH || !EMAIL.matcher(email).matches())) {
            throw AccountException.invalid("email", "Adresse électronique invalide.");
        }
        String first = text("firstName", firstName, NAME_MAX_LENGTH);
        String last = text("lastName", lastName, NAME_MAX_LENGTH);
        Language lang = language == null ? null : language(language);
        Set<Role> staffRoles = roles(roles);
        boolean driver = staffRoles.contains(Role.DRIVER);
        String employeeNumber = null;
        String licenseNumber = null;
        if (driverProfile != null) {
            if (!driver) {
                throw AccountException.invalid(
                        "driverProfile", "Le profil chauffeur n'est accepté qu'avec le rôle DRIVER.");
            }
            employeeNumber = text("driverProfile.employeeNumber", driverProfile.employeeNumber(),
                    DRIVER_FIELD_MAX_LENGTH);
            if (!employeeNumber.equals(employeeNumber.strip())) {
                // Le matricule est l'identifiant de connexion Keycloak (ADR 0010) : il doit y être enregistré à
                // l'identique.
                throw AccountException.invalid("driverProfile.employeeNumber",
                        "Le matricule ne doit commencer ni finir par un espace.");
            }
            licenseNumber = text("driverProfile.licenseNumber", driverProfile.licenseNumber(),
                    DRIVER_FIELD_MAX_LENGTH);
        } else if (driver) {
            throw new AccountException(
                    AccountException.Code.DRIVER_PROFILE_REQUIRED, "Le rôle DRIVER exige un profil chauffeur.");
        }
        return new NewStaffUser(
                PhoneNumber.of(phoneNumber), email, first, last, lang, staffRoles, employeeNumber, licenseNumber);
    }

    /** Paramètre {@code role} de {@code listUsers} : un {@code StaffRole}, ou vide sans filtre. */
    static Optional<Role> roleFilter(String value) {
        if (value == null) {
            return Optional.empty();
        }
        return Optional.of(staffRole("role", value));
    }

    static int pageLimit(Integer value) {
        if (value == null) {
            return PAGE_LIMIT_DEFAULT;
        }
        if (value < 1 || value > PAGE_LIMIT_MAX) {
            throw AccountException.invalid(
                    "limit", "La taille de page doit être comprise entre 1 et " + PAGE_LIMIT_MAX + ".");
        }
        return value;
    }

    private static Set<Role> roles(List<String> values) {
        if (values == null || values.isEmpty()) {
            throw AccountException.invalid("roles", "Au moins un rôle est attendu.");
        }
        Set<Role> roles = EnumSet.noneOf(Role.class);
        for (int i = 0; i < values.size(); i++) {
            if (!roles.add(staffRole("roles[" + i + "]", values.get(i)))) {
                throw AccountException.invalid("roles[" + i + "]", "Rôle en double.");
            }
        }
        return roles;
    }

    private static Role staffRole(String field, String value) {
        return Role.fromName(value)
                .filter(STAFF_ROLES::contains)
                .orElseThrow(() -> AccountException.invalid(
                        field, "Rôle attendu : DRIVER, OPERATOR, FLEET_MANAGER, SUPPORT ou ADMIN."));
    }

    private static Language language(String value) {
        try {
            return Language.fromCode(value);
        } catch (IllegalArgumentException e) {
            throw AccountException.invalid("language", "Langue attendue : fr ou wo.");
        }
    }

    /** Texte obligatoire, non vide (pas seulement des espaces), d'au plus {@code maxLength} caractères. */
    private static String text(String field, String value, int maxLength) {
        if (value == null || value.isBlank()) {
            throw AccountException.invalid(field, "Champ obligatoire.");
        }
        if (value.length() > maxLength) {
            throw AccountException.invalid(field, "Au plus " + maxLength + " caractères.");
        }
        return value;
    }
}
