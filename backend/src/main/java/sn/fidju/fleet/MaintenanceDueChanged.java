package sn.fidju.fleet;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Événement publié à chaque réévaluation de l'échéance d'un plan d'entretien ({@code docs/conception/evenements-modules.md},
 * section 3.2) : relevé de kilométrage (prise ou fin de service, saisie du gestionnaire, entretien réalisé, correction),
 * entretien enregistré, plan créé, modifié ou désactivé. Publié par {@link MaintenanceDueReevaluation}, juste avant la
 * validation de la transaction qui a changé l'échéance, d'après l'état final de cette transaction.
 *
 * <p>Livraison « après validation, enregistrée » (règle 5) : consommé par le module {@code tracking}, qui ouvre ou ferme
 * l'alerte {@code MAINTENANCE_DUE} du plan. Le consommateur relit le plan par l'API publique
 * ({@link MaintenancePlanService#getPlan}) : l'état porté ici est celui du moment de la publication, et deux livraisons
 * peuvent arriver dans le désordre.
 *
 * <p>Aucune donnée personnelle : identifiants, état et heure seulement (règle 6).
 *
 * @param dueStatus état de l'échéance d'après le kilométrage du véhicule et la date du jour (fuseau métier) au moment de
 *     la publication
 * @param occurredAt heure de la réévaluation par le serveur (UTC)
 */
public record MaintenanceDueChanged(
        UUID maintenancePlanId, UUID vehicleId, MaintenanceDueStatus dueStatus, Instant occurredAt) {

    public MaintenanceDueChanged {
        Objects.requireNonNull(maintenancePlanId, "maintenancePlanId");
        Objects.requireNonNull(vehicleId, "vehicleId");
        Objects.requireNonNull(dueStatus, "dueStatus");
        Objects.requireNonNull(occurredAt, "occurredAt");
    }
}
