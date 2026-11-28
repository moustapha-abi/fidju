package sn.fidju.fleet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import sn.fidju.TestDatabase;
import sn.fidju.TestDatabaseConfiguration;

/**
 * Migration V25 (relevés de kilométrage) et contraintes de la base, éprouvées en SQL sous le rôle d'exécution
 * {@code fidju_app}, sans passer par le service : la base refuse seule une réécriture des relevés, une seconde
 * invalidation et un rattachement incohérent.
 */
@SpringBootTest
@Import(TestDatabaseConfiguration.class)
class OdometerReadingSchemaIntegrationTests {

    private static final UUID VEHICLE = UUID.fromString("0190d0a0-0000-7000-8000-0000000000b1");
    private static final UUID READING = UUID.fromString("0190d0a0-0000-7000-8000-0000000000b2");
    private static final UUID REPLACEMENT = UUID.fromString("0190d0a0-0000-7000-8000-0000000000b3");
    private static final UUID USER = UUID.fromString("0190d0a0-0000-7000-8000-0000000000b4");
    private static final String PERMISSION_DENIED = "permission denied";
    private static final String RECORDED_AT = "2026-11-01T08:00:00Z";

    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void aVehicle() {
        emptyTables();
        jdbc.update("INSERT INTO fidju.vehicles (id, plate_number, model, seat_capacity, odometer_km, status,"
                + " created_at) VALUES (?, 'DK-25', 'Bajaj', 3, 0, 'ACTIVE', now())", VEHICLE);
    }

    @AfterEach
    void emptyTables() {
        TestDatabase.owner().update("DELETE FROM fidju.cash_handover_validations");
        jdbc.update("DELETE FROM fidju.cash_handovers");
        jdbc.update("DELETE FROM fidju.shifts");
        jdbc.update("UPDATE fidju.maintenance_plans SET last_maintenance_record_id = NULL, completed_at = NULL");
        TestDatabase.owner().update("DELETE FROM fidju.odometer_readings");
        jdbc.update("DELETE FROM fidju.maintenance_records");
        jdbc.update("DELETE FROM fidju.maintenance_plans");
        jdbc.update("DELETE FROM fidju.tablets");
        jdbc.update("DELETE FROM fidju.vehicles");
    }

    @Test
    void theAppRoleCanOnlyAppendAndInvalidate() {
        assertThat(jdbc.queryForObject("SELECT current_user", String.class)).isEqualTo("fidju_app");
        for (String granted : new String[] {"SELECT", "INSERT"}) {
            assertThat(jdbc.queryForObject(
                            "SELECT has_table_privilege('fidju.odometer_readings', ?)", Boolean.class, granted))
                    .as(granted)
                    .isTrue();
        }
        for (String revoked : new String[] {"UPDATE", "DELETE", "TRUNCATE"}) {
            assertThat(jdbc.queryForObject(
                            "SELECT has_table_privilege('fidju.odometer_readings', ?)", Boolean.class, revoked))
                    .as(revoked)
                    .isFalse();
        }
        insertManual(READING, 1_000);
        assertThatThrownBy(() -> jdbc.update("UPDATE fidju.odometer_readings SET odometer_km = 10"))
                .isInstanceOf(DataAccessException.class)
                .rootCause()
                .hasMessageContaining(PERMISSION_DENIED);
        assertThatThrownBy(() -> jdbc.execute("TRUNCATE fidju.odometer_readings"))
                .isInstanceOf(DataAccessException.class)
                .rootCause()
                .hasMessageContaining(PERMISSION_DENIED);
        // Issue #216 : fidju_app ne supprime aucun relevé, ni par identifiant ni en bloc.
        assertThatThrownBy(() -> jdbc.update("DELETE FROM fidju.odometer_readings WHERE id = ?", READING))
                .isInstanceOf(DataAccessException.class)
                .rootCause()
                .hasMessageContaining(PERMISSION_DENIED);
        assertThatThrownBy(() -> jdbc.update("DELETE FROM fidju.odometer_readings"))
                .isInstanceOf(DataAccessException.class)
                .rootCause()
                .hasMessageContaining(PERMISSION_DENIED);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.odometer_readings WHERE id = ?", Long.class, READING))
                .isEqualTo(1L);
    }

