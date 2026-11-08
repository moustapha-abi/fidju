package sn.fidju.account;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import sn.fidju.account.StaffUserRepository.StoredUser;
import sn.fidju.shared.PhoneNumber;

/**
 * Modification d'un compte chauffeur ou back-office ({@code updateUser}), validée par {@link StaffUserRules#userUpdate}
 * (corps {@code UserUpdate} du contrat). Un champ absent du corps vaut {@code null} ici et n'est pas modifié ; seul le
 * courriel peut être effacé ({@code "email": null}), d'où {@code emailPresent}.
 *
 * @param phoneNumber nouveau numéro, ou {@code null} s'il est absent
 * @param emailPresent vrai si le champ {@code email} est présent (même nul)
 * @param email nouveau courriel, ou {@code null} (absent, ou à effacer si {@code emailPresent})
 * @param firstName nouveau prénom, ou {@code null} s'il est absent
 * @param lastName nouveau nom, ou {@code null} s'il est absent
 * @param roles nouveaux rôles attribuables par l'administrateur (au moins un), ou {@code null} s'ils sont absents ; ils
 *     remplacent les rôles {@code StaffRole} du compte
 * @param driverProfile nouveau profil chauffeur (matricule et numéro de permis), ou {@code null} s'il est absent
 */
record StaffUserUpdate(
        PhoneNumber phoneNumber,
        boolean emailPresent,
        String email,
        String firstName,
        String lastName,
        Set<Role> roles,
        DriverProfile driverProfile) {

    StaffUserUpdate {
        if (!emailPresent && email != null) {
            throw new IllegalArgumentException("Courriel donné sans le champ email.");
        }
        roles = roles == null ? null : Set.copyOf(EnumSet.copyOf(roles));
    }

    /** Profil chauffeur reçu ({@code DriverProfile} : les deux champs sont obligatoires). */
    record DriverProfile(String employeeNumber, String licenseNumber) {

        DriverProfile {
            Objects.requireNonNull(employeeNumber, "employeeNumber");
            Objects.requireNonNull(licenseNumber, "licenseNumber");
        }

        @Override
        public String toString() {
            return "DriverProfile[***]";
        }
    }

    /** Champ du schéma {@code UserUpdate}, nommé comme dans le contrat (journal des modifications, V30). */
    enum Field {
        PHONE_NUMBER("phoneNumber"),
        EMAIL("email"),
        FIRST_NAME("firstName"),
        LAST_NAME("lastName"),
        ROLES("roles"),
        EMPLOYEE_NUMBER("driverProfile.employeeNumber"),
        LICENSE_NUMBER("driverProfile.licenseNumber");

        private final String contractName;

        Field(String contractName) {
            this.contractName = contractName;
        }

        String contractName() {
            return contractName;
        }
    }

    /**
     * Compte après la modification, et ce qui change.
     *
     * @param roles tous les rôles du compte après la modification : les rôles {@code StaffRole} demandés et les autres
     *     rôles déjà portés (un éventuel {@code PASSENGER}), qui ne sont pas touchés
     * @param employeeNumber matricule après la modification, ou {@code null} sans profil chauffeur
     * @param changed champs dont la valeur change, dans l'ordre du schéma
     * @param rolesRemoved rôles {@code StaffRole} retirés
     * @param rolesAdded rôles {@code StaffRole} ajoutés
     * @param keycloakChange changement à porter dans Keycloak (nom d'utilisateur, prénom, nom, courriel)
     */
    record Result(
            PhoneNumber phoneNumber,
            String email,
            String firstName,
            String lastName,
            Set<Role> roles,
            String employeeNumber,
            String licenseNumber,
            List<Field> changed,
            Set<Role> rolesRemoved,
            Set<Role> rolesAdded,
            KeycloakAdmin.UserChange keycloakChange) {

        Result {
            changed = List.copyOf(changed);
        }

        boolean changes(Field field) {
            return changed.contains(field);
        }

        boolean driver() {
            return roles.contains(Role.DRIVER);
        }

        /** Nom d'utilisateur Keycloak après la modification ({@link StaffUserUpdate#username}). */
        String username() {
            return StaffUserUpdate.username(employeeNumber, phoneNumber);
        }

        /** Rôles dans l'ordre de {@link Role}, pour un stockage stable. */
        List<Role> orderedRoles() {
            return new ArrayList<>(EnumSet.copyOf(roles));
        }

        /** Sans donnée personnelle. */
        @Override
        public String toString() {
            return "Result[roles=" + orderedRoles() + ", changed=" + changed + "]";
        }
    }

    /**
     * Nom d'utilisateur Keycloak d'un compte : son matricule s'il a un profil chauffeur (ADR 0010), son numéro sinon
     * (choix provisoire pour le back-office, celui de {@link NewStaffUser#keycloakUser}).
     */
    static String username(String employeeNumber, PhoneNumber phoneNumber) {
        return employeeNumber != null ? employeeNumber : phoneNumber.value();
    }

    /**
     * Applique la modification au compte {@code current}, sans rien écrire.
     *
     * <p>Rôles : ceux demandés remplacent les rôles {@code StaffRole} du compte. Profil chauffeur : refusé si le compte
     * n'a pas le rôle {@code DRIVER} après la modification ({@code 400}, comme {@code createUser}) ; obligatoire si le
     * rôle {@code DRIVER} est ajouté à un compte qui n'a pas encore de profil ({@code 422 DRIVER_PROFILE_REQUIRED}). Un
     * profil existant est gardé tel quel quand il n'est pas dans le corps, même si le rôle {@code DRIVER} est retiré
     * (contrat : « seuls les champs présents sont modifiés » ; question ouverte, {@code backend/README.md}).
     *
     * @throws AccountException {@code 400 VALIDATION_ERROR} (champ {@code driverProfile}) ou
     *     {@code 422 DRIVER_PROFILE_REQUIRED}
     */
    Result applyTo(StoredUser current) {
        EnumSet<Role> staffBefore = EnumSet.noneOf(Role.class);
        current.roles().stream().filter(StaffUserRules.STAFF_ROLES::contains).forEach(staffBefore::add);
        EnumSet<Role> staffAfter = roles == null ? EnumSet.copyOf(staffBefore) : EnumSet.copyOf(roles);
        boolean driverAfter = staffAfter.contains(Role.DRIVER);
        if (driverProfile != null && !driverAfter) {
            throw AccountException.invalid(
                    "driverProfile", "Le profil chauffeur n'est accepté qu'avec le rôle DRIVER.");
        }
        String employeeNumber = driverProfile != null ? driverProfile.employeeNumber() : current.employeeNumber();
        String licenseNumber = driverProfile != null ? driverProfile.licenseNumber() : current.licenseNumber();
        if (driverAfter && employeeNumber == null) {
            throw new AccountException(
                    AccountException.Code.DRIVER_PROFILE_REQUIRED, "Le rôle DRIVER exige un profil chauffeur.");
        }

        PhoneNumber phone = phoneNumber != null ? phoneNumber : current.phoneNumber();
        String mail = emailPresent ? email : current.email();
        String first = firstName != null ? firstName : current.firstName();
        String last = lastName != null ? lastName : current.lastName();

        List<Field> changed = new ArrayList<>();
        if (!phone.equals(current.phoneNumber())) {
            changed.add(Field.PHONE_NUMBER);
        }
        if (!Objects.equals(mail, current.email())) {
            changed.add(Field.EMAIL);
        }
        if (!first.equals(current.firstName())) {
            changed.add(Field.FIRST_NAME);
        }
        if (!last.equals(current.lastName())) {
            changed.add(Field.LAST_NAME);
        }
        if (!staffAfter.equals(staffBefore)) {
            changed.add(Field.ROLES);
        }
        if (!Objects.equals(employeeNumber, current.employeeNumber())) {
            changed.add(Field.EMPLOYEE_NUMBER);
        }
        if (!Objects.equals(licenseNumber, current.licenseNumber())) {
            changed.add(Field.LICENSE_NUMBER);
        }

        EnumSet<Role> removed = EnumSet.copyOf(staffBefore);
        removed.removeAll(staffAfter);
        EnumSet<Role> added = EnumSet.copyOf(staffAfter);
        added.removeAll(staffBefore);
        EnumSet<Role> all = EnumSet.noneOf(Role.class);
        current.roles().stream().filter(role -> !StaffUserRules.STAFF_ROLES.contains(role)).forEach(all::add);
        all.addAll(staffAfter);

        String usernameBefore = username(current.employeeNumber(), current.phoneNumber());
        String usernameAfter = username(employeeNumber, phone);
        KeycloakAdmin.UserChange keycloakChange = new KeycloakAdmin.UserChange(
                usernameAfter.equals(usernameBefore) ? null : usernameAfter,
                changed.contains(Field.FIRST_NAME) ? first : null,
                changed.contains(Field.LAST_NAME) ? last : null,
                changed.contains(Field.EMAIL),
                changed.contains(Field.EMAIL) ? mail : null);
        return new Result(
                phone, mail, first, last, all, employeeNumber, licenseNumber, changed, removed, added, keycloakChange);
    }

    /**
     * Forme canonique pour l'empreinte d'idempotence (jamais journalisée ni stockée en clair) : champs présents, puis
     * leurs valeurs. La liste des champs présents distingue un courriel absent d'un courriel effacé.
     */
    Map<String, Object> fingerprint() {
        List<String> present = new ArrayList<>();
        Map<String, Object> values = new LinkedHashMap<>();
        if (phoneNumber != null) {
            present.add("phoneNumber");
            values.put("phoneNumber", phoneNumber.value());
        }
        if (emailPresent) {
            present.add("email");
            values.put("email", email);
        }
        if (firstName != null) {
            present.add("firstName");
            values.put("firstName", firstName);
        }
        if (lastName != null) {
            present.add("lastName");
            values.put("lastName", lastName);
        }
        if (roles != null) {
            present.add("roles");
            values.put("roles", new ArrayList<>(EnumSet.copyOf(roles)).stream().map(Role::name).toList());
        }
        if (driverProfile != null) {
            present.add("driverProfile");
            values.put("employeeNumber", driverProfile.employeeNumber());
            values.put("licenseNumber", driverProfile.licenseNumber());
        }
        Map<String, Object> fingerprint = new LinkedHashMap<>();
        fingerprint.put("present", present);
        fingerprint.put("values", values);
        return fingerprint;
    }

    /** Sans donnée personnelle : seulement les champs présents et les rôles. */
    @Override
    public String toString() {
        return "StaffUserUpdate[present=" + fingerprint().get("present") + ", roles=" + roles + "]";
    }
}
