package sn.fidju.driver;

import java.util.Collection;
import org.springframework.security.access.AccessDeniedException;

/**
 * Rôle de l'auteur d'une écriture du planning ({@code x-roles} de {@code createPlannedShift},
 * {@code updatePlannedShift} et {@code cancelPlannedShift} ; contraintes {@code planned_shifts_created_by_role_ck} et
 * {@code planned_shift_changes_actor_role_ck}).
 */
enum PlannedShiftAuthorRole {
    FLEET_MANAGER,
    ADMIN;

    /**
     * Rôle de l'auteur d'après les autorités du jeton ({@code ROLE_*}). Un jeton du back-office n'en porte
     * normalement qu'un ; s'il porte les deux, {@code ADMIN} est retenu.
     *
     * @throws AccessDeniedException si aucun des deux rôles n'est porté ({@code 403})
     */
    static PlannedShiftAuthorRole of(Collection<String> authorities) {
        if (authorities.contains("ROLE_" + ADMIN.name())) {
            return ADMIN;
        }
        if (authorities.contains("ROLE_" + FLEET_MANAGER.name())) {
            return FLEET_MANAGER;
        }
        throw new AccessDeniedException("Rôle non autorisé pour le planning des services.");
    }
}
