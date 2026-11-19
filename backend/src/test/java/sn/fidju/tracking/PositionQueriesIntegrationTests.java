package sn.fidju.tracking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.shared.GeoPoint;
import sn.fidju.tracking.PositionQueries.VehiclePosition;

/**
 * {@link PositionQueries#findOnDutyWithin} sur la vraie base (PostGIS) : rayon, dernière position en service
 * seulement, positions hors service jamais rendues. Coordonnées de test fictives autour d'un centre arbitraire ; un
 * centième de degré de latitude vaut environ 1 110 m.
 */
@SpringBootTest
@Import(TestDatabaseConfiguration.class)
class PositionQueriesIntegrationTests {

    private static final GeoPoint CENTER = new GeoPoint(12.560000, -16.270000);

    @Autowired
    private PositionQueries queries;

    @Autowired
    private JdbcTemplate jdbc;

    private final Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
    private final UUID near = UUID.randomUUID();
    private final UUID far = UUID.randomUUID();
    private final UUID movedAway = UUID.randomUUID();
    private final UUID offDuty = UUID.randomUUID();
    private final UUID silent = UUID.randomUUID();
    private final List<UUID> vehicles = List.of(near, far, movedAway, offDuty, silent);
    /** Service ouvert auquel se rattachent toutes les positions en service du test (seule la clé étrangère compte). */
    private final UUID shift = UUID.randomUUID();

    @BeforeEach
    void vehiclesAndPositions() {
        int index = 0;
        for (UUID vehicle : vehicles) {
            index++;
            jdbc.update("INSERT INTO fidju.vehicles (id, plate_number, model, seat_capacity, odometer_km, status,"
                    + " created_at) VALUES (?, ?, 'Bajaj', 3, 0, 'ACTIVE', now())", vehicle, "ZG-PQ-" + index);
        }
        jdbc.update("INSERT INTO fidju.shifts (id, driver_id, vehicle_id, status, started_at, start_odometer_km)"
                + " VALUES (?, ?, ?, 'OPEN', now(), 0)", shift, UUID.randomUUID(), near);
        // Dans le rayon (environ 555 m).
        position(near, now, 12.565000, -16.270000, true);
        // Hors du rayon (environ 2,2 km).
        position(far, now, 12.580000, -16.270000, true);
        // Une ancienne position dans le rayon, puis une plus récente hors du rayon : la dernière seule compte.
        position(movedAway, now.minusSeconds(60), 12.561000, -16.270000, true);
        position(movedAway, now, 12.590000, -16.270000, true);
        // Position hors service dans le rayon : jamais rendue (ADR 0011).
        position(offDuty, now, 12.561000, -16.270000, false);
        // « silent » n'a aucune position.
    }

    @AfterEach
    void clean() {
        for (UUID vehicle : vehicles) {
            jdbc.update("DELETE FROM fidju.vehicle_positions WHERE vehicle_id = ?", vehicle);
        }
        jdbc.update("DELETE FROM fidju.shifts WHERE id = ?", shift);
        for (UUID vehicle : vehicles) {
            jdbc.update("DELETE FROM fidju.vehicles WHERE id = ?", vehicle);
        }
    }

    private void position(UUID vehicle, Instant recordedAt, double lat, double lng, boolean onDuty) {
        jdbc.update(
                "INSERT INTO fidju.vehicle_positions (vehicle_id, source, recorded_at, received_at, point, on_duty,"
                        + " shift_id) VALUES (?, 'TABLET', ?, ?, ST_SetSRID(ST_MakePoint(?, ?), 4326)::geography,"
                        + " ?, ?)",
                vehicle,
                Timestamp.from(recordedAt),
                Timestamp.from(recordedAt),
                lng,
                lat,
                onDuty,
                onDuty ? shift : null);
    }

    @Test
    void onlyVehiclesWhoseLatestInServicePositionIsInTheRadiusAreReturned() {
        List<VehiclePosition> found = queries.findOnDutyWithin(vehicles, CENTER, 1500);

        assertThat(found).extracting(VehiclePosition::vehicleId).containsExactly(near);
        assertThat(found.get(0).recordedAt()).isEqualTo(now);
        assertThat(found.get(0).point().lat()).isBetween(12.5649, 12.5651);
    }

    @Test
    void aLargerRadiusReachesTheFartherVehicleButNeverTheOneWhoseLatestPositionIsOutside() {
        List<VehiclePosition> found = queries.findOnDutyWithin(vehicles, CENTER, 3000);

        assertThat(found).extracting(VehiclePosition::vehicleId).containsExactlyInAnyOrder(near, far);
    }

    @Test
    void aSmallRadiusExcludesEveryone() {
        assertThat(queries.findOnDutyWithin(vehicles, CENTER, 100)).isEmpty();
    }

    @Test
    void onlyTheRequestedVehiclesAreConsidered() {
        assertThat(queries.findOnDutyWithin(List.of(far), CENTER, 1500)).isEmpty();
        assertThat(queries.findOnDutyWithin(List.of(), CENTER, 1500)).isEmpty();
    }

    @Test
    void anInvalidRadiusIsRefused() {
        assertThatThrownBy(() -> queries.findOnDutyWithin(vehicles, CENTER, 0))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
