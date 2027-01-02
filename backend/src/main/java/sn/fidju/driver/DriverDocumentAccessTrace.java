package sn.fidju.driver;

import java.sql.Types;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import sn.fidju.shared.IdGenerator;

/**
 * Journal du dossier chauffeur (table {@code driver_document_access_traces}, V62) : qui, quand, quelle pièce, quelle
 * action. La signature de {@link #record} ne reçoit ni nom, ni numéro de pièce, ni contenu.
 *
 * <p>Écrit dans la transaction de l'opération : si l'écriture échoue, l'opération échoue et rien n'est rendu (même règle
 * que la trace des remises de caisse, ADR 0048).
 */
@Component
class DriverDocumentAccessTrace {

    /** Actions journalisées (contrainte {@code driver_document_access_traces_action_ck}). */
    enum Action {
        LISTED,
        VIEWED,
        DOWNLOADED,
        ADDED,
        REPLACED,
        UPDATED,
        DELETED
    }

    private final NamedParameterJdbcTemplate jdbc;
    private final IdGenerator ids;

    DriverDocumentAccessTrace(NamedParameterJdbcTemplate jdbc, IdGenerator ids) {
        this.jdbc = jdbc;
        this.ids = ids;
    }

    /** @param documentId pièce concernée, ou {@code null} pour la liste d'un dossier qui ne rend aucune pièce */
    void record(Action action, UUID driverId, UUID documentId, UUID userId, Instant at) {
        Objects.requireNonNull(action, "action");
        Objects.requireNonNull(driverId, "driverId");
        Objects.requireNonNull(userId, "userId");
        jdbc.update(
                "INSERT INTO fidju.driver_document_access_traces"
                        + " (id, driver_id, document_id, action, accessed_by_user_id, accessed_at)"
                        + " VALUES (:id, :driverId, :documentId, :action, :userId, :at)",
                new MapSqlParameterSource()
                        .addValue("id", ids.newId())
                        .addValue("driverId", driverId)
                        .addValue("documentId", documentId, Types.OTHER)
                        .addValue("action", action.name())
                        .addValue("userId", userId)
                        .addValue("at", at.atOffset(ZoneOffset.UTC), Types.TIMESTAMP_WITH_TIMEZONE));
    }
}
