package sn.fidju.ride;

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
 * Effacement à l'échéance des données d'un compte passager tenues par le module Courses (L1-ACC-03) : les courses
 * restent, avec leurs montants, leurs statuts et leur journal, mais ne sont plus rattachées au compte.
 *
 * <ul>
 *   <li>{@code ride_share_links} : liens des courses du compte supprimés (ils désignent le passager par sa course) ;
 *   <li>{@code rides} : {@code passenger_id} effacé, ainsi que {@code cancelled_by_user_id} quand c'est le sien ; course
 *       datée par {@code passenger_detached_at}, {@code revision} avancée d'un cran. {@code version} et statut ne
 *       changent pas : ce n'est pas une transition, rien n'est journalisé dans la course ni publié. Départ et arrivée
 *       suivent leur propre durée de 12 mois ({@link RideAnonymization}). Le motif d'une annulation faite par le
 *       passager, texte libre de sa main, est effacé ; celui du chauffeur ou de l'opérateur reste ;
 *   <li>{@code ride_events} : compte retiré des transitions dont le passager est l'auteur ; la ligne et son rôle
 *       restent ;
 *   <li>{@code ride_idempotent_requests} : réponses mémorisées du compte supprimées ; dans celles d'autres appelants
 *       (opérateur, chauffeur), {@code passenger} et {@code cancellation.cancelledBy.userId} qui portent ce compte
 *       passent à {@code null}, et le motif écrit par le passager en est retiré. La clé reste : un renvoi
 *       ne crée pas de doublon ;
 *   <li>{@code ride_payment_timeouts} et {@code landmarks} : aucune donnée du compte.
 * </ul>
 *
 * <p>Les courses saisies par l'opérateur et les courses hélées n'ont pas de compte passager : aucune n'est touchée, même
 * au même numéro. Idempotent. Un échec remonte à l'appelant, dont la transaction est annulée. Aucun journal.
 */
@Component
class RidePassengerDataEraser implements PassengerDataEraser {

    private static final String DELETE_SHARE_LINKS = "DELETE FROM fidju.ride_share_links WHERE ride_id IN"
            + " (SELECT id FROM fidju.rides WHERE passenger_id = :passengerId)";

    private static final String DETACH_RIDES = "UPDATE fidju.rides SET passenger_id = NULL,"
            + " passenger_detached_at = :now,"
            + " cancellation_reason = CASE WHEN cancelled_by_user_id = :passengerId THEN NULL"
            + " ELSE cancellation_reason END,"
            + " cancelled_by_user_id = NULLIF(cancelled_by_user_id, :passengerId), revision = revision + 1"
            + " WHERE passenger_id = :passengerId";

    private static final String DETACH_EVENTS = "UPDATE fidju.ride_events SET actor_user_id = NULL,"
            + " actor_detached_at = :now WHERE actor_user_id = :passengerId AND actor_role = 'PASSENGER'";

    private static final String DELETE_OWN_RESPONSES =
            "DELETE FROM fidju.ride_idempotent_requests WHERE caller_id = :passengerId";

    /** Par la course, et non par l'auteur : la vue du chauffeur ne porte pas le compte du passager (ADR 0069). */
    private static final String REDACT_REASON = "UPDATE fidju.ride_idempotent_requests SET response_body ="
            + " (response_body::jsonb #- '{cancellation,reason}')::text"
            + " WHERE response_body::jsonb #>> '{cancellation,cancelledBy,role}' = 'PASSENGER'"
            + " AND response_body::jsonb ->> 'id' IN"
            + " (SELECT id::text FROM fidju.rides WHERE passenger_id = :passengerId)";

    private static final String REDACT_PASSENGER = "UPDATE fidju.ride_idempotent_requests SET response_body ="
            + " jsonb_set(response_body::jsonb, '{passenger}', 'null'::jsonb)::text"
            + " WHERE response_body::jsonb #>> '{passenger,id}' = :passengerText";

    private static final String REDACT_CANCELLER = "UPDATE fidju.ride_idempotent_requests SET response_body ="
            + " jsonb_set(response_body::jsonb, '{cancellation,cancelledBy,userId}', 'null'::jsonb)::text"
            + " WHERE response_body::jsonb #>> '{cancellation,cancelledBy,userId}' = :passengerText";

    private final NamedParameterJdbcTemplate jdbc;
    private final Clock clock;

    RidePassengerDataEraser(NamedParameterJdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Override
    public OwningModule module() {
        return OwningModule.RIDE;
    }

    @Override
    @Transactional
    public void erase(UUID passengerId) {
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("passengerId", passengerId, Types.OTHER)
                .addValue("passengerText", passengerId.toString())
                .addValue(
                        "now",
                        clock.instant().truncatedTo(ChronoUnit.MILLIS).atOffset(ZoneOffset.UTC),
                        Types.TIMESTAMP_WITH_TIMEZONE);
        // Avant le détachement : les liens et les motifs mémorisés se retrouvent par le compte de leur course.
        jdbc.update(DELETE_SHARE_LINKS, parameters);
        jdbc.update(REDACT_REASON, parameters);
        jdbc.update(DETACH_RIDES, parameters);
        jdbc.update(DETACH_EVENTS, parameters);
        jdbc.update(DELETE_OWN_RESPONSES, parameters);
        jdbc.update(REDACT_PASSENGER, parameters);
        jdbc.update(REDACT_CANCELLER, parameters);
    }
}
