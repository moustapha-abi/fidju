package sn.fidju.account;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;

/**
 * Interface fournisseur (SPI) : note qu'un chauffeur lit dans son propre profil ({@code UserProfile.averageRating} de
 * {@code getMyProfile}, ADR 0033 ; {@code docs/conception/evenements-modules.md}, sections 3.1 et 3.3). Implémentée par
 * le module {@code driver} : {@code account} n'en dépend pas.
 */
public interface DriverOwnRatingProvider {

    /**
     * Note moyenne du chauffeur, arrêtée au dernier passage de minuit du fuseau métier : deux lectures d'une même journée
     * rendent la même valeur.
     *
     * @return la note, une décimale, ou vide sous le seuil
     */
    Optional<BigDecimal> ownAverage(UUID driverId);
}
