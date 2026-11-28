package sn.fidju.tracking;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.BatchPreparedStatementSetter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.stereotype.Repository;
import sn.fidju.shared.GeoPoint;

/**
 * Dépôt interne des positions (hypertable TimescaleDB {@code vehicle_positions}, migration V9), en SQL direct : le point
 * est écrit par PostGIS ({@code ST_MakePoint}, ordre longitude puis latitude), sans type spatial côté Java.
 *
 * <p>Dédoublonnage par (véhicule, source, heure de mesure), clé naturelle des positions (ADR 0015) : un point déjà
 * enregistré, par un lot précédent ou plus haut dans le même lot, n'est pas réécrit ({@code ON CONFLICT DO NOTHING}).
 *
 * <p>Toutes les valeurs passent en paramètres liés, jamais concaténées au SQL. Aucune coordonnée n'est journalisée.
 */
@Repository
class PositionRepository {

    static final String INSERT = "INSERT INTO vehicle_positions (vehicle_id, source, recorded_at, received_at, point,"
            + " speed_mps, heading_degrees, accuracy_meters, on_duty, shift_id)"
            + " VALUES (?, ?, ?, ?, ST_SetSRID(ST_MakePoint(?, ?), 4326)::geography, ?, ?, ?, ?, ?)"
            + " ON CONFLICT (vehicle_id, source, recorded_at) DO NOTHING";

    /**
     * Dernière position <strong>en service</strong> de chacun des véhicules donnés (ADR 0011 : une position hors service
     * n'en sort jamais). Une sous-requête {@code LATERAL} par véhicule, limitée à une ligne, parcourt l'index partiel
     * {@code vehicle_positions_on_duty_vehicle_recorded_at_idx} (V9) de chaque morceau de l'hypertable, du plus récent
     * au plus ancien, sans lire tout l'historique (contrairement à un {@code DISTINCT ON} sur toute la table). L'ordre
     * est exactement celui de l'index, sans clé de départage : deux positions en service d'un même véhicule à la même
     * heure de mesure ne peuvent venir que de deux sources, et le pilote n'en a qu'une ({@code TABLET}, ADR 0003).
     */
    static final String LATEST_ON_DUTY = "SELECT v.vehicle_id, p.source, p.recorded_at, p.received_at,"
            + " ST_Y(p.point::geometry) AS lat, ST_X(p.point::geometry) AS lng, p.speed_mps, p.heading_degrees,"
            + " p.accuracy_meters"
            + " FROM unnest(?) AS v(vehicle_id)"
            + " CROSS JOIN LATERAL (SELECT source, recorded_at, received_at, point, speed_mps, heading_degrees,"
            + " accuracy_meters FROM vehicle_positions"
            + " WHERE vehicle_positions.vehicle_id = v.vehicle_id AND on_duty"
            + " ORDER BY recorded_at DESC LIMIT 1) p";

    /**
     * Dernière position du <strong>service donné</strong> (alerte « tablette silencieuse », L1-TRK-02 ; décision du
     * product owner titulaire du 6 novembre 2026, option B) : position en service rattachée à ce service
     * ({@code shift_id}), jamais celle d'un service précédent, qui peut être d'un autre chauffeur. Même ordre que
     * {@link #LATEST_ON_DUTY} (heure de mesure décroissante, index partiel
     * {@code vehicle_positions_on_duty_vehicle_recorded_at_idx}) ; la borne sur l'heure de mesure (pas avant l'ouverture
     * du service, règle {@code OUTSIDE_SHIFT_PERIOD}) limite la lecture aux morceaux récents de l'hypertable.
     */
    static final String LATEST_OF_SHIFT = "SELECT vehicle_id, source, recorded_at, received_at,"
            + " ST_Y(point::geometry) AS lat, ST_X(point::geometry) AS lng, speed_mps, heading_degrees,"
            + " accuracy_meters"
            + " FROM vehicle_positions"
            + " WHERE vehicle_id = ? AND shift_id = ? AND on_duty AND recorded_at >= ?"
            + " ORDER BY recorded_at DESC LIMIT 1";

