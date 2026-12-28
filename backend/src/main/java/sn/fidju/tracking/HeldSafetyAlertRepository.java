package sn.fidju.tracking;

import java.sql.Types;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/** Écritures des alertes {@code HELD_SAFETY_ALERT} (migration V58) ; leur lecture est celle d'{@link AlertRepository}. */
@Repository
class HeldSafetyAlertRepository {

    private final NamedParameterJdbcTemplate jdbc;

    HeldSafetyAlertRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Chauffeurs qui ont une alerte en cours (non résolue, sans issue) sur ce téléphone, avec son identifiant. */
    Map<UUID, UUID> currentAlertsByDriver(UUID tabletId) {
        Map<UUID, UUID> alerts = new LinkedHashMap<>();
        jdbc.query(
                "SELECT driver_id, id FROM alerts WHERE tablet_id = :tabletId AND type = 'HELD_SAFETY_ALERT'"
                        + " AND status <> 'RESOLVED' AND held_safety_outcome IS NULL ORDER BY created_at, id",
                new MapSqlParameterSource("tabletId", tabletId),
                rs -> {
                    alerts.put(rs.getObject("driver_id", UUID.class), rs.getObject("id", UUID.class));
                });
        return alerts;
    }

    /**
     * Alerte {@code OPEN} à créer.
     *
     * @param outcome {@code null} pour une alerte en cours ; renseignée pour une alerte en attente d'accusé
     */
    record NewAlert(
            UUID id,
            UUID tabletId,
            UUID driverId,
            UUID vehicleId,
            HeldSafetyAlertRules.Held held,
            HeldSafetyAlertOutcome outcome,
            Instant createdAt) {}

    void insert(NewAlert alert) {
        jdbc.update(
                "INSERT INTO alerts (id, type, status, tablet_id, driver_id, vehicle_id, held_actions, held_since,"
                        + " held_safety_outcome, created_at)"
                        + " VALUES (:id, 'HELD_SAFETY_ALERT', 'OPEN', :tabletId, :driverId, :vehicleId,"
                        + " CAST(:held AS jsonb), :heldSince, :outcome, :createdAt)",
                held(alert.held())
                        .addValue("id", alert.id())
                        .addValue("tabletId", alert.tabletId())
                        .addValue("driverId", alert.driverId())
                        .addValue("vehicleId", alert.vehicleId(), Types.OTHER)
                        .addValue("outcome", alert.outcome() == null ? null : alert.outcome().name(), Types.VARCHAR)
                        .addValue("createdAt", AlertRepository.utc(alert.createdAt())));
    }

    /** Nombre et heure d'une alerte en cours. */
    void updateHeld(UUID alertId, HeldSafetyAlertRules.Held held) {
        jdbc.update(
                "UPDATE alerts SET held_actions = CAST(:held AS jsonb), held_since = :heldSince"
                        + " WHERE id = :id AND status <> 'RESOLVED' AND held_safety_outcome IS NULL",
                held(held).addValue("id", alertId));
    }

    /**
     * Point de sauvegarde de la fermeture, posé en SQL sur la connexion de la transaction en cours :
     * {@code JpaTransactionManager} avec Hibernate n'en fournit pas ({@code PROPAGATION_NESTED} refusé). Sans effet sur
     * le contexte JPA : à réserver à des écritures faites en SQL.
     */
    void savepoint() {
        jdbc.getJdbcOperations().execute("SAVEPOINT held_safety_closing");
    }

    void releaseSavepoint() {
        jdbc.getJdbcOperations().execute("RELEASE SAVEPOINT held_safety_closing");
    }

    /** Annule ce qui suit le point de sauvegarde, puis le libère ; la transaction redevient utilisable. */
    void rollbackToSavepoint() {
        jdbc.getJdbcOperations().execute("ROLLBACK TO SAVEPOINT held_safety_closing");
        releaseSavepoint();
    }

    /** Issue d'une alerte en cours, acquise une fois pour toutes ; les valeurs gardées restent. */
    boolean recordOutcome(UUID alertId, HeldSafetyAlertOutcome outcome) {
        return jdbc.update(
                        "UPDATE alerts SET held_safety_outcome = :outcome"
                                + " WHERE id = :id AND status <> 'RESOLVED' AND held_safety_outcome IS NULL",
                        new MapSqlParameterSource().addValue("id", alertId).addValue("outcome", outcome.name()))
                == 1;
    }

    /**
     * Ferme une alerte en cours, {@code OPEN} ou {@code ACKNOWLEDGED}, sur l'arrivée de l'alerte réelle : statut, issue
     * et alerte désignée d'un seul tenant (contrainte {@code alerts_held_safety_outcome_ck}).
     */
    boolean closeReceived(UUID alertId, UUID safetyAlertId, Instant resolvedAt) {
        return jdbc.update(
                        "UPDATE alerts SET status = 'RESOLVED',"
                                + " resolved_at = GREATEST(CAST(:resolvedAt AS timestamptz), created_at),"
                                + " held_safety_outcome = 'SAFETY_ALERT_RECEIVED', safety_alert_id = :safetyAlertId"
                                + " WHERE id = :id AND type = 'HELD_SAFETY_ALERT' AND status <> 'RESOLVED'"
                                + " AND held_safety_outcome IS NULL",
                        new MapSqlParameterSource()
                                .addValue("id", alertId)
                                .addValue("safetyAlertId", safetyAlertId)
                                .addValue("resolvedAt", AlertRepository.utc(resolvedAt)))
                == 1;
    }

    private static MapSqlParameterSource held(HeldSafetyAlertRules.Held held) {
        HeldDriverActionCounts counts =
                new HeldDriverActionCounts(Map.of(HeldDriverActionType.SAFETY_ALERT, held.count()));
        return new MapSqlParameterSource()
                .addValue("held", counts.json())
                .addValue("heldSince", AlertRepository.utc(held.since()), Types.TIMESTAMP_WITH_TIMEZONE);
    }
}
