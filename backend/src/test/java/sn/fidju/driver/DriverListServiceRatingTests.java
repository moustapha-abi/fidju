package sn.fidju.driver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import sn.fidju.account.DirectoryUser;
import sn.fidju.account.Role;
import sn.fidju.account.UserDirectory;
import sn.fidju.driver.DriverListViews.Driver;
import sn.fidju.driver.DriverListViews.DriverPage;
import sn.fidju.driver.DriverListViews.RatedDriver;
import sn.fidju.fleet.FleetService;
import sn.fidju.shared.Language;
import sn.fidju.shared.PhoneNumber;

/**
 * Note moyenne dans {@code listDrivers} (ADR 0033, L1-SAF-02) sans base : calculée et écrite seulement quand l'appelant
 * est {@code FLEET_MANAGER} ou {@code ADMIN} ({@code withRating}) ; pour {@code OPERATOR} et {@code SUPPORT}, le calcul
 * n'est jamais appelé, donc aucune note n'est lue. L'heure de lecture est celle de l'horloge du cœur, la même pour toute
 * la page.
 */
class DriverListServiceRatingTests {

    private static final Instant NOW = Instant.parse("2026-11-26T10:00:00Z");
    private static final UUID RATED = UUID.fromString("0190d0a0-0000-7000-8000-000000000d01");
    private static final UUID NEW_DRIVER = UUID.fromString("0190d0a0-0000-7000-8000-000000000d02");

    private final UserDirectory directory = mock(UserDirectory.class);
    private final ShiftRepository shifts = mock(ShiftRepository.class);
    private final FleetService fleet = mock(FleetService.class);
    @SuppressWarnings("unchecked")
    private final ObjectProvider<DriverRideActivity> activities = mock(ObjectProvider.class);
    private final DriverRatings ratings = mock(DriverRatings.class);
    private final DriverListService service = new DriverListService(
            directory, shifts, fleet, activities, ratings, Clock.fixed(NOW, ZoneOffset.UTC));

    private void twoDrivers() {
        when(directory.findDriversByName(any(), any(), org.mockito.ArgumentMatchers.anyInt()))
                .thenReturn(List.of(driver(RATED, "+221700000101"), driver(NEW_DRIVER, "+221700000102")));
        when(ratings.averageAt(RATED, NOW)).thenReturn(Optional.of(new BigDecimal("4.4")));
        when(ratings.averageAt(NEW_DRIVER, NOW)).thenReturn(Optional.empty());
    }

    @Test
    void fleetManagerAndAdminReceiveTheRatingOrNullBelowTheThreshold() {
        twoDrivers();

        DriverPage page = service.list(null, null, null, true);

        assertThat(page.items()).hasSize(2).allSatisfy(item -> assertThat(item).isInstanceOf(RatedDriver.class));
        assertThat(((RatedDriver) page.items().get(0)).averageRating()).isEqualTo(new BigDecimal("4.4"));
        assertThat(((RatedDriver) page.items().get(1)).averageRating()).isNull();
        verify(ratings, times(1)).averageAt(eq(RATED), eq(NOW));
        verify(ratings, times(1)).averageAt(eq(NEW_DRIVER), eq(NOW));
    }

    @Test
    void operatorAndSupportReceiveNoRatingAndTheRatingIsNeverCalculated() {
        twoDrivers();

        DriverPage page = service.list(null, null, null, false);

        assertThat(page.items()).hasSize(2).allSatisfy(item -> assertThat(item).isInstanceOf(Driver.class));
        verifyNoInteractions(ratings);
    }

    private static DirectoryUser driver(UUID id, String phone) {
        return new DirectoryUser(
                id, PhoneNumber.of(phone), "Prénom", "Nom", Language.FR, Set.of(Role.DRIVER), true, "MAT-" + id);
    }
}
