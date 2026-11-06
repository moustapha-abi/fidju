package sn.fidju.tracking;

import java.util.EnumSet;
import java.util.Set;
import sn.fidju.account.Role;

/**
 * Types d'alerte visibles d'un appelant selon ses rôles, d'après les descriptions de {@code listAlerts},
 * {@code getAlert} et {@code acknowledgeAlert} du contrat (ce dernier viendra avec la partie suivante) :
 *
 * <ul>
 *   <li>{@link AlertType#DRIVER_LICENSE_EXPIRING} (dossier chauffeur) : {@code FLEET_MANAGER} et {@code ADMIN} ;
 *   <li>{@link AlertType#OFF_DUTY_MOVEMENT} et {@link AlertType#OFF_SCHEDULE_SHIFT} (contrôle de l'activité des
 *       chauffeurs salariés, ADR 0011) : {@code FLEET_MANAGER} seulement ;
 *   <li>les autres types : tout rôle de lecture des alertes ({@code OPERATOR}, {@code FLEET_MANAGER}, {@code SUPPORT},
 *       {@code ADMIN}).
 * </ul>
 *
 * <p>Un appelant qui a plusieurs rôles voit l'union de ce que voit chacun. Une alerte invisible est filtrée de la liste,
 * même demandée par le filtre {@code type}, et rendue {@code 404 RESOURCE_NOT_FOUND} par {@code getAlert}, pour ne pas
 * révéler son existence. Seul {@link AlertType#TABLET_SILENT} est produit aujourd'hui : la règle est en place pour les
 * types restreints que les stories suivantes produiront.
 */
final class AlertVisibility {

    /** Rôles de lecture des alertes ({@code x-roles} de {@code listAlerts} et {@code getAlert}). */
    static final Set<Role> READERS = EnumSet.of(Role.OPERATOR, Role.FLEET_MANAGER, Role.SUPPORT, Role.ADMIN);

    private AlertVisibility() {}

    /** Vrai si un appelant de ces rôles peut voir une alerte de ce type. */
    static boolean isVisible(AlertType type, Set<Role> roles) {
        return switch (type) {
            case DRIVER_LICENSE_EXPIRING -> roles.contains(Role.FLEET_MANAGER) || roles.contains(Role.ADMIN);
            case OFF_DUTY_MOVEMENT, OFF_SCHEDULE_SHIFT -> roles.contains(Role.FLEET_MANAGER);
            case TABLET_SILENT, OUT_OF_ZONE, SAFETY, MAINTENANCE_DUE -> roles.stream().anyMatch(READERS::contains);
        };
    }

    /** Types visibles d'un appelant de ces rôles ; vide s'il n'en voit aucun. */
    static Set<AlertType> visibleTypes(Set<Role> roles) {
        Set<AlertType> visible = EnumSet.noneOf(AlertType.class);
        for (AlertType type : AlertType.values()) {
            if (isVisible(type, roles)) {
                visible.add(type);
            }
        }
        return visible;
    }
}
