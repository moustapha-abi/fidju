package sn.fidju.safety;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import sn.fidju.account.PassengerDataEraser;
import sn.fidju.tracking.AlertRegistry;

/**
 * Effacement à l'échéance des données d'un compte passager tenues par le module Sécurité (L1-ACC-03). Les
 * enregistrements restent pour leur propre durée (notes et signalements : 12 mois, alertes : 12 mois après leur clôture ;
 * politique de confidentialité, §7), mais ne sont plus rattachés au compte :
 *
 * <ul>
 *   <li>{@code safety_idempotent_requests} : réponses mémorisées du compte supprimées ;
 *   <li>{@code ratings} données par le passager : auteur remplacé par un identifiant aléatoire, propre à chaque ligne,
 *       et commentaire effacé ; la note, le chauffeur noté et la date restent, donc la moyenne du chauffeur ne change
 *       pas ;
 *   <li>{@code ratings} reçues du chauffeur : personne notée et commentaire effacés ;
 *   <li>{@code ride_reports} déposés par le passager : auteur remplacé de la même façon ; la description reste, elle est
 *       l'objet même du signalement. Ceux déposés par un chauffeur ne portent pas le compte du passager ;
 *   <li>alertes {@code SAFETY}, tenues par le module Suivi : détachées par {@link AlertRegistry#detachPassenger}. Les
 *       tables d'escalade ({@code safety_alert_escalations} et {@code safety_alert_escalation_outcomes}) ne portent que
 *       l'alerte et des dates ;
 *   <li>réponses mémorisées d'autres appelants (chauffeur) sur ces notes et alertes : {@code passenger} en est retiré,
 *       {@code comment} et {@code targetUserId} passent à {@code null} (le schéma {@code Rating} exige
 *       {@code targetUserId}) ; la clé d'idempotence reste, un renvoi ne crée pas de doublon.
 * </ul>
 *
 * <p>Idempotent. Un échec remonte à l'appelant, dont la transaction est annulée. Aucun journal.
 */
@Component
class SafetyPassengerDataEraser implements PassengerDataEraser {

    private static final String DELETE_OWN_RESPONSES =
            "DELETE FROM fidju.safety_idempotent_requests WHERE caller_id = :passengerId";

    private static final String DETACH_GIVEN_RATINGS = "UPDATE fidju.ratings"
            + " SET rater_user_id = gen_random_uuid(), comment = NULL WHERE rater_user_id = :passengerId";

    private static final String DETACH_RECEIVED_RATINGS = "UPDATE fidju.ratings"
            + " SET target_user_id = NULL, comment = NULL"
            + " WHERE target_user_id = :passengerId AND rater_role = 'DRIVER' RETURNING id";

    private static final String DETACH_REPORTS = "UPDATE fidju.ride_reports"
            + " SET reporter_user_id = gen_random_uuid() WHERE reporter_user_id = :passengerId";

    private static final String REDACT_RESPONSES = "UPDATE fidju.safety_idempotent_requests SET response_body ="
            + " jsonb_set(jsonb_set(response_body::jsonb - 'passenger', '{targetUserId}', 'null'::jsonb, false),"
            + " '{comment}', 'null'::jsonb, false)::text"
            + " WHERE response_body::jsonb ->> 'id' IN (:ids)";

    private final NamedParameterJdbcTemplate jdbc;
    private final AlertRegistry alerts;

    SafetyPassengerDataEraser(NamedParameterJdbcTemplate jdbc, AlertRegistry alerts) {
        this.jdbc = jdbc;
        this.alerts = alerts;
    }

    @Override
    public OwningModule module() {
        return OwningModule.SAFETY;
    }

    @Override
    @Transactional
    public void erase(UUID passengerId) {
        MapSqlParameterSource passenger = new MapSqlParameterSource("passengerId", passengerId);
        jdbc.update(DELETE_OWN_RESPONSES, passenger);
        jdbc.update(DETACH_GIVEN_RATINGS, passenger);
        List<UUID> touched = new ArrayList<>(jdbc.queryForList(DETACH_RECEIVED_RATINGS, passenger, UUID.class));
        jdbc.update(DETACH_REPORTS, passenger);
        touched.addAll(alerts.detachPassenger(passengerId));
        if (!touched.isEmpty()) {
            jdbc.update(REDACT_RESPONSES,
                    new MapSqlParameterSource("ids", touched.stream().map(UUID::toString).toList()));
        }
    }
}
