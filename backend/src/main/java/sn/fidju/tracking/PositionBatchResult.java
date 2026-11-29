package sn.fidju.tracking;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;
import sn.fidju.tracking.TrackingSettings.OperatingHours;
import sn.fidju.tracking.TrackingSettings.ReportingIntervals;

/**
 * Réponse de {@code submitPositions} (schéma {@code PositionBatchResult} du contrat), sans coordonnée.
 *
 * <p>{@code reportingIntervals} et {@code operatingHours} rappellent les paramètres de suivi en vigueur
 * ({@link TrackingSettings}) au moment du lot. Ils sont absents de la réponse tant que les paramètres n'ont jamais été
 * saisis, et toujours présents ensuite (contrat 3.18.0) ; aucune valeur n'est inventée. En pratique, un lot n'est
 * jamais traité sans paramètres saisis (la taille maximale d'un lot en dépend : erreur serveur sinon) ; l'absence reste
 * représentable pour rester fidèle au schéma.
 *
 * @param acceptedCount points enregistrés
 * @param offDutyCount parmi eux, ceux classés hors service : toujours 0 sous le rôle {@code DRIVER}
 * @param duplicateCount points déjà reçus (même véhicule, même source, même heure de mesure), comptés sans erreur
 * @param rejected points rejetés, non conservés, avec leur rang dans le lot et le motif
 * @param reportingIntervals cadences en vigueur, {@code null} (absent) si les paramètres n'ont jamais été saisis
 * @param operatingHours heures d'ouverture en vigueur, {@code null} (absent) si les paramètres n'ont jamais été saisis
 */
record PositionBatchResult(
        int acceptedCount,
        int offDutyCount,
        int duplicateCount,
        List<Rejection> rejected,
        @JsonInclude(JsonInclude.Include.NON_NULL) ReportingIntervals reportingIntervals,
        @JsonInclude(JsonInclude.Include.NON_NULL) OperatingHours operatingHours) {

    PositionBatchResult {
        rejected = List.copyOf(rejected);
    }

    /** Résultat rappelant les paramètres de suivi en vigueur ({@code null} : jamais saisis). */
    static PositionBatchResult of(
            int acceptedCount,
            int offDutyCount,
            int duplicateCount,
            List<Rejection> rejected,
            TrackingSettings settings) {
        return new PositionBatchResult(
                acceptedCount,
                offDutyCount,
                duplicateCount,
                rejected,
                settings == null ? null : settings.reportingIntervals(),
                settings == null ? null : settings.operatingHours());
    }

    /** {@code PositionBatchResult.rejected[]}. */
    record Rejection(int index, RejectionReason reason) {}
}
