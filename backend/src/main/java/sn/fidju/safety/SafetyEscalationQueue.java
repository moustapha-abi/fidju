package sn.fidju.safety;

import java.sql.Types;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * File des échéances d'escalade à traiter (tables {@code safety_alert_escalations}, V47, et
 * {@code safety_alert_escalation_outcomes}, V48). Interne au module.
 *
 * <p>Une échéance est « à traiter » quand elle est passée et n'a aucune issue. L'issue s'écrit une seule fois (clé
 * primaire, droits {@code SELECT} et {@code INSERT} seuls pour {@code fidju_app}) : {@code SENT} quand le SMS est parti,
 * {@code SKIPPED} quand l'alerte était déjà accusée, fermée ou escaladée à l'échéance. Aucun numéro, aucune position,
 * aucun nom dans ces tables ni dans ce qui sort de cette classe.
 */
@Component
class SafetyEscalationQueue {

    /** Issue d'une échéance d'escalade. */
    enum Outcome {
        /** Le SMS d'escalade est parti. */
        SENT,
        /** Rien à envoyer : alerte déjà accusée, fermée ou escaladée à l'échéance. */
        SKIPPED
    }

    private static final String DUE_START = "SELECT e.alert_id FROM fidju.safety_alert_escalations e"
            + " WHERE e.escalation_due_at <= :now"
            + " AND NOT EXISTS (SELECT 1 FROM fidju.safety_alert_escalation_outcomes o WHERE o.alert_id = e.alert_id)";

    private static final String DUE_EXCLUDING = " AND e.alert_id NOT IN (:excluded)";

    private static final String DUE_END = " ORDER BY e.escalation_due_at, e.alert_id LIMIT :limit";

    private static final String RECORD = "INSERT INTO fidju.safety_alert_escalation_outcomes"
            + " (alert_id, outcome, recorded_at) VALUES (:alertId, :outcome, :recordedAt)"
            + " ON CONFLICT (alert_id) DO NOTHING";

    private final NamedParameterJdbcTemplate jdbc;

    SafetyEscalationQueue(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Alertes dont l'échéance est passée ({@code escalation_due_at <= now}) et sans issue, des plus anciennes échéances
     * aux plus récentes. Une échéance très dépassée (panne du serveur) en fait partie comme les autres.
     *
     * @param excluded alertes en attente d'une nouvelle tentative : écartées de la sélection, pour qu'elles ne prennent
     *     pas la place des suivantes dans le lot
     */
    List<UUID> due(Instant now, int limit, Collection<UUID> excluded) {
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("now", now.atOffset(ZoneOffset.UTC), Types.TIMESTAMP_WITH_TIMEZONE)
                .addValue("limit", limit);
        String sql = DUE_START;
        if (!excluded.isEmpty()) {
            sql += DUE_EXCLUDING;
            parameters.addValue("excluded", List.copyOf(excluded));
        }
        return jdbc.query(sql + DUE_END, parameters, (rs, row) -> rs.getObject("alert_id", UUID.class));
    }

    /**
     * Enregistre l'issue de l'échéance, dans la transaction de l'appelant ; sans effet si une issue existe déjà.
     *
     * @return vrai si l'issue a été écrite par cet appel
     */
    boolean record(UUID alertId, Outcome outcome, Instant recordedAt) {
        return jdbc.update(
                        RECORD,
                        new MapSqlParameterSource()
                                .addValue("alertId", alertId)
                                .addValue("outcome", outcome.name())
                                .addValue(
                                        "recordedAt",
                                        recordedAt.atOffset(ZoneOffset.UTC),
                                        Types.TIMESTAMP_WITH_TIMEZONE))
                == 1;
    }
}