    @Test
    void aReadingIsInvalidatedOnceAndNeverRevalidated() {
        insertManual(READING, 1_000);
        insertReplacement(REPLACEMENT, READING, 900);

        assertThat(invalidate(READING, REPLACEMENT)).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                        "SELECT status FROM fidju.odometer_readings WHERE id = ?", String.class, READING))
                .isEqualTo("INVALIDATED");
        assertThatThrownBy(() -> invalidate(READING, REPLACEMENT))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("une seule fois");
        assertThatThrownBy(() -> jdbc.update("UPDATE fidju.odometer_readings SET status = 'VALID',"
                        + " invalidation_reason = NULL, invalidated_by_user_id = NULL, invalidated_by_role = NULL,"
                        + " invalidated_at = NULL, replacement_reading_id = NULL WHERE id = ?", READING))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("une seule fois");
    }

    /** Sous le propriétaire de la table, qui a tous les droits, le déclencheur refuse encore une réécriture. */
    @Test
    void theGuardRefusesARewriteEvenForTheOwner() {
        JdbcTemplate migration = new JdbcTemplate(new DriverManagerDataSource(
                TestDatabase.container().getJdbcUrl(), TestDatabase.MIGRATION_USER, TestDatabase.MIGRATION_PASSWORD));
        insertManual(READING, 1_000);
        insertReplacement(REPLACEMENT, READING, 900);

        assertThatThrownBy(() -> migration.update("UPDATE fidju.odometer_readings SET status = 'INVALIDATED',"
                        + " invalidation_reason = 'x', invalidated_by_user_id = ?, invalidated_by_role = 'FLEET_MANAGER',"
                        + " invalidated_at = now(), replacement_reading_id = ?, odometer_km = 1 WHERE id = ?",
                        USER, REPLACEMENT, READING))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("ne se réécrit pas");
        assertThat(jdbc.queryForObject(
                        "SELECT odometer_km FROM fidju.odometer_readings WHERE id = ?", Long.class, READING))
                .isEqualTo(1_000L);
    }

    @Test
    void theOriginOfAReadingIsConsistent() {
        assertThatThrownBy(() -> jdbc.update("INSERT INTO fidju.odometer_readings (id, vehicle_id, odometer_km, source,"
                        + " status, shift_id, recorded_at, order_key, created_at) VALUES (?, ?, 1, 'MANUAL', 'VALID', ?,"
                        + " now(), ?, now())", READING, VEHICLE, UUID.randomUUID(), READING))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("odometer_readings_origin_ck");
        assertThatThrownBy(() -> jdbc.update("INSERT INTO fidju.odometer_readings (id, vehicle_id, odometer_km, source,"
                        + " status, recorded_at, order_key, created_at) VALUES (?, ?, 1, 'SHIFT_START', 'VALID', now(),"
                        + " ?, now())", READING, VEHICLE, READING))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("odometer_readings_origin_ck");
        assertThatThrownBy(() -> jdbc.update("INSERT INTO fidju.odometer_readings (id, vehicle_id, odometer_km, source,"
                        + " status, recorded_at, order_key, created_at) VALUES (?, ?, -1, 'MANUAL', 'VALID', now(), ?,"
                        + " now())", READING, VEHICLE, READING))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("odometer_readings_odometer_km_ck");
        // Invalidé sans motif ni remplacement.
        assertThatThrownBy(() -> jdbc.update("INSERT INTO fidju.odometer_readings (id, vehicle_id, odometer_km, source,"
                        + " status, recorded_at, order_key, created_at) VALUES (?, ?, 1, 'MANUAL', 'INVALIDATED', now(),"
                        + " ?, now())", READING, VEHICLE, READING))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("odometer_readings_invalidation_ck");
    }

    /**
     * Clé d'ordre : celle d'un relevé est son identifiant ; un remplacement reprend l'heure et la clé d'ordre du relevé
     * qu'il corrige (même place dans l'historique), et ne la change jamais.
     */
    @Test
    void aReplacementTakesThePlaceOfTheCorrectedReading() {
        insertManual(READING, 1_000);
        assertThatThrownBy(() -> jdbc.update("INSERT INTO fidju.odometer_readings (id, vehicle_id, odometer_km, source,"
                        + " status, recorded_at, order_key, created_at) VALUES (?, ?, 1, 'MANUAL', 'VALID', now(), ?,"
                        + " now())", REPLACEMENT, VEHICLE, READING))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("odometer_readings_order_key_ck");
        assertThatThrownBy(() -> insertCorrection(REPLACEMENT, READING, 900, RECORDED_AT, REPLACEMENT))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("odometer_readings_corrects_fk");
        assertThatThrownBy(() -> insertCorrection(REPLACEMENT, READING, 900, "2026-11-01T09:00:00Z", READING))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("odometer_readings_corrects_fk");

        insertReplacement(REPLACEMENT, READING, 900);
        JdbcTemplate migration = new JdbcTemplate(new DriverManagerDataSource(
                TestDatabase.container().getJdbcUrl(), TestDatabase.MIGRATION_USER, TestDatabase.MIGRATION_PASSWORD));
        invalidate(READING, REPLACEMENT);
        assertThatThrownBy(() -> migration.update(
                        "UPDATE fidju.odometer_readings SET order_key = ? WHERE id = ?", UUID.randomUUID(), REPLACEMENT))
                .isInstanceOf(DataAccessException.class);
    }

    @Test
    void aShiftHasAtMostOneStartAndOneEndReading() {
        UUID shift = UUID.randomUUID();
        String insert = "INSERT INTO fidju.odometer_readings (id, vehicle_id, odometer_km, source, status, shift_id,"
                + " recorded_at, order_key, created_at) VALUES (?, ?, 1, ?, 'VALID', ?, now(), ?, now())";
        UUID start = UUID.randomUUID();
        UUID end = UUID.randomUUID();
        UUID secondEnd = UUID.randomUUID();
        jdbc.update(insert, start, VEHICLE, "SHIFT_START", shift, start);
        jdbc.update(insert, end, VEHICLE, "SHIFT_END", shift, end);

        assertThatThrownBy(() -> jdbc.update(insert, secondEnd, VEHICLE, "SHIFT_END", shift, secondEnd))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("odometer_readings_shift_source_uk");
    }

    /** Le journal des relevés et de leurs corrections est conservé : un véhicule qui a des relevés ne se supprime pas. */
    @Test
    void aVehicleWithReadingsCannotBeDeleted() {
        insertManual(READING, 1_000);
        assertThatThrownBy(() -> jdbc.update("DELETE FROM fidju.vehicles WHERE id = ?", VEHICLE))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("odometer_readings_vehicle_fk");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.odometer_readings", Integer.class)).isEqualTo(1);
    }

    /** De même, un entretien dont le kilométrage est un relevé ne se supprime pas. */
    @Test
    void aMaintenanceRecordWithAReadingCannotBeDeleted() {
        UUID record = UUID.randomUUID();
        jdbc.update("INSERT INTO fidju.maintenance_records (id, vehicle_id, performed_at, odometer_km, description,"
                + " recorded_by_user_id, recorded_by_role, created_at) VALUES (?, ?, now(), 1000, 'Vidange', ?,"
                + " 'FLEET_MANAGER', now())", record, VEHICLE, USER);
        jdbc.update("INSERT INTO fidju.odometer_readings (id, vehicle_id, odometer_km, source, status,"
                + " maintenance_record_id, recorded_by_user_id, recorded_by_role, recorded_at, order_key, created_at)"
                + " VALUES (?, ?, 1000, 'MAINTENANCE', 'VALID', ?, ?, 'FLEET_MANAGER', now(), ?, now())",
                READING, VEHICLE, record, USER, READING);
        assertThatThrownBy(() -> jdbc.update("DELETE FROM fidju.maintenance_records WHERE id = ?", record))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("odometer_readings_maintenance_record_fk");
    }

    private void insertManual(UUID id, long km) {
        jdbc.update("INSERT INTO fidju.odometer_readings (id, vehicle_id, odometer_km, source, status,"
                + " recorded_by_user_id, recorded_by_role, recorded_at, order_key, created_at)"
                + " VALUES (?, ?, ?, 'MANUAL', 'VALID', ?, 'FLEET_MANAGER', ?::timestamptz, ?, now())",
                id, VEHICLE, km, USER, RECORDED_AT, id);
    }

    /** Remplacement du relevé {@code corrected} : à sa place (même heure, même clé d'ordre), comme le fait le service. */
    private void insertReplacement(UUID id, UUID corrected, long km) {
        insertCorrection(id, corrected, km, RECORDED_AT, corrected);
    }

    private void insertCorrection(UUID id, UUID corrected, long km, String recordedAt, UUID orderKey) {
        jdbc.update("INSERT INTO fidju.odometer_readings (id, vehicle_id, odometer_km, source, status,"
                + " corrects_reading_id, recorded_by_user_id, recorded_by_role, recorded_at, order_key, created_at)"
                + " VALUES (?, ?, ?, 'CORRECTION', 'VALID', ?, ?, 'FLEET_MANAGER', ?::timestamptz, ?, now())",
                id, VEHICLE, km, corrected, USER, recordedAt, orderKey);
    }

    private int invalidate(UUID id, UUID replacement) {
        return jdbc.update("UPDATE fidju.odometer_readings SET status = 'INVALIDATED', invalidation_reason = 'Erreur',"
                + " invalidated_by_user_id = ?, invalidated_by_role = 'FLEET_MANAGER', invalidated_at = now(),"
                + " replacement_reading_id = ? WHERE id = ?", USER, replacement, id);
    }
}