    /**
     * Dernière position en service de chacun des services ouverts donnés, gardée si elle est à au plus un rayon d'un
     * point (recherche des candidats à une course, {@link PositionQueries#findOnDutyWithin}). Même lecture que
     * {@link #LATEST_ON_DUTY}, mais restreinte au service : {@code shift_id} égal à celui du service ouvert (jamais la
     * position d'un service précédent du même véhicule, ADR 0047, décision 2) et heure de mesure pas avant son ouverture
     * (borne qui limite aussi la lecture aux morceaux récents de l'hypertable). Le filtre du rayon vient après : un
     * service dont la dernière position est hors du rayon n'est pas retenu sur une position plus ancienne qui serait
     * dans le rayon. Paramètres : tableaux de véhicules, de services et d'heures d'ouverture, puis longitude et latitude
     * du centre, et rayon en mètres. Le filtre d'ancienneté ({@link #LATEST_ON_DUTY_WITHIN_RECEIVED_SINCE}) porte, comme
     * celui du rayon, sur cette dernière position seulement.
     */
    static final String LATEST_ON_DUTY_WITHIN = "SELECT v.vehicle_id, p.recorded_at,"
            + " ST_Y(p.point::geometry) AS lat, ST_X(p.point::geometry) AS lng"
            + " FROM unnest(?, ?, ?) AS v(vehicle_id, shift_id, started_at)"
            + " CROSS JOIN LATERAL (SELECT recorded_at, received_at, point FROM vehicle_positions"
            + " WHERE vehicle_positions.vehicle_id = v.vehicle_id AND vehicle_positions.shift_id = v.shift_id"
            + " AND on_duty AND recorded_at >= v.started_at"
            + " ORDER BY recorded_at DESC LIMIT 1) p"
            + " WHERE ST_DWithin(p.point, ST_SetSRID(ST_MakePoint(?, ?), 4326)::geography, ?)";

    /**
     * {@link #LATEST_ON_DUTY_WITHIN} avec, en plus, le filtre d'ancienneté « tablette silencieuse » : la dernière position
     * du service ouvert n'est gardée que si le serveur l'a reçue ({@code received_at}, comme {@code SilentTabletAlerts},
     * ADR 0015, point 6) à l'instant donné ou après. Dernier paramètre : cet instant.
     */
    static final String LATEST_ON_DUTY_WITHIN_RECEIVED_SINCE = LATEST_ON_DUTY_WITHIN + " AND p.received_at >= ?";

    /**
     * Position en service du service donné immédiatement <strong>antérieure</strong> à une heure de mesure (alerte
     * {@code OUT_OF_ZONE}, L1-TRK-03 : le point précédent du même service dit si le véhicule était déjà hors zone). Même
     * index partiel que {@link #LATEST_OF_SHIFT} ; la borne basse sur l'heure de mesure (pas avant l'ouverture du
     * service) limite la lecture aux morceaux récents de l'hypertable.
     */
    static final String PREVIOUS_OF_SHIFT = "SELECT ST_Y(point::geometry) AS lat, ST_X(point::geometry) AS lng"
            + " FROM vehicle_positions"
            + " WHERE vehicle_id = ? AND shift_id = ? AND on_duty AND recorded_at >= ? AND recorded_at < ?"
            + " ORDER BY recorded_at DESC LIMIT 1";

    /**
     * Position en service du service donné immédiatement <strong>postérieure</strong> à une heure de mesure (alerte
     * {@code OUT_OF_ZONE} : un point en retard dans la zone peut faire d'un point déjà enregistré une sortie). Même
     * index partiel que {@link #PREVIOUS_OF_SHIFT}.
     */
    static final String NEXT_OF_SHIFT = "SELECT ST_Y(point::geometry) AS lat, ST_X(point::geometry) AS lng,"
            + " recorded_at"
            + " FROM vehicle_positions"
            + " WHERE vehicle_id = ? AND shift_id = ? AND on_duty AND recorded_at >= ? AND recorded_at > ?"
            + " ORDER BY recorded_at ASC LIMIT 1";

