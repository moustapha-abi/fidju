package sn.fidju.safety;

import java.sql.Types;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Accès à la table {@code safety_alert_escalations} (migration V47) : l'échéance d'escalade par SMS d'une alerte de
 * sécurité. Interne au module.
 *
 * <p>Table propre au module Sécurité, et non colonne du registre {@code alerts} du module Suivi : l'échéance est une
 * règle de Sécurité, interne (aucun champ du contrat) et propre aux alertes {@code SAFETY}, ce qui évite d'élargir
 * l'API publique du registre. Une ligne par alerte qui a une échéance ; pas de ligne, pas d'échéance. Écrite une fois,
 * dans la transaction de la création de l'alerte, jamais mise à jour ni supprimée par l'application (droits retirés dans afterMigrate.sql) : aucun numéro, aucune donnée personnelle.
 */
@Component
class SafetyEscalationDeadlines {

    private static final String INSERT = "INSERT INTO fidju.safety_alert_escalations (alert_id, escalation_due_at)"
            + " VALUES (:alertId, :dueAt)";

    private final NamedParameterJdbcTemplate jdbc;

    SafetyEscalationDeadlines(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Enregistre l'échéance de l'alerte, dans la transaction de l'appelant. */
    void record(UUID alertId, Instant dueAt) {
        jdbc.update(
                INSERT,
                new MapSqlParameterSource()
                        .addValue("alertId", alertId)
                        .addValue("dueAt", dueAt.atOffset(ZoneOffset.UTC), Types.TIMESTAMP_WITH_TIMEZONE));
    }
}
