package sn.fidju.tracking;

import java.util.List;

/**
 * Réponse de {@code submitPositions} (schéma {@code PositionBatchResult} du contrat), sans coordonnée.
 *
 * <p>Écart au contrat : {@code reportingIntervals} et {@code operatingHours}, requis par le schéma, ne sont pas
 * renvoyés. Ce sont des paramètres d'administration ({@code TrackingSettings}) qui n'existent pas encore dans le cœur,
 * et aucune valeur n'est inventée ; ils viendront avec les paramètres de suivi (voir {@code backend/README.md}).
 *
 * @param acceptedCount points enregistrés
 * @param offDutyCount parmi eux, ceux classés hors service : toujours 0 sous le rôle {@code DRIVER}
 * @param duplicateCount points déjà reçus (même véhicule, même source, même heure de mesure), comptés sans erreur
 * @param rejected points rejetés, non conservés, avec leur rang dans le lot et le motif
 */
record PositionBatchResult(int acceptedCount, int offDutyCount, int duplicateCount, List<Rejection> rejected) {

    PositionBatchResult {
        rejected = List.copyOf(rejected);
    }

    /** {@code PositionBatchResult.rejected[]}. */
    record Rejection(int index, RejectionReason reason) {}
}
