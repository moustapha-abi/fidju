package sn.fidju;

import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.jdbc.core.JdbcTemplate;
import sn.fidju.account.security.TestTokens;

/**
 * Fiches de tablettes pour les tests des routes {@code DRIVER} et {@code TABLET} (ADR 0040) : un jeton de ces rôles
 * n'est admis que s'il est émis par le client d'une tablette dont la fiche existe et n'est pas révoquée. Insertion
 * directe en SQL, sous le rôle d'exécution, comme les véhicules des tests.
 */
public final class TestTablets {

    /** Heure d'association par défaut, bien avant les points et services des tests. */
    public static final Instant ASSOCIATED_AT = Instant.parse("2020-01-01T00:00:00Z");

    private TestTablets() {}

    /** Tablette associée au véhicule depuis {@link #ASSOCIATED_AT}. */
    public static UUID insert(JdbcTemplate jdbc, UUID tabletId, UUID vehicleId) {
        return insert(jdbc, tabletId, vehicleId, ASSOCIATED_AT);
    }

    /** Tablette associée au véhicule depuis {@code associatedAt}, ou libre si {@code vehicleId} est {@code null}. */
    public static UUID insert(JdbcTemplate jdbc, UUID tabletId, UUID vehicleId, Instant associatedAt) {
        jdbc.update(
                "INSERT INTO fidju.tablets (id, imei, model, sim_number, vehicle_id, associated_at, created_at)"
                        + " VALUES (?, ?, 'Tablette de test', '770000000', ?, ?, now())",
                tabletId,
                randomImei(),
                vehicleId,
                vehicleId == null ? null : java.sql.Timestamp.from(associatedAt));
        return tabletId;
    }

    /** Pose, si elle manque, la fiche libre de {@link TestTokens#ROLE_TABLET} (tests des rôles des routes). */
    public static void ensureRoleTablet(JdbcTemplate jdbc) {
        jdbc.update(
                "INSERT INTO fidju.tablets (id, imei, model, sim_number, created_at)"
                        + " VALUES (?, ?, 'Tablette de test', '770000000', now()) ON CONFLICT (id) DO NOTHING",
                TestTokens.ROLE_TABLET,
                randomImei());
    }

    /** Tablette libre, sans véhicule. */
    public static UUID insertFree(JdbcTemplate jdbc) {
        return insert(jdbc, UUID.randomUUID(), null, ASSOCIATED_AT);
    }

    /** Marque la tablette révoquée (colonne {@code revoked_at}, V19), comme le fera {@code revokeTablet}. */
    public static void revoke(JdbcTemplate jdbc, UUID tabletId) {
        jdbc.update("UPDATE fidju.tablets SET revoked_at = now() WHERE id = ?", tabletId);
    }

    private static String randomImei() {
        return String.valueOf(ThreadLocalRandom.current().nextLong(100_000_000_000_000L, 1_000_000_000_000_000L));
    }
}
