package sn.fidju.fleet;

/**
 * Modification partielle d'une tablette (schéma {@code TabletUpdate} du contrat) : un champ {@code null} est absent,
 * donc inchangé. L'IMEI ne se modifie pas ; l'association passe par {@link FleetService#assignTablet} et
 * {@link FleetService#unassignTablet}.
 */
public record TabletChanges(String model, String simNumber, String appVersion) {

    /** Numéro de SIM masqué (constat C47). */
    @Override
    public String toString() {
        return "TabletChanges[model=" + model + ", simNumber=" + (simNumber == null ? null : "***")
                + ", appVersion=" + appVersion + "]";
    }
}
