package sn.fidju.ride;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.SQLException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.dao.DuplicateKeyException;

/**
 * Règle « une seule course ouverte par passager » (ADR 0069, L1-RID-01), logique pure : statuts ouverts, reconnaissance
 * de la violation de l'index par son nom, forme du refus.
 */
class OpenRideRulesTests {

    @ParameterizedTest(name = "{0} : ouverte = {1}")
    @CsvSource({
        "DEMANDEE,true",
        "RECHERCHE,true",
        "DISPATCH_OPERATEUR,true",
        "ACCEPTEE,true",
        "SUR_PLACE,true",
        "EN_COURSE,true",
        "TERMINEE,true",
        "PAYEE,false",
        "ANNULEE,false"
    })
    void onlyPaidAndCancelledRidesAreNotOpen(RideStatus status, boolean open) {
        assertThat(status.isOpenForPassengerOrder()).isEqualTo(open);
    }

    /** Le sens propre à cette règle ne change pas celui de la course active du chauffeur. */
    @Test
    void theOpenMeaningDiffersFromTheActiveMeaning() {
        assertThat(RideStatus.RECHERCHE.isActive()).isFalse();
        assertThat(RideStatus.RECHERCHE.isOpenForPassengerOrder()).isTrue();
        assertThat(RideStatus.TERMINEE.isActive()).isFalse();
        assertThat(RideStatus.TERMINEE.isOpenForPassengerOrder()).isTrue();
        assertThat(RideStatus.EN_COURSE.isActive()).isTrue();
    }

    @Test
    void theOpenRideViolationIsRecognisedByTheNameOfTheIndexInTheCauseChain() {
        SQLException violation = new SQLException(
                "ERROR: duplicate key value violates unique constraint \"rides_open_passenger_uk\"", "23505");

        assertThat(RideRepository.violatesOpenPassengerIndex(violation)).isTrue();
        assertThat(RideRepository.violatesOpenPassengerIndex(new DuplicateKeyException("insertion", violation)))
                .isTrue();
    }

    @Test
    void anotherViolationIsNotTakenForTheOpenRideRefusal() {
        SQLException primaryKey = new SQLException(
                "ERROR: duplicate key value violates unique constraint \"rides_pk\"", "23505");
        SQLException otherIndexWithAPrefix = new SQLException(
                "ERROR: duplicate key value violates unique constraint \"rides_open_passenger_uk_other\"", "23505");
        SQLException wrongState = new SQLException(
                "ERROR: new row violates check constraint \"rides_open_passenger_uk\"", "23514");

        assertThat(RideRepository.violatesOpenPassengerIndex(new DuplicateKeyException("insertion", primaryKey)))
                .isFalse();
        assertThat(RideRepository.violatesOpenPassengerIndex(otherIndexWithAPrefix)).isFalse();
        assertThat(RideRepository.violatesOpenPassengerIndex(wrongState)).isFalse();
        assertThat(RideRepository.violatesOpenPassengerIndex(new IllegalStateException("autre"))).isFalse();
    }

    /** Le refus est un 409 de code propre, au texte fixe qui ne cite ni course, ni compte, ni statut. */
    @Test
    void theRefusalIsAFixedTextConflict() {
        assertThat(RideErrorCode.PASSENGER_RIDE_ALREADY_OPEN.httpStatus()).isEqualTo(409);
        assertThat(RideErrorCode.PASSENGER_RIDE_ALREADY_OPEN).isNotEqualTo(RideErrorCode.IDEMPOTENCY_REQUEST_IN_PROGRESS);

        var problem = RideProblems.body(
                new RideException(RideErrorCode.PASSENGER_RIDE_ALREADY_OPEN, RideService.ALREADY_OPEN_DETAIL),
                "/api/v1/rides");

        assertThat(problem)
                .containsEntry("status", 409)
                .containsEntry("code", "PASSENGER_RIDE_ALREADY_OPEN")
                .containsEntry("detail", RideService.ALREADY_OPEN_DETAIL)
                .containsEntry("type", "https://fidju.sn/problems/passenger-ride-already-open")
                .doesNotContainKey("errors");
        for (RideStatus status : RideStatus.values()) {
            assertThat(RideService.ALREADY_OPEN_DETAIL).doesNotContain(status.name());
        }
    }
}
