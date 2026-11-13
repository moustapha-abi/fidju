package sn.fidju.tracking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import sn.fidju.TestDatabase;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.TestTablets;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;

/**
 * Sans taille maximale de lot configurée (aucune valeur par défaut hors du profil {@code dev}) : le cœur démarre, mais un
 * envoi de positions échoue en erreur serveur, sans rien écrire ni mémoriser ; aucune valeur n'est inventée.
 */
@SpringBootTest(properties = {
    "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER,
    "fidju.tracking.max-batch-size="
})
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class})
class PositionWithoutBatchSizeIntegrationTests {

    private static final UUID VEHICLE = UUID.fromString("0190d0a0-0000-7000-8000-000000000be1");
    private static final UUID TABLET = UUID.fromString("0190d0a0-0000-7000-8000-000000000bf1");

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @AfterEach
    void emptyTables() {
        jdbc.update("DELETE FROM fidju.vehicle_positions");
        jdbc.update("DELETE FROM fidju.tracking_idempotent_requests");
        // Les créneaux planifiés (V12) référencent les véhicules et les services : supprimés d'abord.
        jdbc.update("DELETE FROM fidju.planned_shift_changes");
        jdbc.update("DELETE FROM fidju.planned_shifts");
        TestDatabase.owner().update("DELETE FROM fidju.cash_handover_validations");
        jdbc.update("DELETE FROM fidju.cash_handovers");
        jdbc.update("DELETE FROM fidju.shifts");
        jdbc.update("DELETE FROM fidju.tablets WHERE id = ?", TABLET);
        TestDatabase.owner().update("DELETE FROM fidju.odometer_readings WHERE vehicle_id = ?", VEHICLE);
        jdbc.update("DELETE FROM fidju.vehicles WHERE id = ?", VEHICLE);
    }

    @Test
    void submittingPositionsFailsWithoutWritingAnything() {
        UUID driver = UUID.randomUUID();
        UUID shift = UUID.randomUUID();
        jdbc.update("INSERT INTO fidju.vehicles (id, plate_number, model, seat_capacity, odometer_km, status,"
                + " created_at) VALUES (?, 'ZG-TRK-9', 'Bajaj RE', 3, 0, 'ACTIVE', now())", VEHICLE);
        TestTablets.insert(jdbc, TABLET, VEHICLE);
        jdbc.update("INSERT INTO fidju.shifts (id, driver_id, vehicle_id, status, started_at, start_odometer_km)"
                + " VALUES (?, ?, ?, 'OPEN', now() - interval '1 hour', 0)", shift, driver, VEHICLE);
        Instant recordedAt = Instant.now().truncatedTo(ChronoUnit.MILLIS).minusSeconds(60);
        String body = "{\"shiftId\":\"" + shift + "\",\"points\":[{\"recordedAt\":\"" + recordedAt
                + "\",\"point\":{\"lat\":1,\"lng\":2},\"source\":\"TABLET\"}]}";

        assertThatThrownBy(() -> mvc.perform(post("/api/v1/tracking/positions")
                        .header(HttpHeaders.AUTHORIZATION,
                                TestTokens.driverOn(TABLET).subject(driver.toString()).bearer())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body)))
                .rootCause()
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("fidju.tracking.max-batch-size");

        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.vehicle_positions", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.tracking_idempotent_requests", Integer.class))
                .isZero();
    }
}
