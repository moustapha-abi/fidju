package sn.fidju.tracking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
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
import sn.fidju.shared.GeoPoint;
import sn.fidju.tracking.PositionQueries.ShiftOnVehicle;
import sn.fidju.tracking.PositionQueries.VehiclePosition;

/**
 * {@link PositionQueries#findOnDutyWithin} sur la vraie base (PostGIS) : rayon, dernière position en service
 * seulement, positions hors service jamais rendues, et position du service ouvert seulement (jamais celle d'un service
 * précédent du même véhicule, ADR 0047, décision 2 ; pas avant l'ouverture du service). Coordonnées de test fictives
 * autour d'un centre arbitraire ; un centième de degré de latitude vaut environ 1 110 m.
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
    private final Instant shiftStart = now.minusSeconds(3600);
    private final UUID near = UUID.randomUUID();
    private final UUID far = UUID.randomUUID();
    private final UUID movedAway = UUID.randomUUID();
    private final UUID offDuty = UUID.randomUUID();
    private final UUID silent = UUID.randomUUID();
    private final UUID reassigned = UUID.randomUUID();
    private final UUID beforeStart = UUID.randomUUID();
    private final UUID formerVehicle = UUID.randomUUID();
    private final List<UUID> vehicles =
            List.of(near, far, movedAway, offDuty, silent, reassigned, beforeStart, formerVehicle);
    /** Service ouvert de chaque véhicule. */
    private final Map<UUID, UUID> shiftOf = new HashMap<>();
    /** Ancien service, rattaché à un autre véhicule dans le test : seule sa clé étrangère compte. */
    private UUID oldShift;

    @BeforeEach
    void vehiclesAndPositions() {
        int index = 0;
        for (UUID vehicle : vehicles) {
            index++;
            jdbc.update("INSERT INTO fidju.vehicles (id, plate_number, model, seat_capacity, odometer_km, status,"
                    + " created_at) VALUES (?, ?, 'Bajaj', 3, 0, 'ACTIVE', now())", vehicle, "ZG-PQ-" + index);
            UUID shift = UUID.randomUUID();
            shiftOf.put(vehicle, shift);
            jdbc.update("INSERT INTO fidju.shifts (id, driver_id, vehicle_id, status, started_at, start_odometer_km)"
                    + " VALUES (?, ?, ?, 'OPEN', now(), 0)", shift, UUID.randomUUID(), vehicle);
        }
        oldShift = shiftOf.get(formerVehicle);
        // Dans le rayon (environ 555 m).
        position(near, shiftOf.get(near), now, 12.565000, -16.270000, true);
        // Hors du rayon (environ 2,2 km).
        position(far, shiftOf.get(far), now, 12.580000, -16.270000, true);
        // Une ancienne position dans le rayon, puis une plus récente hors du rayon : la dernière seule compte.
        position(movedAway, shiftOf.get(movedAway), now.minusSeconds(60), 12.561000, -16.270000, true);
        position(movedAway, shiftOf.get(movedAway), now, 12.590000, -16.270000, true);
        // Position hors service dans le rayon : jamais rendue (ADR 0011).
        position(offDuty, null, now, 12.561000, -16.270000, false);
        // Dernière position en service dans le rayon, mais rattachée à un service précédent du véhicule (un autre
        // chauffeur) ; le service ouvert n'a encore aucune position : le véhicule est absent (ADR 0047, décision 2).
        position(reassigned, oldShift, now, 12.561000, -16.270000, true);
        // Position du bon service, mais mesurée avant son ouverture : écartée.
        position(beforeStart, shiftOf.get(beforeStart), now.minusSeconds(7200), 12.561000, -16.270000, true);
        // « silent » n'a aucune position.
    }

    @AfterEach
    void clean() {
        for (UUID vehicle : vehicles) {
            jdbc.update("DELETE FROM fidju.vehicle_positions WHERE vehicle_id = ?", vehicle);
        }
        for (UUID vehicle : vehicles) {
            jdbc.update("DELETE FROM fidju.shifts WHERE id = ?", shiftOf.get(vehicle));
        }
        for (UUID vehicle : vehicles) {
            jdbc.update("DELETE FROM fidju.vehicles WHERE id = ?", vehicle);
        }
    }

    private void position(UUID vehicle, UUID shift, Instant recordedAt, double lat, double lng, boolean onDuty) {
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
                shift);
    }

    /** Les services ouverts de tous les véhicules du test, chacun ouvert une heure avant « now ». */
    private List<ShiftOnVehicle> openShifts() {
        List<ShiftOnVehicle> shifts = new ArrayList<>();
        for (UUID vehicle : vehicles) {
            shifts.add(new ShiftOnVehicle(vehicle, shiftOf.get(vehicle), shiftStart));
        }
        return shifts;
    }

    @Test
    void onlyVehiclesWhoseLatestInServicePositionIsInTheRadiusAreReturned() {
        List<VehiclePosition> found = queries.findOnDutyWithin(openShifts(), CENTER, 1500);

        assertThat(found).extracting(VehiclePosition::vehicleId).containsExactly(near);
        assertThat(found.get(0).recordedAt()).isEqualTo(now);
        assertThat(found.get(0).point().lat()).isBetween(12.5649, 12.5651);
    }

    /**
     * Dernière position en service dans le rayon appartenant à un service précédent du véhicule, service ouvert sans
     * position : le véhicule est absent. Même à l'ouverture du service, ni la position d'un autre service ni une mesure
     * d'avant l'ouverture ne comptent.
     */
    @Test
    void aPositionOfAnEarlierShiftOrBeforeTheShiftOpenedIsNeverUsed() {
        List<ShiftOnVehicle> asked = List.of(
                new ShiftOnVehicle(reassigned, shiftOf.get(reassigned), shiftStart),
                new ShiftOnVehicle(beforeStart, shiftOf.get(beforeStart), shiftStart));

        assertThat(queries.findOnDutyWithin(asked, CENTER, 1500)).isEmpty();
        // Sanity : la position du service précédent est bien dans le rayon, sous son propre service.
        assertThat(queries.findOnDutyWithin(
                        List.of(new ShiftOnVehicle(reassigned, oldShift, shiftStart)), CENTER, 1500))
                .extracting(VehiclePosition::vehicleId)
                .containsExactly(reassigned);
    }

    @Test
    void aLargerRadiusReachesTheFartherVehicleButNeverTheOneWhoseLatestPositionIsOutside() {
        List<VehiclePosition> found = queries.findOnDutyWithin(openShifts(), CENTER, 3000);

        assertThat(found).extracting(VehiclePosition::vehicleId).containsExactlyInAnyOrder(near, far);
    }

    @Test
    void aSmallRadiusExcludesEveryone() {
        assertThat(queries.findOnDutyWithin(openShifts(), CENTER, 100)).isEmpty();
    }

    @Test
    void onlyTheRequestedShiftsAreConsidered() {
        assertThat(queries.findOnDutyWithin(
                        List.of(new ShiftOnVehicle(far, shiftOf.get(far), shiftStart)), CENTER, 1500))
                .isEmpty();
        assertThat(queries.findOnDutyWithin(List.of(), CENTER, 1500)).isEmpty();
    }

    @Test
    void anInvalidRadiusIsRefused() {
        assertThatThrownBy(() -> queries.findOnDutyWithin(openShifts(), CENTER, 0))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
