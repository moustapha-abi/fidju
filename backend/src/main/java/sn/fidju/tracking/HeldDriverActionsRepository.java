package sn.fidju.tracking;

import java.time.Instant;
import java.sql.Types;
import java.time.OffsetDateTime;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Écritures des actions gardées (migration V57) : les alertes {@code HELD_DRIVER_ACTIONS} et, à part, l'état des
 * signalements de chaque téléphone qui sert à ne compter qu'une fois chaque suppression. La lecture des alertes reste
 * celle d'{@link AlertRepository}.
 */
@Repository
class HeldDriverActionsRepository {

    private final NamedParameterJdbcTemplate jdbc;

    HeldDriverActionsRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    record TabletReports(Instant lastReportedAt, Instant countersStartedAt) {}

    Optional<TabletReports> findReports(UUID tabletId) {
        return jdbc
                .query(
                        "SELECT last_reported_at, counters_started_at FROM held_action_tablet_reports"
                                + " WHERE tablet_id = :tabletId",
                        new MapSqlParameterSource("tabletId", tabletId),
                        (rs, row) -> new TabletReports(
                                rs.getObject("last_reported_at", OffsetDateTime.class).toInstant(),
                                rs.getObject("counters_started_at", OffsetDateTime.class).toInstant()))
                .stream()
                .findFirst();
    }

    void saveReports(UUID tabletId, TabletReports reports) {
        jdbc.update(
                "INSERT INTO held_action_tablet_reports (tablet_id, last_reported_at, counters_started_at)"
                        + " VALUES (:tabletId, :lastReportedAt, :countersStartedAt)"
                        + " ON CONFLICT (tablet_id) DO UPDATE SET last_reported_at = EXCLUDED.last_reported_at,"
                        + " counters_started_at = EXCLUDED.counters_started_at",
                new MapSqlParameterSource()
                        .addValue("tabletId", tabletId)
                        .addValue("lastReportedAt", AlertRepository.utc(reports.lastReportedAt()))
                        .addValue("countersStartedAt", AlertRepository.utc(reports.countersStartedAt())));
    }

    /** Nouveau départ : les plus hauts totaux de l'ancien ne valent plus. */
    void deleteTotals(UUID tabletId) {
        jdbc.update(
                "DELETE FROM held_action_expired_totals WHERE tablet_id = :tabletId",
                new MapSqlParameterSource("tabletId", tabletId));
    }

    /**
     * Retient les totaux qui dépassent le plus haut total connu et rend le seul excédent ; un total égal ou inférieur
     * ne change rien. Appelée sous le verrou {@link AlertRepository#lockHeldDriverActions}.
     */
    HeldDriverActionCounts raiseTotals(UUID tabletId, UUID driverId, HeldDriverActionCounts totals) {
        if (totals.isEmpty()) {
            return HeldDriverActionCounts.NONE;
        }
        MapSqlParameterSource key = new MapSqlParameterSource()
                .addValue("tabletId", tabletId)
                .addValue("driverId", driverId);
        Map<HeldDriverActionType, Integer> highest = new EnumMap<>(HeldDriverActionType.class);
        jdbc.query(
                "SELECT action_type, highest_total FROM held_action_expired_totals"
                        + " WHERE tablet_id = :tabletId AND driver_id = :driverId",
                key,
                rs -> {
                    highest.put(
                            HeldDriverActionType.valueOf(rs.getString("action_type")), rs.getInt("highest_total"));
                });
        Map<HeldDriverActionType, Integer> excess = new EnumMap<>(HeldDriverActionType.class);
        totals.byType().forEach((type, total) -> {
            int known = highest.getOrDefault(type, 0);
            if (total <= known) {
                return;
            }
            excess.put(type, total - known);
            jdbc.update(
                    "INSERT INTO held_action_expired_totals (tablet_id, driver_id, action_type, highest_total)"
                            + " VALUES (:tabletId, :driverId, :type, :total)"
                            + " ON CONFLICT (tablet_id, driver_id, action_type)"
                            + " DO UPDATE SET highest_total = EXCLUDED.highest_total",
                    new MapSqlParameterSource(key.getValues())
                            .addValue("type", type.name())
                            .addValue("total", total));
        });
        return new HeldDriverActionCounts(excess);
    }

    /** Chauffeurs qui ont une alerte non résolue sur ce téléphone, avec son identifiant. */
    Map<UUID, UUID> unresolvedAlertsByDriver(UUID tabletId) {
        Map<UUID, UUID> alerts = new LinkedHashMap<>();
        jdbc.query(
                "SELECT driver_id, id FROM alerts WHERE tablet_id = :tabletId AND type = 'HELD_DRIVER_ACTIONS'"
                        + " AND status <> 'RESOLVED' ORDER BY created_at, id",
                new MapSqlParameterSource("tabletId", tabletId),
                rs -> {
                    alerts.put(rs.getObject("driver_id", UUID.class), rs.getObject("id", UUID.class));
                });
        return alerts;
    }

    record NewAlert(
            UUID id,
            UUID tabletId,
            UUID driverId,
            UUID shiftId,
            UUID vehicleId,
            HeldDriverActionsRules.Held held,
            HeldDriverActionCounts expired,
            Instant createdAt) {}

    void insert(NewAlert alert) {
        jdbc.update(
                "INSERT INTO alerts (id, type, status, tablet_id, driver_id, shift_id, vehicle_id, held_actions,"
                        + " held_since, expired_actions, created_at)"
                        + " VALUES (:id, 'HELD_DRIVER_ACTIONS', 'OPEN', :tabletId, :driverId, :shiftId, :vehicleId,"
                        + " CAST(:held AS jsonb), :heldSince, CAST(:expired AS jsonb), :createdAt)",
                new MapSqlParameterSource()
                        .addValue("id", alert.id())
                        .addValue("tabletId", alert.tabletId())
                        .addValue("driverId", alert.driverId())
                        .addValue("shiftId", alert.shiftId(), Types.OTHER)
                        .addValue("vehicleId", alert.vehicleId(), Types.OTHER)
                        .addValue("held", alert.held().actions().json())
                        .addValue("heldSince", AlertRepository.utc(alert.held().since()), Types.TIMESTAMP_WITH_TIMEZONE)
                        .addValue("expired", alert.expired().json())
                        .addValue("createdAt", AlertRepository.utc(alert.createdAt())));
    }

    void updateCounts(UUID alertId, HeldDriverActionsRules.Held held, HeldDriverActionCounts expired) {
        jdbc.update(
                "UPDATE alerts SET held_actions = CAST(:held AS jsonb), held_since = :heldSince,"
                        + " expired_actions = CAST(:expired AS jsonb) WHERE id = :id AND status <> 'RESOLVED'",
                new MapSqlParameterSource()
                        .addValue("id", alertId)
                        .addValue("held", held.actions().json())
                        .addValue("heldSince", AlertRepository.utc(held.since()), Types.TIMESTAMP_WITH_TIMEZONE)
                        .addValue("expired", expired.json()));
    }
}
