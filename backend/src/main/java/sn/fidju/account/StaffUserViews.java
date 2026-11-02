package sn.fidju.account;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Corps de réponse des routes {@code /api/v1/admin/users} (schémas du contrat). */
final class StaffUserViews {

    private StaffUserViews() {}

    /**
     * Schéma {@code User}. {@code email} et {@code driverProfile} valent {@code null} quand ils sont absents ;
     * {@code language}, qui n'admet pas {@code null}, est alors omis.
     *
     * @param roles rôles attribuables par l'administrateur ({@code StaffRole}), dans l'ordre de {@link Role}
     */
    record User(
            UUID id,
            String phoneNumber,
            String email,
            String firstName,
            String lastName,
            @JsonInclude(JsonInclude.Include.NON_NULL) String language,
            List<String> roles,
            boolean enabled,
            DriverProfile driverProfile,
            Instant createdAt) {

        /** Sans donnée personnelle. */
        @Override
        public String toString() {
            return "User[id=" + id + ", roles=" + roles + ", enabled=" + enabled + "]";
        }
    }

    /** Schéma {@code DriverProfile}. */
    record DriverProfile(String employeeNumber, String licenseNumber) {

        @Override
        public String toString() {
            return "DriverProfile[***]";
        }
    }

    /** Schéma {@code UserPage} : {@code nextCursor} vaut {@code null} sur la dernière page. */
    record UserPage(List<User> items, String nextCursor) {}
}
