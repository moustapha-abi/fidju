package sn.fidju.tracking;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;
import sn.fidju.tracking.AlertRepository.StoredAlert;

/**
 * Vue d'une alerte construite dans une transaction d'écriture (L1-DRV-01), avec les transactions réelles du cœur sur
 * PostgreSQL (Testcontainers) : un véhicule introuvable ne doit pas faire annuler l'écriture de l'alerte.
 *
 * <p>La clé étrangère {@code alerts_vehicle_fk} empêche d'enregistrer une alerte vers un véhicule inexistant :
 * l'alerte est donc construite en mémoire, et une autre écriture de la même transaction témoigne de la validation.
 */
@SpringBootTest(properties = "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER)
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class})
class AlertViewsTransactionIntegrationTests {

    private static final UUID VEHICLE = UUID.fromString("0190d0a0-0000-7000-8000-00000000e796");
    private static final UUID UNKNOWN_VEHICLE = UUID.fromString("0190d0a0-0000-7000-8000-00000000f796");

    @Autowired
    private AlertViews views;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    @AfterEach
    void deleteTheVehicle() {
        jdbc.update("DELETE FROM fidju.vehicles WHERE id = ?", VEHICLE);
    }

    @Test
    void anUnknownVehicleDoesNotRollBackTheWritingTransaction() {
        Alert alert = new TransactionTemplate(transactionManager).execute(status -> {
            insertVehicle();
            return views.view(alertOn(UNKNOWN_VEHICLE));
        });

        assertThat(alert.vehicle()).isNull();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.vehicles WHERE id = ?", Integer.class, VEHICLE))
                .as("écriture de la transaction validée")
                .isEqualTo(1);
    }

    @Test
    void aKnownVehicleIsRendered() {
        Alert alert = new TransactionTemplate(transactionManager).execute(status -> {
            insertVehicle();
            return views.view(alertOn(VEHICLE));
        });

        assertThat(alert.vehicle())
                .isEqualTo(new VehicleLiveStatus.VehicleView(VEHICLE, "ZG-TX-796", "T96"));
    }

    private void insertVehicle() {
        jdbc.update("INSERT INTO fidju.vehicles (id, plate_number, fleet_number, model, seat_capacity, odometer_km,"
                + " status, created_at) VALUES (?, 'ZG-TX-796', 'T96', 'Bajaj RE', 3, 1000, 'ACTIVE', now())", VEHICLE);
    }

    private static StoredAlert alertOn(UUID vehicleId) {
        return new StoredAlert(UUID.randomUUID(), AlertType.TABLET_SILENT, AlertStatus.OPEN, vehicleId, null, null,
                null, null, null, Instant.parse("2026-12-27T08:00:00Z"), null, null, null, null, null, null);
    }
}
