package sn.fidju.account;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/** Corps de réponse de {@code /api/v1/me} (schémas du contrat). */
final class MyProfileViews {

    private MyProfileViews() {}

    /**
     * Schéma {@code UserProfile}.
     *
     * @param roles rôles du compte, dans l'ordre de {@link Role}
     * @param averageRating note du chauffeur, ou {@code null} (sous le seuil, ou appel sans le rôle {@code DRIVER})
     */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    record UserProfile(
            UUID id,
            String phoneNumber,
            String firstName,
            String lastName,
            String language,
            List<String> roles,
            BigDecimal averageRating) {

        /** Sans donnée personnelle : Spring MVC écrit ce texte dans ses journaux de débogage. */
        @Override
        public String toString() {
            return "UserProfile[id=" + id + ", roles=" + roles + "]";
        }
    }
}
