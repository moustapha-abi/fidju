package sn.fidju.safety;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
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
 * {@code rateRide} sans base (L1-SAF-02, partie 1) : course lue par l'API publique du module Courses, note écrite par le
 * dépôt (doublures de test). Notation par le passager et par le chauffeur après {@code TERMINEE} et {@code PAYEE},
 * {@code 409 RIDE_NOT_FINISHED} avant, {@code 409 RATING_ALREADY_SUBMITTED}, {@code 404} pour les autres personnes,
 * heure du serveur, journaux sans note ni commentaire. Identifiants fictifs.
 */
@ExtendWith(OutputCaptureExtension.class)
class SafetyRatingServiceTests {

    private static final UUID RIDE = UUID.fromString("0190d0a0-0000-7000-8000-00000000c001");
    private static final UUID DRIVER = UUID.fromString("0190d0a0-0000-7000-8000-00000000c002");
    private static final UUID PASSENGER = UUID.fromString("0190d0a0-0000-7000-8000-00000000c003");
    private static final UUID VEHICLE = UUID.fromString("0190d0a0-0000-7000-8000-00000000c004");
    private static final UUID SHIFT = UUID.fromString("0190d0a0-0000-7000-8000-00000000c005");
    private static final UUID STRANGER = UUID.fromString("0190d0a0-0000-7000-8000-00000000c006");
    private static final Instant NOW = Instant.parse("2026-11-26T10:00:00.123456Z");

    private final RideQueries rides = mock(RideQueries.class);
    private final SafetyRatingRepository repository = mock(SafetyRatingRepository.class);
    private final SafetyRatingService service = new SafetyRatingService(
            rides, repository, new IdGenerator(), Clock.fixed(NOW, ZoneOffset.UTC));

    // ---------------------------------------------------------------- notation

    @ParameterizedTest
    @EnumSource(value = RideStatus.class, names = {"TERMINEE", "PAYEE"})
    void thePassengerRatesTheAssignedDriver(RideStatus status) {
        ride(status, PASSENGER);
        accept();

        RatingView rating = service.rate(passenger(), order(4, "Course agréable"));

        verify(repository)
                .insert(
                        eq(rating.id()),
                        eq(RIDE),
                        eq(PASSENGER),
                        eq("PASSENGER"),
                        eq(DRIVER),
                        eq(4),
                        eq("Course agréable"),
                        eq(Instant.parse("2026-11-26T10:00:00.123Z")));
        assertThat(rating.rideId()).isEqualTo(RIDE);
        assertThat(rating.rater().userId()).isEqualTo(PASSENGER);
        assertThat(rating.rater().role()).isEqualTo("PASSENGER");
        assertThat(rating.targetUserId()).isEqualTo(DRIVER);
        assertThat(rating.score()).isEqualTo(4);
        assertThat(rating.comment()).isEqualTo("Course agréable");
        // Heure du serveur, tronquée à la milliseconde.
        assertThat(rating.createdAt()).isEqualTo(Instant.parse("2026-11-26T10:00:00.123Z"));
    }

    @ParameterizedTest
    @EnumSource(value = RideStatus.class, names = {"TERMINEE", "PAYEE"})
    void theAssignedDriverRatesThePassengerWithoutLearningTheirAccountIdentifier(RideStatus status) {
        ride(status, PASSENGER);
        accept();

        RatingView rating = service.rate(driver(), order(5, null));

        // La base garde la personne notée ; la réponse au chauffeur ne porte jamais l'identifiant du compte (ADR 0069).
        verify(repository).insert(any(), eq(RIDE), eq(DRIVER), eq("DRIVER"), eq(PASSENGER), eq(5), isNull(), any());
        assertThat(rating.rater().userId()).isEqualTo(DRIVER);
        assertThat(rating.rater().role()).isEqualTo("DRIVER");
        assertThat(rating.targetUserId()).isNull();
        assertThat(rating.comment()).isNull();
    }

    @ParameterizedTest
    @EnumSource(value = Role.class, names = {"OPERATOR", "FLEET_MANAGER", "SUPPORT", "ADMIN"})
    void aDriverCumulatingABackOfficeRoleStillNeverLearnsThePassengerAccount(Role backOffice) {
        ride(RideStatus.TERMINEE, PASSENGER);
        accept();

        SafetyCaller cumulated = new SafetyCaller(DRIVER, Set.of(Role.DRIVER, backOffice), VEHICLE);

        RatingView rating = service.rate(cumulated, order(5, null));

        verify(repository).insert(any(), eq(RIDE), eq(DRIVER), eq("DRIVER"), eq(PASSENGER), eq(5), isNull(), any());
        assertThat(rating.targetUserId()).isNull();
    }