    private final JdbcTemplate jdbc;

    PositionRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Dernière position en service lue en base.
     *
     * @param receivedAt heure de réception du lot qui l'a apportée
     */
    record LatestPosition(
            UUID vehicleId,
            PositionSource source,
            Instant recordedAt,
            Instant receivedAt,
            GeoPoint point,
            Double speedMetersPerSecond,
            Double headingDegrees,
            Double accuracyMeters) {

        /** Ni coordonnée, ni vitesse, ni cap dans un journal. */
        @Override
        public String toString() {
            return "LatestPosition[vehicleId=" + vehicleId + ", source=" + source + ", recordedAt=" + recordedAt
                    + ", coordonnées masquées]";
        }
    }

    /**
     * Dernière position en service de chacun des véhicules donnés ; un véhicule sans position en service est absent de
     * la table.
     */
    Map<UUID, LatestPosition> findLatestOnDuty(Collection<UUID> vehicleIds) {
        if (vehicleIds.isEmpty()) {
            return Map.of();
        }
        UUID[] ids = Set.copyOf(vehicleIds).toArray(UUID[]::new);
        Map<UUID, LatestPosition> latest = new HashMap<>();
        jdbc.query(
                connection -> {
                    PreparedStatement ps = connection.prepareStatement(LATEST_ON_DUTY);
                    ps.setArray(1, connection.createArrayOf("uuid", ids));
                    return ps;
                },
                (RowCallbackHandler) rs -> {
                    LatestPosition position = latestPosition(rs);
                    latest.put(position.vehicleId(), position);
                });
        return Map.copyOf(latest);
    }

    /**
     * Dernière position en service des services ouverts donnés qui est à au plus {@code radiusMeters} mètres de
     * {@code center} (voir {@link #LATEST_ON_DUTY_WITHIN}). Aucune coordonnée n'est journalisée.
     *
     * @param receivedNotBefore si non nul, la dernière position n'est gardée que si le serveur l'a reçue à cet instant
     *     ou après ; nul, aucun filtre d'ancienneté
     */
    List<PositionQueries.VehiclePosition> findLatestOnDutyWithin(
            Collection<PositionQueries.ShiftOnVehicle> shifts,
            GeoPoint center,
            int radiusMeters,
            Instant receivedNotBefore) {
        if (shifts.isEmpty()) {
            return List.of();
        }
        List<PositionQueries.ShiftOnVehicle> distinct = List.copyOf(Set.copyOf(shifts));
        UUID[] vehicleIds = distinct.stream().map(PositionQueries.ShiftOnVehicle::vehicleId).toArray(UUID[]::new);
        UUID[] shiftIds = distinct.stream().map(PositionQueries.ShiftOnVehicle::shiftId).toArray(UUID[]::new);
        Timestamp[] startedAt =
                distinct.stream().map(shift -> Timestamp.from(shift.startedAt())).toArray(Timestamp[]::new);
        return jdbc.query(
                connection -> {
                    PreparedStatement ps = connection.prepareStatement(
                            receivedNotBefore == null ? LATEST_ON_DUTY_WITHIN : LATEST_ON_DUTY_WITHIN_RECEIVED_SINCE);
                    ps.setArray(1, connection.createArrayOf("uuid", vehicleIds));
                    ps.setArray(2, connection.createArrayOf("uuid", shiftIds));
                    ps.setArray(3, connection.createArrayOf("timestamptz", startedAt));
                    ps.setDouble(4, center.lng());
                    ps.setDouble(5, center.lat());
                    ps.setDouble(6, radiusMeters);
                    if (receivedNotBefore != null) {
                        ps.setTimestamp(7, Timestamp.from(receivedNotBefore));
                    }
                    return ps;
                },
                (rs, rowNum) -> new PositionQueries.VehiclePosition(
                        rs.getObject("vehicle_id", UUID.class),
                        new GeoPoint(rs.getDouble("lat"), rs.getDouble("lng")),
                        rs.getObject("recorded_at", OffsetDateTime.class).toInstant()));
    }

