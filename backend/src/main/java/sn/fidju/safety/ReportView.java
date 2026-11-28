package sn.fidju.safety;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import java.time.Instant;
import java.util.UUID;
import sn.fidju.account.Role;

/**
 * Schéma {@code Report} du contrat : le signalement enregistré, tel que son auteur le reçoit.
 *
 * <p>La description est un texte libre sur une personne : {@link #toString()} n'en montre rien.
 *
 * @param reporter auteur du signalement : lui-même, avec son rôle
 * @param createdAt heure du serveur à la réception, jamais l'heure de l'appareil (ADR 0015)
 */
@JsonPropertyOrder({"id", "rideId", "reporter", "description", "createdAt"})
record ReportView(UUID id, UUID rideId, Reporter reporter, String description, Instant createdAt) {

    /** Schéma {@code Actor} : l'auteur ; pas de nom d'affichage (c'est lui qui lit la réponse). */
    record Reporter(UUID userId, String role, @JsonInclude(JsonInclude.Include.ALWAYS) String displayName) {

        static Reporter of(UUID userId, Role role) {
            return new Reporter(userId, role.name(), null);
        }
    }

    @Override
    public String toString() {
        return "ReportView[id=" + id + ", rideId=" + rideId + ", description masquée]";
    }
}
