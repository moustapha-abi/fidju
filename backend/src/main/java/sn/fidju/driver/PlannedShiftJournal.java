package sn.fidju.driver;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Types;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import sn.fidju.driver.PlannedShiftEntity.Snapshot;
import sn.fidju.shared.IdGenerator;

/**
 * Journal des créneaux planifiés (table {@code planned_shift_changes}, migration V12) : chaque création, modification
 * et annulation, avec qui (compte et rôle), quand (heure du serveur), l'état avant et l'état après.
 *
 * <p>Écrit dans la transaction de l'action, par la même connexion que JPA : l'action et sa ligne de journal sont
 * validées ou annulées ensemble. Le créneau doit déjà être écrit en base ({@code saveAndFlush}) : clé étrangère
 * {@code planned_shift_changes_planned_shift_fk}. Les états ne reprennent que les champs du créneau
 * ({@link JournalState}) ; aucun nom ni numéro de téléphone, et jamais le texte de la note (ADR 0038, point 3) : une
 * modification qui change la note est marquée par l'indicateur « note modifiée » ({@code note_changed}, V18). Les lignes
 * sont conservées 12 mois ({@link PlannedShiftJournalPurge}).
 */
@Component
class PlannedShiftJournal {

    /** Nature d'une ligne du journal ({@code planned_shift_changes_action_ck}). */
    enum Action {
        CREATED,
        UPDATED,
        CANCELLED
    }

    /** Auteur d'une écriture du planning. */
    record Author(UUID userId, PlannedShiftAuthorRole role) {

        Author {
            Objects.requireNonNull(userId, "userId");
            Objects.requireNonNull(role, "role");
        }
    }

    /**
     * État du créneau écrit dans le journal ({@code before_state}, {@code after_state}) : les champs de {@link Snapshot}
     * sans la note, dont le texte n'est jamais enregistré (ADR 0038, point 3).
     */
    record JournalState(
            UUID driverId,
            UUID vehicleId,
            Instant startsAt,
            Instant endsAt,
            PlannedShiftStatus status,
            UUID shiftId) {

        static JournalState of(Snapshot snapshot) {
            return new JournalState(
                    snapshot.driverId(),
                    snapshot.vehicleId(),
                    snapshot.startsAt(),
                    snapshot.endsAt(),
                    snapshot.status(),
                    snapshot.shiftId());
        }
    }

    private static final String INSERT = "INSERT INTO fidju.planned_shift_changes"
            + " (id, planned_shift_id, action, actor_id, actor_role, occurred_at, before_state, after_state,"
            + " note_changed)"
            + " VALUES (:id, :plannedShiftId, :action, :actorId, :actorRole, :occurredAt,"
            + " CAST(:beforeState AS jsonb), CAST(:afterState AS jsonb), :noteChanged)";

    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final IdGenerator ids;

    PlannedShiftJournal(NamedParameterJdbcTemplate jdbc, ObjectMapper mapper, IdGenerator ids) {
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.ids = ids;
    }

    /**
     * Écrit une ligne du journal.
     *
     * @param before état avant l'action, {@code null} pour une création (et seulement pour elle)
     */
    void record(
            UUID plannedShiftId, Action action, Author author, Instant occurredAt, Snapshot before, Snapshot after) {
        if ((action == Action.CREATED) != (before == null)) {
            throw new IllegalArgumentException("Une création n'a pas d'état antérieur ; les autres actions en ont un.");
        }
        Objects.requireNonNull(after, "after");
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("id", ids.newId())
                .addValue("plannedShiftId", plannedShiftId)
                .addValue("action", action.name())
                .addValue("actorId", author.userId())
                .addValue("actorRole", author.role().name())
                .addValue("occurredAt", occurredAt.atOffset(ZoneOffset.UTC), Types.TIMESTAMP_WITH_TIMEZONE)
                .addValue("beforeState", before == null ? null : json(before), Types.VARCHAR)
                .addValue("afterState", json(after), Types.VARCHAR)
                .addValue("noteChanged", noteChanged(action, before, after), Types.BOOLEAN);
        jdbc.update(INSERT, parameters);
    }

    /** Indicateur « note modifiée » : une modification dont la note après diffère de la note avant. */
    static boolean noteChanged(Action action, Snapshot before, Snapshot after) {
        return action == Action.UPDATED && !Objects.equals(before.note(), after.note());
    }

    private String json(Snapshot snapshot) {
        try {
            return mapper.writeValueAsString(JournalState.of(snapshot));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("État du créneau non sérialisable.", e);
        }
    }
}
