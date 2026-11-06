package sn.fidju.tracking;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import sn.fidju.shared.GeoPoint;

/**
 * Dépôt interne du registre des alertes (table {@code alerts}, migration V22), en SQL direct comme le reste du module :
 * la position est écrite par PostGIS ({@code ST_MakePoint}, ordre longitude puis latitude), sans type spatial côté Java.
 * Toutes les valeurs passent en paramètres liés, jamais concaténées au SQL. Aucune coordonnée n'est journalisée.
 */
@Repository
class AlertRepository {

    private static final String COLUMNS = "id, type, status, vehicle_id, driver_id, shift_id, ride_id,"
            + " ST_Y(position::geometry) AS lat, ST_X(position::geometry) AS lng, position_recorded_at, created_at,"
            + " acknowledged_at, acknowledged_by_id, acknowledged_by_role, acknowledgement_comment, resolved_at";

    /**
     * Alerte « tablette silencieuse » ouverte, sauf si une alerte de ce type non résolue existe déjà pour le véhicule
     * (index unique partiel {@code alerts_tablet_silent_unresolved_vehicle_uk}) ou si une position du service a été
     * reçue après l'instant de référence entre-temps. Une position absente donne un point {@code NULL}
     * ({@code ST_MakePoint} est strict). Le {@code NOT EXISTS} ne voit que des positions validées : contre un envoi de
     * positions encore en cours, c'est le verrou du véhicule ({@link #lockTabletSilent}) qui protège.
     */
    static final String INSERT_TABLET_SILENT = "INSERT INTO alerts (id, type, status, vehicle_id, driver_id, shift_id,"
            + " position, position_recorded_at, created_at)"
            + " SELECT CAST(:id AS uuid), 'TABLET_SILENT', 'OPEN', CAST(:vehicleId AS uuid), CAST(:driverId AS uuid),"
            + " CAST(:shiftId AS uuid), ST_SetSRID(ST_MakePoint(CAST(:lng AS double precision),"
            + " CAST(:lat AS double precision)), 4326)::geography, CAST(:positionRecordedAt AS timestamptz),"
            + " CAST(:createdAt AS timestamptz)"
            + " WHERE NOT EXISTS (SELECT 1 FROM vehicle_positions p WHERE p.vehicle_id = CAST(:vehicleId AS uuid)"
            + " AND p.shift_id = CAST(:shiftId AS uuid) AND p.on_duty"
            + " AND p.recorded_at >= CAST(:shiftStartedAt AS timestamptz)"
            + " AND p.received_at > CAST(:silentSince AS timestamptz))"
            + " ON CONFLICT (vehicle_id) WHERE type = 'TABLET_SILENT' AND status <> 'RESOLVED' DO NOTHING";

    /**
     * Espace de noms du verrou « tablette silencieuse » par véhicule : premier entier de la forme à deux entiers de
     * {@code pg_advisory_xact_lock(int, int)}. Cette forme ne rencontre jamais les verrous à une clé {@code bigint} des
     * autres modules (idempotence, planning) : PostgreSQL les distingue ({@code objsubid} 2 contre 1 dans
     * {@code pg_locks}). Valeur arbitraire, propre à cette alerte ; à ne pas réutiliser pour un autre verrou.
     */
    static final int TABLET_SILENT_LOCK_NAMESPACE = 0x54534c54;

    static final String LOCK_TABLET_SILENT = "SELECT pg_advisory_xact_lock(:namespace, :vehicleKey)";

    private final NamedParameterJdbcTemplate jdbc;

    AlertRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Alerte lue en base. Ni coordonnée ni commentaire dans un journal. */
    record StoredAlert(
            UUID id,
            AlertType type,
            AlertStatus status,
            UUID vehicleId,
            UUID driverId,
            UUID shiftId,
            UUID rideId,
            GeoPoint position,
            Instant positionRecordedAt,
            Instant createdAt,
            Instant acknowledgedAt,
            UUID acknowledgedById,
            String acknowledgedByRole,
            String acknowledgementComment,
            Instant resolvedAt) {

        @Override
        public String toString() {
            return "StoredAlert[id=" + id + ", type=" + type + ", status=" + status + ", vehicleId=" + vehicleId
                    + ", coordonnées et commentaire masqués]";
        }
    }

