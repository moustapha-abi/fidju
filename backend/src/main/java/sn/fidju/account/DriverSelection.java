package sn.fidju.account;

import java.util.Collection;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Comptes chauffeurs retenus par {@link UserDirectory#findDriversByName} : tous, seulement ceux des identifiants donnés,
 * ou tous sauf ceux-là. Le module {@code driver} s'en sert pour filtrer la liste des chauffeurs sur leur disponibilité
 * ({@code listDrivers}, L1-DSP-02) sans casser la pagination : les chauffeurs en service sont peu nombreux (un par
 * véhicule au plus), leurs identifiants tiennent dans la requête.
 *
 * @param mode tous, seulement ou sauf
 * @param ids identifiants concernés ; vide pour {@link Mode#ALL}
 */
public record DriverSelection(Mode mode, Set<UUID> ids) {

    /** Portée de la sélection. */
    public enum Mode {
        /** Tous les comptes chauffeurs. */
        ALL,
        /** Seulement les comptes chauffeurs de ces identifiants. */
        ONLY,
        /** Tous les comptes chauffeurs sauf ceux de ces identifiants. */
        EXCEPT
    }

    public DriverSelection {
        Objects.requireNonNull(mode, "mode");
        ids = Set.copyOf(ids);
        if (mode == Mode.ALL && !ids.isEmpty()) {
            throw new IllegalArgumentException("Aucun identifiant attendu pour la sélection de tous les chauffeurs.");
        }
    }

    public static DriverSelection all() {
        return new DriverSelection(Mode.ALL, Set.of());
    }

    public static DriverSelection only(Collection<UUID> ids) {
        return new DriverSelection(Mode.ONLY, Set.copyOf(ids));
    }

    public static DriverSelection except(Collection<UUID> ids) {
        return new DriverSelection(Mode.EXCEPT, Set.copyOf(ids));
    }

    /** Vrai si la sélection ne peut retenir aucun compte ({@link Mode#ONLY} sans identifiant). */
    public boolean selectsNothing() {
        return mode == Mode.ONLY && ids.isEmpty();
    }
}
