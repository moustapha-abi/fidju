package sn.fidju.tracking;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import sn.fidju.account.Role;
import sn.fidju.shared.GeoPoint;

/**
 * Registre des alertes, API publique du module Suivi ({@code docs/conception/evenements-modules.md}, section 3.4 :
 * {@code AlertRegistry}) : le module {@code tracking} tient le registre de toutes les alertes, y compris celles dont la
 * règle appartient à un autre module. Pour l'instant, la création de l'alerte {@code SAFETY} par le module
 * {@code safety} ({@code triggerSafetyAlert}, L1-SAF-01, partie 1). L'escalade par SMS d'une alerte non accusée (statut à l'échéance,
 * heure d'envoi) passe par {@link AlertEscalations}.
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
     * L'alerte {@code SAFETY} réelle d'un chauffeur est arrivée depuis un téléphone, créée ou rendue par un rejeu
     * idempotent (ADR 0093, point 6) : ferme l'alerte {@code HELD_SAFETY_ALERT} en cours de ce couple
     * ({@code RESOLVED}, {@code SAFETY_ALERT_RECEIVED}, {@code safetyAlertId}), qu'elle soit {@code OPEN} ou
     * {@code ACKNOWLEDGED}, puis publie {@code ALERT_UPDATED} après validation. Sans alerte en cours pour ce couple,
     * rien ne change et rien n'est publié ; les alertes en attente d'accusé ne sont pas touchées. Dans la transaction
     * de l'appelant, sous le verrou du téléphone que prennent aussi ses signalements.
     *
     * <p>Un échec n'est pas remonté à l'appelant, il est journalisé. La fermeture est isolée par un point de
     * sauvegarde : si elle échoue, l'alerte gardée reste ouverte et rien n'est publié. Le message est construit et
     * envoyé après la validation : si seule la publication échoue, l'alerte gardée est fermée en base sans
     * {@code ALERT_UPDATED}, et {@code listAlerts} la rend fermée.
     *
     * <p>À appeler après {@link #openSafetyAlert} pour une création : les messages partent dans l'ordre des appels,
     * {@code ALERT_RAISED} avant {@code ALERT_UPDATED}.
     *
     * @param tabletId téléphone appelant
     * @param driverId chauffeur auteur de l'alerte {@code SAFETY}
     * @param safetyAlertId alerte {@code SAFETY} arrivée
     */
    void closeHeldSafetyAlert(UUID tabletId, UUID driverId, UUID safetyAlertId);

    /**
     * Détache le compte d'un passager des alertes {@code SAFETY}, à l'échéance de la suppression de son compte
     * (L1-ACC-03), quel que soit leur statut : {@code passenger_id} effacé et, pour une alerte qu'il a déclenchée,
     * auteur remplacé par un identifiant aléatoire (rôle gardé). L'alerte, sa course, sa position et son suivi restent.
     * Dans les réponses mémorisées de {@code acknowledgeAlert} de ces alertes, le passager et son identifiant d'auteur
     * sont retirés. Aucun message n'est publié. Dans la transaction de l'appelant ; sans effet si c'est déjà fait.
     *
     * @return les identifiants des alertes détachées par cet appel
     */
    List<UUID> detachPassenger(UUID passengerId);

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
