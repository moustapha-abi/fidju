package sn.fidju.driver;

import java.time.Instant;
import java.util.UUID;

/**
 * Interface fournisseur (SPI) : notes reçues par un chauffeur de la part des passagers, pour sa note moyenne (ADR 0033,
 * L1-SAF-02 ; {@code docs/conception/evenements-modules.md}, sections 3.5 et 3.9).
 *
 * <p>Implémentée par le module {@code safety}, qui tient les notes : le module Chauffeurs ne peut pas l'appeler
 * directement sans cycle. Le module Chauffeurs fournit la fenêtre, applique le seuil et l'arrondi ({@link
 * DriverRatings}) ; le module {@code safety} ne rend que deux entiers. Ni moyenne, ni note individuelle, ni commentaire,
 * ni auteur ne sortent du module {@code safety} par ce chemin.
 */
public interface DriverRatingProvider {

    /**
     * Nombre et somme des notes que les passagers ont données au chauffeur et qui ont été enregistrées dans la fenêtre
     * {@code [from, to[} ({@code from} inclus, {@code to} exclu ; instant d'enregistrement par le serveur). Les notes
     * que le chauffeur a données aux passagers n'y comptent pas. Lu dans la transaction de l'appelant s'il y en a une.
     *
     * @return nombre {@code n} et somme {@code s} ; {@code (0, 0)} sans note
     */
    RatingTotals totals(UUID driverId, Instant from, Instant to);

    /**
     * Nombre et somme des notes d'une fenêtre.
     *
     * @param count nombre de notes, positif ou nul
     * @param sum somme de leurs valeurs (de 1 à 5 chacune), positive ou nulle
     */
    record RatingTotals(long count, long sum) {

        public RatingTotals {
            if (count < 0 || sum < 0) {
                throw new IllegalArgumentException("Nombre et somme de notes positifs ou nuls attendus.");
            }
        }
    }
}
