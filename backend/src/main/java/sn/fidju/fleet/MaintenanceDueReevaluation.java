package sn.fidju.fleet;

import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Point d'extension : réévaluation des échéances d'entretien d'un véhicule après un changement de son kilométrage
 * (relevé de prise ou de fin de service, saisie du gestionnaire, entretien réalisé, correction ; contrat,
 * {@code recordOdometerReading} et {@code correctOdometerReading}).
 *
 * <p>Ce qui est déjà fait sans passer par ici : {@code remainingKm} et {@code dueStatus} sont calculés à chaque lecture
 * d'un plan d'après {@code Vehicle.odometerKm} ({@link MaintenanceDueRules}), et l'échéance suivante d'un plan
 * périodique est recalculée par {@link OdometerReadingService} quand le relevé de son dernier entretien est corrigé.
 *
 * <p><b>Pas encore</b> (L1-FLT-02, partie suivante) : publier ici {@code MaintenanceDueChanged}
 * ({@code docs/conception/evenements-modules.md}, section 3.2), d'où le module {@code tracking} créera l'alerte
 * {@code MAINTENANCE_DUE} à l'entrée dans le préavis et la fermera ({@code RESOLVED}) à sa sortie. Appelée dans la
 * transaction de l'écriture, le véhicule verrouillé.
 */
@Component
class MaintenanceDueReevaluation {

    /** Kilométrage du véhicule recalculé après l'écriture d'un relevé ; sans effet pour l'instant. */
    void vehicleOdometerChanged(UUID vehicleId) {
        // Partie suivante : réévaluer les plans actifs du véhicule et publier MaintenanceDueChanged.
    }
}
