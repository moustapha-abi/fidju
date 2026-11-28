package sn.fidju.dispatch;

/**
 * Paramètres d'attribution en vigueur (schéma {@code DispatchSettings} du contrat) : rayon de recherche des chauffeurs
 * autour du départ, délai de réponse d'un chauffeur à une proposition, nombre maximal de propositions avant bascule en
 * dispatch opérateur. Les trois valeurs sont des entiers d'au moins 1 ; aucune n'a de valeur par défaut : ce sont celles
 * que l'administrateur a saisies (dossier de conception, section 6 : paramètres calibrés pendant le pilote).
 *
 * <p>Sert de réponse à {@code getDispatchSettings} et {@code updateDispatchSettings}, et de valeur rendue par
 * {@link DispatchSettingsService#current()} aux autres parties du module.
 *
 * @param searchRadiusMeters rayon de recherche des chauffeurs, en mètres
 * @param offerTimeoutSeconds délai de réponse d'un chauffeur à une proposition, en secondes
 * @param maxAttempts nombre maximal de propositions
 */
public record DispatchSettings(int searchRadiusMeters, int offerTimeoutSeconds, int maxAttempts) {

    public DispatchSettings {
        if (searchRadiusMeters < 1 || offerTimeoutSeconds < 1 || maxAttempts < 1) {
            throw new IllegalArgumentException("Les paramètres d'attribution sont des entiers d'au moins 1.");
        }
    }
}
