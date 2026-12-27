package sn.fidju.tracking;

import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import sn.fidju.account.Role;

/**
 * Types d'alerte visibles d'un appelant selon ses rôles, d'après les descriptions de {@code listAlerts},
 * {@code getAlert} et {@code acknowledgeAlert} du contrat :
 *
 * <ul>
 *   <li>{@link AlertType#DRIVER_LICENSE_EXPIRING} (dossier chauffeur) : {@code FLEET_MANAGER} et {@code ADMIN} ;
 *   <li>{@link AlertType#OFF_DUTY_MOVEMENT} et {@link AlertType#OFF_SCHEDULE_SHIFT} (contrôle de l'activité des
 *       chauffeurs salariés, ADR 0011) et {@link AlertType#HELD_DRIVER_ACTIONS} (ADR 0014, arbitrage 3) :
 *       {@code FLEET_MANAGER} seulement ;
 *   <li>{@link AlertType#HELD_SAFETY_ALERT} (ADR 0093) : la règle de {@link AlertType#SAFETY}, quelle qu'elle soit ;
 *   <li>les autres types : tout rôle de lecture des alertes ({@code OPERATOR}, {@code FLEET_MANAGER}, {@code SUPPORT},
 *       {@code ADMIN}).
 * </ul>
 *
 * <p>Un appelant qui a plusieurs rôles voit l'union de ce que voit chacun. Une alerte invisible est filtrée de la liste,
 * même demandée par le filtre {@code type}, et rendue {@code 404 RESOURCE_NOT_FOUND} par {@code getAlert}, pour ne pas
 * révéler son existence. Les types restreints ne sont pas tous produits à ce jour : la règle est en place pour les stories qui
 * produiront les autres.
 *
 * <p>Accusé de réception ({@code acknowledgeAlert}, {@code x-roles: [OPERATOR, FLEET_MANAGER, ADMIN]}, sans
 * {@code SUPPORT}) : mêmes restrictions par type ; une alerte que l'appelant ne peut pas accuser est rendue
 * {@code 404 RESOURCE_NOT_FOUND}, comme {@code getAlert} ({@link #acknowledgerRole}).
 */
final class AlertVisibility {

    /** Rôles de lecture des alertes ({@code x-roles} de {@code listAlerts} et {@code getAlert}). */
    static final Set<Role> READERS = EnumSet.of(Role.OPERATOR, Role.FLEET_MANAGER, Role.SUPPORT, Role.ADMIN);

    /** Rôles de l'accusé de réception ({@code x-roles} de {@code acknowledgeAlert}). */
    static final Set<Role> ACKNOWLEDGERS = EnumSet.of(Role.OPERATOR, Role.FLEET_MANAGER, Role.ADMIN);

    /**
     * Ordre de préférence du rôle retenu comme auteur ({@code acknowledgedBy.role}) quand l'appelant a plusieurs rôles
     * admis : {@code ADMIN}, puis {@code FLEET_MANAGER}, puis {@code OPERATOR} (même principe que l'auteur d'un créneau
     * du planning, module {@code driver}).
     */
    private static final List<Role> ACKNOWLEDGER_PREFERENCE = List.of(Role.ADMIN, Role.FLEET_MANAGER, Role.OPERATOR);

    private AlertVisibility() {}

    /**
     * Rôle sous lequel un appelant de ces rôles peut accuser réception d'une alerte de ce type, celui qui est journalisé
     * comme auteur ; vide s'il ne le peut pas.
     */
    static Optional<Role> acknowledgerRole(AlertType type, Set<Role> roles) {
        if (type == AlertType.HELD_SAFETY_ALERT) {
            return acknowledgerRole(AlertType.SAFETY, roles);
        }
        return ACKNOWLEDGER_PREFERENCE.stream()
                .filter(roles::contains)
                .filter(role -> switch (type) {
                    case DRIVER_LICENSE_EXPIRING -> role == Role.FLEET_MANAGER || role == Role.ADMIN;
                    case OFF_DUTY_MOVEMENT, OFF_SCHEDULE_SHIFT, HELD_DRIVER_ACTIONS -> role == Role.FLEET_MANAGER;
                    case TABLET_SILENT, OUT_OF_ZONE, SAFETY, MAINTENANCE_DUE -> ACKNOWLEDGERS.contains(role);
                    case HELD_SAFETY_ALERT -> throw new IllegalStateException("Règle de SAFETY, appliquée plus haut.");
                })
                .findFirst();
    }

    /** Vrai si un appelant de ces rôles peut voir une alerte de ce type. */
    static boolean isVisible(AlertType type, Set<Role> roles) {
        return switch (type) {
            case DRIVER_LICENSE_EXPIRING -> roles.contains(Role.FLEET_MANAGER) || roles.contains(Role.ADMIN);
            case OFF_DUTY_MOVEMENT, OFF_SCHEDULE_SHIFT, HELD_DRIVER_ACTIONS -> roles.contains(Role.FLEET_MANAGER);
            case TABLET_SILENT, OUT_OF_ZONE, SAFETY, MAINTENANCE_DUE -> roles.stream().anyMatch(READERS::contains);
            case HELD_SAFETY_ALERT -> isVisible(AlertType.SAFETY, roles);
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
