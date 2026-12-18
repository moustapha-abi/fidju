package sn.fidju.driver;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import sn.fidju.driver.DriverRatingProvider.RatingTotals;

/**
 * Note moyenne d'un chauffeur (ADR 0033) : le module Chauffeurs fournit la fenêtre, applique le seuil et l'arrondi ; le
 * module {@code safety} ({@link DriverRatingProvider}) ne rend que le nombre et la somme des notes. Rien n'est
 * enregistré : chaque lecture recalcule la valeur.
 *
 * <p>La fenêtre est celle des 12 mois glissants (configuration, {@link DriverRatingProperties}) qui précèdent
 * l'instant de lecture, borne haute exclue : {@code [lecture - fenêtre, lecture[}. Le calcul de la fenêtre se fait en
 * UTC (ADR 0015).
 *
 * <p>API publique du module {@code driver}, lue par la liste des chauffeurs du back-office ({@code listDrivers}), pour
 * {@code FLEET_MANAGER} et {@code ADMIN} seulement, et par le module {@code ride} pour la vue du passager d'une course
 * {@code ACCEPTEE}, {@code SUR_PLACE} ou {@code EN_COURSE} (ADR 0033) : l'appelant n'appelle jamais ce service pour un
 * autre lecteur, et la note n'entre ni dans l'attribution automatique ni dans l'attribution manuelle. Aucun journal :
 * ni note, ni somme, ni commentaire.
 */
@Service
public class DriverRatings {

    private final DriverRatingProvider provider;
    private final DriverRatingProperties properties;

    DriverRatings(DriverRatingProvider provider, DriverRatingProperties properties) {
        this.provider = Objects.requireNonNull(provider, "provider");
        this.properties = Objects.requireNonNull(properties, "properties");
    }

    /**
     * Note moyenne du chauffeur à l'instant de lecture.
     *
     * @param readAt instant de lecture, fin (exclue) de la fenêtre
     * @return la note, une décimale ({@code 4.4}), ou vide sous le seuil
     */
    public Optional<BigDecimal> averageAt(UUID driverId, Instant readAt) {
        Instant from = readAt.atOffset(ZoneOffset.UTC).minus(properties.window()).toInstant();
        RatingTotals totals = provider.totals(driverId, from, readAt);
        return DriverRatingRules.average(totals, properties.minimumRatings());
    }
}