    @Test
    void theDriverRatesAClientWithoutAccount() {
        ride(RideStatus.TERMINEE, null);
        accept();

        RatingView rating = service.rate(driver(), order(3, null));

        verify(repository).insert(any(), eq(RIDE), eq(DRIVER), eq("DRIVER"), isNull(), eq(3), isNull(), any());
        assertThat(rating.targetUserId()).isNull();
    }

    // ---------------------------------------------------------------- refus

    @ParameterizedTest
    @EnumSource(
            value = RideStatus.class,
            names = {"DEMANDEE", "RECHERCHE", "DISPATCH_OPERATEUR", "ACCEPTEE", "SUR_PLACE", "EN_COURSE", "ANNULEE"})
    void aRideThatIsNotFinishedIsRefusedWithRideNotFinished(RideStatus status) {
        ride(status, PASSENGER);

        for (SafetyCaller caller : new SafetyCaller[] {driver(), passenger()}) {
            assertThatThrownBy(() -> service.rate(caller, order(5, null)))
                    .isInstanceOfSatisfying(SafetyException.class, e -> assertThat(e.code())
                            .isEqualTo(SafetyErrorCode.RIDE_NOT_FINISHED));
        }
        verify(repository, never()).insert(any(), any(), any(), any(), any(), anyInt(), any(), any());
    }

    @Test
    void aSecondRatingBySameAuthorIsRefusedWithRatingAlreadySubmitted() {
        ride(RideStatus.TERMINEE, PASSENGER);
        when(repository.insert(any(), any(), any(), any(), any(), anyInt(), any(), any())).thenReturn(false);

        assertThatThrownBy(() -> service.rate(passenger(), order(5, null)))
                .isInstanceOfSatisfying(SafetyException.class, e -> {
                    assertThat(e.code()).isEqualTo(SafetyErrorCode.RATING_ALREADY_SUBMITTED);
                    assertThat(e.code().httpStatus()).isEqualTo(409);
                });
    }

    @Test
    void anUnknownRideIsNotFound() {
        when(rides.findParties(RIDE)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.rate(passenger(), order(5, null)))
                .isInstanceOfSatisfying(SafetyException.class, e -> assertThat(e.code())
                        .isEqualTo(SafetyErrorCode.RESOURCE_NOT_FOUND));
    }

    @Test
    void aStrangerAnotherDriverAndAnotherTabletAreNotFound() {
        ride(RideStatus.TERMINEE, PASSENGER);
        SafetyCaller[] strangers = {
            new SafetyCaller(STRANGER, Set.of(Role.PASSENGER), null),
            new SafetyCaller(STRANGER, Set.of(Role.DRIVER), VEHICLE),
            // Le chauffeur attribué, depuis la tablette d'un autre véhicule.
            new SafetyCaller(DRIVER, Set.of(Role.DRIVER), UUID.randomUUID()),
            new SafetyCaller(DRIVER, Set.of(Role.DRIVER), null),
            // Le chauffeur attribué, mais sans le rôle du jeton.
            new SafetyCaller(DRIVER, Set.of(Role.PASSENGER), null),
        };

        for (SafetyCaller caller : strangers) {
            assertThatThrownBy(() -> service.rate(caller, order(5, null)))
                    .as(caller.toString())
                    .isInstanceOfSatisfying(SafetyException.class, e -> assertThat(e.code())
                            .isEqualTo(SafetyErrorCode.RESOURCE_NOT_FOUND));
        }
        verify(repository, never()).insert(any(), any(), any(), any(), any(), anyInt(), any(), any());
    }

    // ---------------------------------------------------------------- journaux

    @Test
    void theLogsCarryNeitherTheScoreNorTheComment(CapturedOutput output) {
        ride(RideStatus.TERMINEE, PASSENGER);
        accept();

        service.rate(passenger(), order(2, "texte-libre-fictif-du-commentaire"));

        assertThat(output.getAll()).doesNotContain("texte-libre-fictif-du-commentaire");
    }

    // ---------------------------------------------------------------- outils

    private void ride(RideStatus status, UUID passengerId) {
        when(rides.findParties(RIDE))
                .thenReturn(Optional.of(new RideParties(RIDE, status, passengerId, DRIVER, VEHICLE, SHIFT)));
    }

    private void accept() {
        when(repository.insert(any(), any(), any(), any(), any(), anyInt(), any(), any())).thenReturn(true);
    }

    private static SafetyCaller driver() {
        return new SafetyCaller(DRIVER, Set.of(Role.DRIVER), VEHICLE);
    }

    private static SafetyCaller passenger() {
        return new SafetyCaller(PASSENGER, Set.of(Role.PASSENGER), null);
    }

    private static SafetyRatingOrder order(int score, String comment) {
        return new SafetyRatingOrder(RIDE, score, comment);
    }
}
