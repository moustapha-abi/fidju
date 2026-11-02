package sn.fidju.shared;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Livraisons incomplètes lues et supprimées directement dans {@code fidju.event_publication} (schéma de Spring Modulith
 * 1.4, migration V16 ; schéma {@code fidju} fixé par {@code spring.modulith.events.jdbc.schema}). Ne lit jamais la
 * colonne {@code serialized_event}.
 */
@Component
class JdbcIncompleteDeliveries implements IncompleteDeliveries {

    /** Nombre maximal de lignes supprimées par requête : une purge importante passe en plusieurs requêtes courtes. */
    static final int DELETE_BATCH_SIZE = 500;

    private static final String SELECT_PUBLISHED_BEFORE = "SELECT id, event_type, listener_id, publication_date"
            + " FROM fidju.event_publication WHERE completion_date IS NULL AND publication_date < ?"
            + " ORDER BY publication_date, id";

    private static final String DELETE_PUBLISHED_BEFORE = "DELETE FROM fidju.event_publication WHERE id IN"
            + " (SELECT id FROM fidju.event_publication WHERE completion_date IS NULL AND publication_date < ?"
            + " ORDER BY publication_date, id LIMIT ?)";

    private final JdbcTemplate jdbc;

    JdbcIncompleteDeliveries(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<IncompleteDelivery> publishedBefore(Instant instant) {
        return jdbc.query(
                SELECT_PUBLISHED_BEFORE,
                (rs, row) -> new IncompleteDelivery(
                        rs.getObject("id", UUID.class),
                        rs.getString("event_type"),
                        rs.getString("listener_id"),
                        rs.getObject("publication_date", OffsetDateTime.class).toInstant()),
                utc(instant));
    }

    @Override
    public int deletePublishedBefore(Instant instant) {
        OffsetDateTime before = utc(instant);
        int total = 0;
        int deleted;
        do {
            deleted = jdbc.update(DELETE_PUBLISHED_BEFORE, before, DELETE_BATCH_SIZE);
            total += deleted;
        } while (deleted == DELETE_BATCH_SIZE);
        return total;
    }

    private static OffsetDateTime utc(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