    /**
     * Dernière position du service donné, et d'aucun autre (voir {@link #LATEST_OF_SHIFT}).
     *
     * @return vide si aucune position de ce service n'a été enregistrée, même quand le véhicule a des positions d'un
     *     service précédent
     */
    Optional<LatestPosition> findLatestOfShift(UUID vehicleId, UUID shiftId, Instant shiftStartedAt) {
        List<LatestPosition> found = jdbc.query(
                LATEST_OF_SHIFT,
                (rs, rowNum) -> latestPosition(rs),
                vehicleId,
                shiftId,
                utc(shiftStartedAt));
        return found.stream().findFirst();
    }

    /**
     * Point du service donné qui précède {@code before} (heure de mesure), tel qu'enregistré ; vide s'il n'y en a pas.
     * Le point n'est jamais journalisé.
     */
    Optional<GeoPoint> findPointBefore(UUID vehicleId, UUID shiftId, Instant shiftStartedAt, Instant before) {
        return jdbc.query(
                        PREVIOUS_OF_SHIFT,
                        (rs, rowNum) -> new GeoPoint(rs.getDouble("lat"), rs.getDouble("lng")),
                        vehicleId,
                        shiftId,
                        utc(shiftStartedAt),
                        utc(before))
                .stream()
                .findFirst();
    }

    /** Point enregistré avec son heure de mesure. Le point n'est jamais journalisé. */
    record MeasuredPoint(GeoPoint point, Instant recordedAt) {

        @Override
        public String toString() {
            return "MeasuredPoint[recordedAt=" + recordedAt + ", coordonnées masquées]";
        }
    }

    /**
     * Point du service donné qui suit {@code after} (heure de mesure), tel qu'enregistré ; vide s'il n'y en a pas.
     */
    Optional<MeasuredPoint> findPointAfter(UUID vehicleId, UUID shiftId, Instant shiftStartedAt, Instant after) {
        return jdbc.query(
                        NEXT_OF_SHIFT,
                        (rs, rowNum) -> new MeasuredPoint(
                                new GeoPoint(rs.getDouble("lat"), rs.getDouble("lng")),
                                rs.getObject("recorded_at", OffsetDateTime.class).toInstant()),
                        vehicleId,
                        shiftId,
                        utc(shiftStartedAt),
                        utc(after))
                .stream()
                .findFirst();
    }

    private static LatestPosition latestPosition(ResultSet rs) throws SQLException {
        return new LatestPosition(
                rs.getObject("vehicle_id", UUID.class),
                PositionSource.valueOf(rs.getString("source")),
                rs.getObject("recorded_at", OffsetDateTime.class).toInstant(),
                rs.getObject("received_at", OffsetDateTime.class).toInstant(),
                new GeoPoint(rs.getDouble("lat"), rs.getDouble("lng")),
                nullableDouble(rs, "speed_mps"),
                nullableDouble(rs, "heading_degrees"),
                nullableDouble(rs, "accuracy_meters"));
    }

    /**
     * Dernière heure de réception, par le serveur, d'une position du service donné (alerte « tablette silencieuse »,
     * L1-TRK-02 ; ADR 0015, point 6 : l'heure de réception fait foi pour ce délai). La borne sur l'heure de mesure (pas
     * avant l'ouverture du service, règle {@code OUTSIDE_SHIFT_PERIOD}) limite la lecture aux morceaux récents de
     * l'hypertable et à l'index partiel des positions en service.
     *
     * @return vide si aucune position de ce service n'a été reçue
     */
    Optional<Instant> lastReceivedOfShift(UUID vehicleId, UUID shiftId, Instant shiftStartedAt) {
        OffsetDateTime last = jdbc.queryForObject(
                "SELECT max(received_at) FROM vehicle_positions WHERE vehicle_id = ? AND shift_id = ? AND on_duty"
                        + " AND recorded_at >= ?",
                OffsetDateTime.class,
                vehicleId,
                shiftId,
                utc(shiftStartedAt));
        return Optional.ofNullable(last).map(OffsetDateTime::toInstant);
    }

