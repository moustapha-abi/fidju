package sn.fidju.driver;

import java.nio.ByteBuffer;
import java.util.Map;
import java.util.UUID;
import java.util.stream.LongStream;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Verrous du planning : un chauffeur ou un véhicule n'a jamais deux créneaux actifs qui se chevauchent, même entre
 * requêtes concurrentes.
 *
 * <p>Pourquoi des verrous et pas une contrainte d'exclusion : la contrainte ({@code EXCLUDE USING gist (driver_id WITH
 * =, tstzrange(starts_at, ends_at) WITH &&)}) demande l'extension {@code btree_gist}, absente de la base ; les
 * extensions sont créées par le superutilisateur à l'initialisation ({@code infra/postgres/initdb/100-fidju.sh}),
 * jamais par une migration. Le cœur prend donc, dans la transaction de l'écriture et avant la recherche des
 * chevauchements, un verrou consultatif de transaction ({@code pg_advisory_xact_lock}, bloquant) par chauffeur et par
 * véhicule concernés. Deux écritures sur le même chauffeur ou le même véhicule passent l'une après l'autre ; la seconde
 * voit le créneau validé par la première (lecture validée de PostgreSQL : chaque requête voit les validations
 * antérieures à son début). Les verrous sont libérés à la fin de la transaction.
 *
 * <p>Les clés sont prises dans l'ordre croissant, si bien que deux transactions ne s'attendent jamais l'une l'autre en
 * cercle. Elles sont tirées d'une empreinte SHA-256 préfixée ({@code driver-planning:}), distincte de celles de
 * {@link ShiftIdempotency}.
 */
@Component
class PlannedShiftLocks {

    private static final String LOCK = "SELECT pg_advisory_xact_lock(:lockKey)";

    private final NamedParameterJdbcTemplate jdbc;

    PlannedShiftLocks(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Verrouille le chauffeur et le véhicule jusqu'à la fin de la transaction en cours ; attend s'ils sont tenus. */
    void lock(UUID driverId, UUID vehicleId) {
        LongStream.of(driverKey(driverId), vehicleKey(vehicleId)).distinct().sorted().forEach(this::lockKey);
    }

    private void lockKey(long key) {
        jdbc.query(LOCK, Map.of("lockKey", key), (ResultSetExtractor<Void>) resultSet -> null);
    }

    static long driverKey(UUID driverId) {
        return key("driver-planning:driver:" + driverId);
    }

    static long vehicleKey(UUID vehicleId) {
        return key("driver-planning:vehicle:" + vehicleId);
    }

    private static long key(String text) {
        return ByteBuffer.wrap(ShiftIdempotency.sha256(text), 0, Long.BYTES).getLong();
    }
}
