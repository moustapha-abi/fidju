package sn.fidju.tracking;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import sn.fidju.account.Role;
import sn.fidju.shared.GeoPoint;

/**
 * Registre des alertes, API publique du module Suivi ({@code docs/conception/evenements-modules.md}, section 3.4 :
 * {@code AlertRegistry}) : le module {@code tracking} tient le registre de toutes les alertes, y compris celles dont la
 * règle appartient à un autre module. Pour l'instant, la création de l'alerte {@code SAFETY} par le module
 * {@code safety} ({@code triggerSafetyAlert}, L1-SAF-01, partie 1). Le statut d'une alerte à l'échéance du délai
 * d'escalade et l'enregistrement de l'escalade par SMS viendront avec la partie 2 de la story.
 *
 * <p>Ce n'est pas un événement : {@code safety} appelle l'interface dans sa propre transaction, l'alerte est écrite dans
 * cette transaction et publiée sur {@code /topic/alerts} ({@code ALERT_RAISED}) après sa validation, par
 * {@link AlertMessages}, comme les autres alertes. Rien n'entre au registre de publications des événements : une alerte
 * porte une position de personne.
 */
public interface AlertRegistry {

    /**
     * Ouvre une alerte {@code SAFETY} : écriture au registre, dans la transaction de l'appelant (ou dans une
     * transaction propre s'il n'en a pas), puis message {@code ALERT_RAISED} sur {@code /topic/alerts} après sa
     * validation ; rien n'est publié si elle est annulée. L'heure de création est celle du serveur ({@code createdAt}, ADR 0015) ;
     * la position, si elle est donnée, est horodatée par le serveur à sa réception.
     *
     * @return l'identifiant de l'alerte et la réponse rendue à la personne qui l'a déclenchée
     */
    OpenedSafetyAlert openSafetyAlert(SafetyAlertOpening opening);

    /**
     * Déclenchement d'une alerte de sécurité, contrôlé par le module {@code safety} (course active, appartenance de
     * l'appelant à la course).
     *
     * <p>Porte une position et des identifiants de compte : {@link #toString()} ne montre que la course.
     *
     * @param rideId course concernée
     * @param vehicleId véhicule de la course
     * @param driverId chauffeur attribué
     * @param shiftId service de la course, ou {@code null}
     * @param passengerId compte du passager de la course, {@code null} sans compte passager
     * @param raisedById compte qui déclenche l'alerte
     * @param raisedByRole rôle de l'auteur : {@link Role#PASSENGER} ou {@link Role#DRIVER}
     * @param position position du déclenchement envoyée par l'appareil, ou {@code null}
     */
    record SafetyAlertOpening(
            UUID rideId,
            UUID vehicleId,
            UUID driverId,
            UUID shiftId,
            UUID passengerId,
            UUID raisedById,
            Role raisedByRole,
            GeoPoint position) {

        public SafetyAlertOpening {
            Objects.requireNonNull(rideId, "rideId");
            Objects.requireNonNull(raisedById, "raisedById");
            Objects.requireNonNull(raisedByRole, "raisedByRole");
            if (raisedByRole != Role.PASSENGER && raisedByRole != Role.DRIVER) {
                throw new IllegalArgumentException("Une alerte de sécurité est déclenchée par un passager ou un chauffeur.");
            }
        }

        @Override
        public String toString() {
            return "SafetyAlertOpening[rideId=" + rideId + ", comptes et position masqués]";
        }
    }

    /**
     * Alerte ouverte.
     *
     * @param id identifiant de l'alerte
     * @param createdAt heure de création de l'alerte (heure du serveur, UTC), point de départ des règles de délai du
     *     module appelant
     * @param alert schéma {@code Alert} du contrat tel que la personne qui a déclenché l'alerte le reçoit (même
     *     projection que le back-office, sauf le nom de famille du chauffeur), en arbre JSON : l'appelant le sert tel quel
     */
    record OpenedSafetyAlert(UUID id, Instant createdAt, JsonNode alert) {

        public OpenedSafetyAlert {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(createdAt, "createdAt");
            Objects.requireNonNull(alert, "alert");
        }

        @Override
        public String toString() {
            return "OpenedSafetyAlert[id=" + id + ", vue masquée]";
        }
    }
}
