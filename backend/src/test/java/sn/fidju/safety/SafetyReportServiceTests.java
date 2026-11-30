package sn.fidju.safety;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import sn.fidju.account.Role;
import sn.fidju.ride.RideQueries;
import sn.fidju.ride.RideQueries.RideParties;
import sn.fidju.ride.RideStatus;
import sn.fidju.shared.IdGenerator;

/**
 * {@code reportRideIssue} sans base (L1-SAF-02, partie 4) : course lue par l'API publique du module Courses, signalement
 * écrit par le dépôt (doublure de test). Identifiants fictifs.
 */
@ExtendWith(OutputCaptureExtension.class)
class SafetyReportServiceTests {

    private static final UUID RIDE = UUID.fromString("0190d0a0-0000-7000-8000-00000000d101");
    private static final UUID DRIVER = UUID.fromString("0190d0a0-0000-7000-8000-00000000d102");
    private static final UUID PASSENGER = UUID.fromString("0190d0a0-0000-7000-8000-00000000d103");
    private static final UUID VEHICLE = UUID.fromString("0190d0a0-0000-7000-8000-00000000d104");
    private static final UUID SHIFT = UUID.fromString("0190d0a0-0000-7000-8000-00000000d105");
    private static final UUID STRANGER = UUID.fromString("0190d0a0-0000-7000-8000-00000000d106");
    private static final Instant NOW = Instant.parse("2026-11-28T10:00:00.123456Z");
    private static final String DESCRIPTION = "texte-libre-fictif-du-signalement";

    private final RideQueries rides = mock(RideQueries.class);
    private final SafetyReportRepository repository = mock(SafetyReportRepository.class);
    private final SafetyReportService service =
            new SafetyReportService(rides, repository, new IdGenerator(), Clock.fixed(NOW, ZoneOffset.UTC));

    @ParameterizedTest
    @EnumSource(value = RideStatus.class, names = {"TERMINEE", "PAYEE", "ANNULEE"})
    void thePassengerReportsWithAServerTimestamp(RideStatus status) {
        ride(status, PASSENGER, DRIVER);

        ReportView report = service.report(passenger(), order());

        verify(repository)
                .insert(report.id(), RIDE, PASSENGER, "PASSENGER", DESCRIPTION, Instant.parse("2026-11-28T10:00:00.123Z"));
        assertThat(report.rideId()).isEqualTo(RIDE);
        assertThat(report.reporter().userId()).isEqualTo(PASSENGER);
        assertThat(report.reporter().role()).isEqualTo("PASSENGER");
        assertThat(report.reporter().displayName()).isNull();
        assertThat(report.description()).isEqualTo(DESCRIPTION);
        assertThat(report.createdAt()).isEqualTo(Instant.parse("2026-11-28T10:00:00.123Z"));
    }

    @ParameterizedTest
    @EnumSource(value = RideStatus.class, names = {"TERMINEE", "PAYEE", "ANNULEE"})
    void theAssignedDriverReportsThePassenger(RideStatus status) {
        ride(status, PASSENGER, DRIVER);

        ReportView report = service.report(driver(), order());

        verify(repository).insert(report.id(), RIDE, DRIVER, "DRIVER", DESCRIPTION, report.createdAt());
        assertThat(report.reporter().role()).isEqualTo("DRIVER");
    }

    @Test
    void theDriverReportsAClientWithoutAccount() {
        ride(RideStatus.TERMINEE, null, DRIVER);

        assertThat(service.report(driver(), order()).reporter().role()).isEqualTo("DRIVER");
    }

    @Test
    void severalReportsOfTheSameAuthorOnTheSameRideAreAllRecorded() {
        ride(RideStatus.TERMINEE, PASSENGER, DRIVER);

        ReportView first = service.report(passenger(), order());
        ReportView second = service.report(passenger(), order());

        assertThat(first.id()).isNotEqualTo(second.id());
    }

