package sn.fidju.safety;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import java.time.Instant;
import java.util.UUID;
import sn.fidju.account.Role;

/**
 * Schéma {@code Rating} du contrat : la note enregistrée, telle que son auteur la reçoit.
 *
 * <p>Le commentaire est un texte libre sur une personne : {@link #toString()} n'en montre rien.
 *
 * @param rater auteur de la note : lui-même, avec son rôle
 * @param targetUserId personne notée ; {@code null} pour un client sans compte (course hélée ou saisie par
 *     l'opérateur), et toujours {@code null} dans la réponse au chauffeur : l'identifiant du compte du passager n'est
 *     jamais rendu au chauffeur (ADR 0069, décision 3)
 * @param createdAt heure du serveur à la réception, jamais l'heure de l'appareil (ADR 0015)
 */
@JsonPropertyOrder({"id", "rideId", "rater", "targetUserId", "score", "comment", "createdAt"})
record RatingView(
        UUID id,
        UUID rideId,
        Rater rater,
        @JsonInclude(JsonInclude.Include.ALWAYS) UUID targetUserId,
        int score,
        @JsonInclude(JsonInclude.Include.ALWAYS) String comment,
        Instant createdAt) {

    /** Schéma {@code Actor} : l'auteur ; pas de nom d'affichage (c'est lui qui lit la réponse). */
    record Rater(UUID userId, String role, @JsonInclude(JsonInclude.Include.ALWAYS) String displayName) {

        static Rater of(UUID userId, Role role) {
            return new Rater(userId, role.name(), null);
        }
    }

    @Override
    public String toString() {
        return "RatingView[id=" + id + ", rideId=" + rideId + ", note et commentaire masqués]";
    }
}
