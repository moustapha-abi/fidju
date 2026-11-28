package sn.fidju.account;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import sn.fidju.shared.Language;
import sn.fidju.shared.PhoneNumber;

/**
 * Compte chauffeur ou back-office à créer, validé par {@link StaffUserRules} (corps {@code UserCreate} du contrat).
 *
 * @param email courriel, ou {@code null}
 * @param language langue, ou {@code null}
 * @param roles rôles attribuables par l'administrateur ({@link StaffUserRules#STAFF_ROLES}), au moins un
 * @param employeeNumber matricule, présent si et seulement si {@code roles} contient {@link Role#DRIVER}
 * @param licenseNumber numéro de permis, présent avec le matricule
 */
record NewStaffUser(
        PhoneNumber phoneNumber,
        String email,
        String firstName,
        String lastName,
        Language language,
        Set<Role> roles,
        String employeeNumber,
        String licenseNumber) {

    NewStaffUser {
        Objects.requireNonNull(phoneNumber, "phoneNumber");
        Objects.requireNonNull(firstName, "firstName");
        Objects.requireNonNull(lastName, "lastName");
        roles = Set.copyOf(EnumSet.copyOf(roles));
        if (roles.contains(Role.DRIVER) != (employeeNumber != null && licenseNumber != null)) {
            throw new IllegalArgumentException("Profil chauffeur présent si et seulement si le rôle DRIVER l'est.");
        }
    }

    boolean driver() {
        return roles.contains(Role.DRIVER);
    }

    /** Rôles dans l'ordre de {@link Role}, pour un stockage et une réponse stables. */
    List<Role> orderedRoles() {
        return new ArrayList<>(EnumSet.copyOf(roles));
    }

    /**
     * Compte Keycloak correspondant. Nom d'utilisateur : le matricule pour un chauffeur (ADR 0010) ; le numéro de
     * téléphone pour un compte sans rôle {@code DRIVER} (choix provisoire, aucune règle n'étant fixée pour les comptes
     * du back-office : voir {@code backend/README.md}, « Annuaire des comptes »).
     */
    KeycloakAdmin.NewKeycloakUser keycloakUser() {
        String username = driver() ? employeeNumber : phoneNumber.value();
        return new KeycloakAdmin.NewKeycloakUser(username, firstName, lastName, email);
    }

    /** Forme canonique pour l'empreinte d'idempotence (jamais journalisée ni stockée en clair). */
    Map<String, Object> fingerprint() {
        Map<String, Object> fingerprint = new LinkedHashMap<>();
        fingerprint.put("phoneNumber", phoneNumber.value());
        fingerprint.put("email", email);
        fingerprint.put("firstName", firstName);
        fingerprint.put("lastName", lastName);
        fingerprint.put("language", language == null ? null : language.code());
        fingerprint.put("roles", orderedRoles().stream().map(Role::name).toList());
        fingerprint.put("employeeNumber", employeeNumber);
        fingerprint.put("licenseNumber", licenseNumber);
        return fingerprint;
    }

    /** Sans donnée personnelle. */
    @Override
    public String toString() {
        return "NewStaffUser[roles=" + orderedRoles() + "]";
    }
}
