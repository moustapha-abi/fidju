package sn.fidju.fleet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import sn.fidju.shared.BusinessZone;
import sn.fidju.shared.IdGenerator;

/**
 * Lecture groupée de la nature des plans ({@link MaintenancePlanService#planLabels}), pour
 * {@code Alert.maintenancePlanLabel} du module {@code tracking} (contrat 3.6.0, L1-FLT-02), sans base : une seule
 * lecture du dépôt, identifiants dédoublonnés, plan inconnu absent, aucune lecture pour une demande vide.
 */
class MaintenancePlanLabelsTests {

    private static final UUID VEHICLE_ID = UUID.fromString("0190d0a0-0000-7000-8000-000000000001");
    private static final Instant CREATED_AT = Instant.parse("2026-11-01T09:00:00Z");

    private final MaintenancePlanRepository plans = mock(MaintenancePlanRepository.class);
    private final MaintenancePlanService service = new MaintenancePlanService(
            plans,
            mock(VehicleRepository.class),
            mock(IdGenerator.class),
            Clock.fixed(CREATED_AT, ZoneOffset.UTC),
            new BusinessZone(ZoneId.of("Africa/Dakar")),
            mock(MaintenanceDueReevaluation.class));

    @Test
    @SuppressWarnings("unchecked")
    void theLabelsAreReadInOneCall() {
        MaintenancePlanEntity oil = plan("Vidange");
        MaintenancePlanEntity brakes = plan("Freins");
        UUID unknown = UUID.randomUUID();
        when(plans.findAllById(any(Iterable.class))).thenReturn(List.of(oil, brakes));

        assertThat(service.planLabels(List.of(oil.getId(), brakes.getId(), oil.getId(), unknown)))
                .containsOnly(
                        org.assertj.core.api.Assertions.entry(oil.getId(), "Vidange"),
                        org.assertj.core.api.Assertions.entry(brakes.getId(), "Freins"));
        verify(plans, times(1)).findAllById(Set.of(oil.getId(), brakes.getId(), unknown));
    }

    @Test
    @SuppressWarnings("unchecked")
    void anEmptyRequestReadsNothing() {
        assertThat(service.planLabels(List.of())).isEmpty();
        assertThat(service.planLabels(null)).isEmpty();
        verify(plans, never()).findAllById(any(Iterable.class));
    }

    private static MaintenancePlanEntity plan(String label) {
        return MaintenancePlanEntity.create(
                UUID.randomUUID(),
                new NewMaintenancePlan(VEHICLE_ID, label, 5_000L, null, null, null, 500L, null),
                CREATED_AT);
    }
}
