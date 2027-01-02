package sn.fidju.pricing;

import java.sql.Types;
import java.time.Clock;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import sn.fidju.account.PassengerDataEraser;

/**
 * Effacement à l'échéance des données d'un compte passager tenues par le module Tarification (L1-ACC-03).
 *
 * <ul>
 *   <li>{@code price_estimates} : estimations du compte supprimées, sans attendre {@link PriceEstimatePurge}, y compris
 *       celle qu'une course a reprise ({@code rides.price_estimate_id}, sans clé étrangère) : la course garde son prix,
 *       sa réduction et son montant dû ;
 *   <li>{@code promo_code_redemptions} : la ligne reste (code, course, réduction, statut), sans {@code passenger_user_id}
 *       ni {@code applied_by_user_id}, datée par {@code passenger_detached_at}. Les compteurs d'usage des codes ne
 *       changent pas ;
 *   <li>{@code promo_code_attempts} : essais refusés du compte supprimés ;
 *   <li>{@code pricing_idempotent_requests} : réponses mémorisées du compte supprimées ;
 *   <li>{@code fares}, {@code promo_codes} et {@code promo_code_changes} : aucune donnée d'un passager.
 * </ul>
 *
 * <p>Les estimations et les usages saisis par l'opérateur n'ont pas de compte passager : aucun n'est touché, même au même
 * numéro. Idempotent. Un échec remonte à l'appelant, dont la transaction est annulée. Aucun journal.
 */
@Component
class PricingPassengerDataEraser implements PassengerDataEraser {

    private static final String DELETE_ESTIMATES =
            "DELETE FROM fidju.price_estimates WHERE created_by_user_id = :passengerId";

    private static final String DETACH_REDEMPTIONS = "UPDATE fidju.promo_code_redemptions SET passenger_user_id = NULL,"
            + " applied_by_user_id = NULL, passenger_detached_at = :now WHERE passenger_user_id = :passengerId";

    private static final String DELETE_ATTEMPTS =
            "DELETE FROM fidju.promo_code_attempts WHERE user_id = :passengerId";

    private static final String DELETE_RESPONSES =
            "DELETE FROM fidju.pricing_idempotent_requests WHERE caller_id = :passengerId";

    private final NamedParameterJdbcTemplate jdbc;
    private final Clock clock;

    PricingPassengerDataEraser(NamedParameterJdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Override
    public OwningModule module() {
        return OwningModule.PRICING;
    }

    @Override
    @Transactional
    public void erase(UUID passengerId) {
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("passengerId", passengerId, Types.OTHER)
                .addValue(
                        "now",
                        clock.instant().truncatedTo(ChronoUnit.MILLIS).atOffset(ZoneOffset.UTC),
                        Types.TIMESTAMP_WITH_TIMEZONE);
        jdbc.update(DELETE_ESTIMATES, parameters);
        jdbc.update(DETACH_REDEMPTIONS, parameters);
        jdbc.update(DELETE_ATTEMPTS, parameters);
        jdbc.update(DELETE_RESPONSES, parameters);
    }
}