    /**
     * Alerte « tablette silencieuse » à créer.
     *
     * @param position dernière position du service en cours, {@code null} s'il n'en a encore aucune (jamais celle d'un
     *     service précédent, option B du 6 novembre 2026) ; {@code positionRecordedAt} suit
     * @param silentSince instant de référence du délai : dernière réception d'une position du service, ou ouverture du
     *     service
     */
    record NewTabletSilentAlert(
            UUID id,
            UUID vehicleId,
            UUID driverId,
            UUID shiftId,
            Instant shiftStartedAt,
            Instant silentSince,
            GeoPoint position,
            Instant positionRecordedAt,
            Instant createdAt) {

        NewTabletSilentAlert {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(vehicleId, "vehicleId");
            Objects.requireNonNull(driverId, "driverId");
            Objects.requireNonNull(shiftId, "shiftId");
            Objects.requireNonNull(shiftStartedAt, "shiftStartedAt");
            Objects.requireNonNull(silentSince, "silentSince");
            Objects.requireNonNull(createdAt, "createdAt");
            if ((position == null) != (positionRecordedAt == null)) {
                throw new IllegalArgumentException("Une position va avec son heure de mesure.");
            }
        }

        @Override
        public String toString() {
            return "NewTabletSilentAlert[id=" + id + ", vehicleId=" + vehicleId + ", shiftId=" + shiftId
                    + ", coordonnées masquées]";
        }
    }

    /**
     * Verrou consultatif de transaction ({@code pg_advisory_xact_lock}, bloquant) du véhicule pour l'alerte « tablette
     * silencieuse » : la détection et la fermeture au retour des positions d'un même véhicule passent l'une après
     * l'autre (voir {@link SilentTabletAlerts}). Attend si une autre transaction le tient ; libéré à la fin de la
     * transaction en cours, validation ou annulation, jamais avant. Exige donc une transaction : hors transaction, le
     * verrou serait rendu dès la fin de la requête.
     *
     * <p>Ne verrouille aucune ligne, ni de {@code alerts} ni de {@code vehicles} (module Flotte) : seul ce chemin le prend.
     */
    void lockTabletSilent(UUID vehicleId) {
        jdbc.query(
                LOCK_TABLET_SILENT,
                new MapSqlParameterSource()
                        .addValue("namespace", TABLET_SILENT_LOCK_NAMESPACE)
                        .addValue("vehicleKey", tabletSilentLockKey(vehicleId)),
                (ResultSetExtractor<Void>) resultSet -> null);
    }

    /**
     * Second entier du verrou : l'empreinte {@link UUID#hashCode()} de l'identifiant du véhicule, dont le calcul est fixé
     * par la documentation de Java (stable d'une version à l'autre). Deux véhicules de même empreinte partagent le verrou
     * : ils passent alors l'un après l'autre, sans autre effet.
     */
    static int tabletSilentLockKey(UUID vehicleId) {
        return Objects.requireNonNull(vehicleId, "vehicleId").hashCode();
    }

    /**
     * Crée l'alerte, sauf doublon (alerte non résolue du véhicule) ou position reçue entre-temps.
     *
     * @return vrai si l'alerte a été créée
     */
    boolean insertTabletSilent(NewTabletSilentAlert alert) {
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("id", alert.id())
                .addValue("vehicleId", alert.vehicleId())
                .addValue("driverId", alert.driverId())
                .addValue("shiftId", alert.shiftId())
                .addValue("lat", alert.position() == null ? null : alert.position().lat(), java.sql.Types.DOUBLE)
                .addValue("lng", alert.position() == null ? null : alert.position().lng(), java.sql.Types.DOUBLE)
                .addValue("positionRecordedAt", utc(alert.positionRecordedAt()))
                .addValue("createdAt", utc(alert.createdAt()))
                .addValue("shiftStartedAt", utc(alert.shiftStartedAt()))
                .addValue("silentSince", utc(alert.silentSince()));
        return jdbc.update(INSERT_TABLET_SILENT, params) == 1;
    }

    /**
     * Ferme ({@code RESOLVED}) l'alerte « tablette silencieuse » ouverte ou accusée du véhicule.
     *
     * @return identifiants des alertes fermées (au plus une)
     */
    List<UUID> resolveTabletSilent(UUID vehicleId, Instant resolvedAt) {
        return jdbc.queryForList(
                "UPDATE alerts SET status = 'RESOLVED',"
                        + " resolved_at = GREATEST(CAST(:resolvedAt AS timestamptz), created_at)"
                        + " WHERE vehicle_id = :vehicleId AND type = 'TABLET_SILENT'"
                        + " AND status IN ('OPEN', 'ACKNOWLEDGED') RETURNING id",
                new MapSqlParameterSource()
                        .addValue("vehicleId", vehicleId)
                        .addValue("resolvedAt", utc(resolvedAt)),
                UUID.class);
    }