    @ParameterizedTest
    @EnumSource(
            value = RideStatus.class,
            names = {"DEMANDEE", "RECHERCHE", "DISPATCH_OPERATEUR", "ACCEPTEE", "SUR_PLACE", "EN_COURSE"})
    void aRideNotYetClosedIsRefusedWithRideNotFinished(RideStatus status) {
        ride(status, PASSENGER, DRIVER);

        for (SafetyCaller caller : new SafetyCaller[] {driver(), passenger()}) {
            assertNotReportable(caller);
        }
        verify(repository, never()).insert(any(), any(), any(), any(), any(), any());
    }

    @Test
    void aRideCancelledBeforeAssignmentIsRefused() {
        ride(RideStatus.ANNULEE, PASSENGER, null);

        assertNotReportable(passenger());
        verify(repository, never()).insert(any(), any(), any(), any(), any(), any());
    }

    @Test
    void anUnknownRideIsNotFound() {
        when(rides.findParties(RIDE)).thenReturn(Optional.empty());

        assertNotFound(passenger());
    }

    @Test
    void aStrangerAnotherDriverAndAnotherTabletAreNotFound() {
        ride(RideStatus.TERMINEE, PASSENGER, DRIVER);
        SafetyCaller[] strangers = {
            new SafetyCaller(STRANGER, Set.of(Role.PASSENGER), null),
            new SafetyCaller(STRANGER, Set.of(Role.DRIVER), VEHICLE),
            new SafetyCaller(DRIVER, Set.of(Role.DRIVER), UUID.randomUUID()),
            new SafetyCaller(DRIVER, Set.of(Role.DRIVER), null),
            new SafetyCaller(DRIVER, Set.of(Role.PASSENGER), null),
        };

        for (SafetyCaller caller : strangers) {
            assertNotFound(caller);
        }
        verify(repository, never()).insert(any(), any(), any(), any(), any(), any());
    }

    @Test
    void theNotFoundOutranksTheStatusCheck() {
        // Une personne étrangère à une course en cours ne doit pas apprendre son statut.
        ride(RideStatus.EN_COURSE, PASSENGER, DRIVER);

        assertNotFound(new SafetyCaller(STRANGER, Set.of(Role.PASSENGER), null));
    }

    @Test
    void theLogsAndExceptionsCarryNoDescription(CapturedOutput output) {
        ride(RideStatus.TERMINEE, PASSENGER, DRIVER);

        service.report(passenger(), order());

        assertThat(output.getAll()).doesNotContain(DESCRIPTION);
        ride(RideStatus.EN_COURSE, PASSENGER, DRIVER);
        assertThatThrownBy(() -> service.report(passenger(), order()))
                .isInstanceOfSatisfying(SafetyException.class, e -> assertThat(e.getMessage())
                        .doesNotContain(DESCRIPTION));
        assertThat(output.getAll()).doesNotContain(DESCRIPTION);
    }

    private void assertNotReportable(SafetyCaller caller) {
        assertThatThrownBy(() -> service.report(caller, order()))
                .isInstanceOfSatisfying(SafetyException.class, e -> {
                    assertThat(e.code()).isEqualTo(SafetyErrorCode.RIDE_NOT_FINISHED);
                    assertThat(e.code().httpStatus()).isEqualTo(409);
                });
    }

    private void assertNotFound(SafetyCaller caller) {
        assertThatThrownBy(() -> service.report(caller, order()))
                .as(caller.toString())
                .isInstanceOfSatisfying(SafetyException.class, e -> assertThat(e.code())
                        .isEqualTo(SafetyErrorCode.RESOURCE_NOT_FOUND));
    }

    private void ride(RideStatus status, UUID passengerId, UUID driverId) {
        when(rides.findParties(RIDE))
                .thenReturn(Optional.of(new RideParties(
                        RIDE, status, passengerId, driverId, driverId == null ? null : VEHICLE, SHIFT)));
    }

    private static SafetyCaller driver() {
        return new SafetyCaller(DRIVER, Set.of(Role.DRIVER), VEHICLE);
    }

    private static SafetyCaller passenger() {
        return new SafetyCaller(PASSENGER, Set.of(Role.PASSENGER), null);
    }

    private static SafetyReportOrder order() {
        return new SafetyReportOrder(RIDE, DESCRIPTION);
    }
}
