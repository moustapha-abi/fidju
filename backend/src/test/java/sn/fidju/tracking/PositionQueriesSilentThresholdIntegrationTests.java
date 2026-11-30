package sn.fidju.tracking;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.TestTrackingSettings;
import sn.fidju.shared.GeoPoint;
import sn.fidju.tracking.PositionQueries.ShiftOnVehicle;
import sn.fidju.tracking.PositionQueries.VehiclePosition;

/**
 * Filtre d'ancienneté de {@link PositionQueries#findOnDutyWithin} sur la vraie base, avec le délai « tablette
 * silencieuse » saisi à 120 secondes dans les paramètres de suivi (décision du 21 novembre 2026, option B) : la dernière position du service ouvert
 * reçue il y a plus de 120 secondes écarte le véhicule ; plus récente, elle le retient ; l'heure comparée est celle de
 * la réception par le serveur, pas l'heure de mesure. Sans délai fixé, aucun filtre : voir
 * {@code PositionQueriesIntegrationTests} (contexte sans délai) et {@code PositionQueriesImplTests}.
 */
@SpringBootTest
@Import(TestDatabaseConfiguration.class)
class PositionQueriesSilentThresholdIntegrationTests {

    private static final GeoPoint CENTER = new GeoPoint(12.560000, -16.270000);

    @Autowired
    private PositionQueries queries;

    @Autowired
    private JdbcTemplate jdbc;

    private final Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
    private final Instant shiftStart = now.minusSeconds(7200);
    private final UUID recent = UUID.randomUUID();
    private final UUID stale = UUID.randomUUID();
    private final UUID staleMeasuredRecently = UUID.randomUUID();
    private final UUID recentMeasuredLongAgo = UUID.randomUUID();
    private final UUID staleAfterRecentOlder = UUID.randomUUID();
    private final List<UUID> vehicles =
            List.of(recent, stale, staleMeasuredRecently, recentMeasuredLongAgo, staleAfterRecentOlder);
    private final Map<UUID, UUID> shiftOf = new HashMap<>();

    @BeforeEach
    void data() {
        TestTrackingSettings.set(10, 120);
        int index = 0;
        for (UUID vehicle : vehicles) {
            index++;
            jdbc.update("INSERT INTO fidju.vehicles (id, plate_number, model, seat_capacity, odometer_km, status,"
                    + " created_at) VALUES (?, ?, 'Bajaj', 3, 0, 'ACTIVE', now())", vehicle, "ZG-ST-" + index);
            UUID shift = UUID.randomUUID();
            shiftOf.put(vehicle, shift);
            jdbc.update("INSERT INTO fidju.shifts (id, driver_id, vehicle_id, status, started_at, start_odometer_km)"
                    + " VALUES (?, ?, ?, 'OPEN', now(), 0)", shift, UUID.randomUUID(), vehicle);
        }
        // Reçue il y a 30 s : retenue.
        position(recent, now.minusSeconds(30), now.minusSeconds(30));
        // Reçue il y a 10 minutes : écartée.
        position(stale, now.minusSeconds(600), now.minusSeconds(600));
        // Mesurée à l'instant mais reçue il y a 10 minutes (heure d'appareil en avance) : la réception fait foi.
        position(staleMeasuredRecently, now, now.minusSeconds(600));
        // Mesurée il y a 10 minutes mais reçue il y a 30 s (envoi en retard après une coupure) : retenue.
        position(recentMeasuredLongAgo, now.minusSeconds(600), now.minusSeconds(30));
        // Une ancienne position reçue récemment, puis la dernière mesurée reçue il y a 10 minutes : la dernière seule
        // compte, elle est écartée.
        position(staleAfterRecentOlder, now.minusSeconds(900), now.minusSeconds(30));
        position(staleAfterRecentOlder, now.minusSeconds(600), now.minusSeconds(600));
    }

    @AfterEach
    void clean() {
        TestTrackingSettings.clear();
        for (UUID vehicle : vehicles) {
            jdbc.update("DELETE FROM fidju.vehicle_positions WHERE vehicle_id = ?", vehicle);
            jdbc.update("DELETE FROM fidju.shifts WHERE id = ?", shiftOf.get(vehicle));
            jdbc.update("DELETE FROM fidju.vehicles WHERE id = ?", vehicle);
        }
    }

    private void position(UUID vehicle, Instant recordedAt, Instant receivedAt) {
        jdbc.update(
                "INSERT INTO fidju.vehicle_positions (vehicle_id, source, recorded_at, received_at, point, on_duty,"
                        + " shift_id) VALUES (?, 'TABLET', ?, ?, ST_SetSRID(ST_MakePoint(-16.27, 12.561), 4326)"
                        + "::geography, true, ?)",
                vehicle,
                Timestamp.from(recordedAt),
                Timestamp.from(receivedAt),
                shiftOf.get(vehicle));
    }

    @Test
    void aCandidateWhoseLatestPositionWasReceivedBeforeTheThresholdIsDroppedAndARecentOneKept() {
        List<ShiftOnVehicle> shifts = vehicles.stream()
                .map(vehicle -> new ShiftOnVehicle(vehicle, shiftOf.get(vehicle), shiftStart))
                .toList();

        List<VehiclePosition> found = queries.findOnDutyWithin(shifts, CENTER, 1500);

        assertThat(found)
                .extracting(VehiclePosition::vehicleId)
                .containsExactlyInAnyOrder(recent, recentMeasuredLongAgo);
    }
}