    private static Double nullableDouble(ResultSet rs, String column) throws SQLException {
        double value = rs.getDouble(column);
        return rs.wasNull() ? null : value;
    }

    /**
     * Position à enregistrer, déjà contrôlée.
     *
     * @param shiftId service de rattachement, {@code null} pour une position hors service
     */
    record NewPosition(
            UUID vehicleId,
            PositionSource source,
            Instant recordedAt,
            Instant receivedAt,
            double lat,
            double lng,
            Double speedMetersPerSecond,
            Double headingDegrees,
            Double accuracyMeters,
            UUID shiftId) {

        NewPosition {
            Objects.requireNonNull(vehicleId, "vehicleId");
            Objects.requireNonNull(source, "source");
            Objects.requireNonNull(recordedAt, "recordedAt");
            Objects.requireNonNull(receivedAt, "receivedAt");
        }

        boolean onDuty() {
            return shiftId != null;
        }

        /** Ni coordonnée, ni vitesse, ni cap dans un journal. */
        @Override
        public String toString() {
            return "NewPosition[vehicleId=" + vehicleId + ", source=" + source + ", recordedAt=" + recordedAt
                    + ", shiftId=" + shiftId + ", coordonnées masquées]";
        }
    }

    /**
     * Enregistre les positions dans l'ordre, en ignorant celles déjà connues.
     *
     * @return nombre de positions réellement enregistrées ; les autres sont des doublons
     */
    int insertIgnoringDuplicates(List<NewPosition> positions) {
        return insertNew(positions).size();
    }

    /**
     * Enregistre les positions dans l'ordre, en ignorant celles déjà connues, et rend celles qui ont réellement été
     * insérées : un doublon (même véhicule, même source, même heure de mesure) n'en fait pas partie, ses coordonnées
     * n'étant pas enregistrées.
     */
    List<NewPosition> insertNew(List<NewPosition> positions) {
        if (positions.isEmpty()) {
            return List.of();
        }
        int[] counts = jdbc.batchUpdate(INSERT, new BatchPreparedStatementSetter() {
            @Override
            public void setValues(PreparedStatement ps, int i) throws SQLException {
                NewPosition position = positions.get(i);
                ps.setObject(1, position.vehicleId());
                ps.setString(2, position.source().name());
                ps.setObject(3, utc(position.recordedAt()));
                ps.setObject(4, utc(position.receivedAt()));
                ps.setDouble(5, position.lng());
                ps.setDouble(6, position.lat());
                setNullableDouble(ps, 7, position.speedMetersPerSecond());
                setNullableDouble(ps, 8, position.headingDegrees());
                setNullableDouble(ps, 9, position.accuracyMeters());
                ps.setBoolean(10, position.onDuty());
                if (position.shiftId() == null) {
                    ps.setNull(11, Types.OTHER);
                } else {
                    ps.setObject(11, position.shiftId());
                }
            }

            @Override
            public int getBatchSize() {
                return positions.size();
            }
        });
        List<NewPosition> inserted = new java.util.ArrayList<>();
        for (int i = 0; i < counts.length; i++) {
            if (counts[i] < 0) {
                // Nombre de lignes inconnu (lots réécrits par le pilote) : le dédoublonnage ne serait plus compté.
                throw new IllegalStateException("Nombre de positions enregistrées inconnu.");
            }
            if (counts[i] > 0) {
                inserted.add(positions.get(i));
            }
        }
        return List.copyOf(inserted);
    }

    private static void setNullableDouble(PreparedStatement ps, int index, Double value) throws SQLException {
        if (value == null) {
            ps.setNull(index, Types.DOUBLE);
        } else {
            ps.setDouble(index, value);
        }
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }
}