    /** Véhicules, parmi ceux donnés, qui ont une alerte « tablette silencieuse » ouverte ou accusée. */
    Set<UUID> vehiclesWithUnresolvedTabletSilent(Collection<UUID> vehicleIds) {
        if (vehicleIds.isEmpty()) {
            return Set.of();
        }
        return new HashSet<>(jdbc.queryForList(
                "SELECT vehicle_id FROM alerts WHERE vehicle_id IN (:vehicleIds) AND type = 'TABLET_SILENT'"
                        + " AND status <> 'RESOLVED'",
                new MapSqlParameterSource("vehicleIds", Set.copyOf(vehicleIds)),
                UUID.class));
    }

    Optional<StoredAlert> find(UUID id) {
        return jdbc.query(
                        "SELECT " + COLUMNS + " FROM alerts WHERE id = :id",
                        new MapSqlParameterSource("id", id),
                        (rs, row) -> map(rs))
                .stream()
                .findFirst();
    }

    /**
     * Filtres de {@code listAlerts}.
     *
     * @param types types retenus, jamais vide (types demandés et visibles de l'appelant)
     * @param statuses statuts retenus ; vide, tous les statuts
     * @param vehicleId véhicule, {@code null} pour tous
     * @param after clé de la dernière alerte de la page précédente, {@code null} pour la première page
     */
    record Filter(Set<AlertType> types, Set<AlertStatus> statuses, UUID vehicleId, AlertCursor.Key after) {

        Filter {
            if (types.isEmpty()) {
                throw new IllegalArgumentException("Au moins un type d'alerte.");
            }
            types = Set.copyOf(types);
            statuses = Set.copyOf(statuses);
        }
    }

    /** Alertes filtrées, triées par heure de création décroissante puis par identifiant décroissant. */
    List<StoredAlert> page(Filter filter, int limit) {
        StringBuilder sql = new StringBuilder("SELECT " + COLUMNS + " FROM alerts WHERE type IN (:types)");
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("types", filter.types().stream().map(Enum::name).toList())
                .addValue("limit", limit);
        if (!filter.statuses().isEmpty()) {
            sql.append(" AND status IN (:statuses)");
            params.addValue("statuses", filter.statuses().stream().map(Enum::name).toList());
        }
        if (filter.vehicleId() != null) {
            sql.append(" AND vehicle_id = :vehicleId");
            params.addValue("vehicleId", filter.vehicleId());
        }
        if (filter.after() != null) {
            sql.append(" AND (created_at < :afterCreatedAt OR (created_at = :afterCreatedAt AND id < :afterId))");
            params.addValue("afterCreatedAt", utc(filter.after().createdAt()));
            params.addValue("afterId", filter.after().id());
        }
        sql.append(" ORDER BY created_at DESC, id DESC LIMIT :limit");
        return jdbc.query(sql.toString(), params, (rs, row) -> map(rs));
    }

    private static StoredAlert map(ResultSet rs) throws SQLException {
        double lat = rs.getDouble("lat");
        GeoPoint position = rs.wasNull() ? null : new GeoPoint(lat, rs.getDouble("lng"));
        return new StoredAlert(
                rs.getObject("id", UUID.class),
                AlertType.valueOf(rs.getString("type")),
                AlertStatus.valueOf(rs.getString("status")),
                rs.getObject("vehicle_id", UUID.class),
                rs.getObject("driver_id", UUID.class),
                rs.getObject("shift_id", UUID.class),
                rs.getObject("ride_id", UUID.class),
                position,
                instant(rs, "position_recorded_at"),
                instant(rs, "created_at"),
                instant(rs, "acknowledged_at"),
                rs.getObject("acknowledged_by_id", UUID.class),
                rs.getString("acknowledged_by_role"),
                rs.getString("acknowledgement_comment"),
                instant(rs, "resolved_at"));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    static OffsetDateTime utc(Instant instant) {
        return instant == null ? null : instant.atOffset(ZoneOffset.UTC);
    }
}
