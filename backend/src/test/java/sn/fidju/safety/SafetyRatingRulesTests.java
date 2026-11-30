package sn.fidju.safety;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import sn.fidju.ride.RideStatus;

/** Règles de {@code rateRide} sans base (L1-SAF-02, partie 1) : corps, courses notables, empreinte. */
class SafetyRatingRulesTests {

    private static final UUID RIDE = UUID.fromString("0190d0a0-0000-7000-8000-00000000c101");

    @ParameterizedTest
    @ValueSource(ints = {1, 2, 3, 4, 5})
    void aScoreFromOneToFiveIsAccepted(int score) {
        SafetyRatingOrder order = SafetyRatingRules.order(new SafetyRatingBody(RIDE, score, null));

        assertThat(order.rideId()).isEqualTo(RIDE);
        assertThat(order.score()).isEqualTo(score);
        assertThat(order.comment()).isNull();
    }

    @ParameterizedTest
    @ValueSource(ints = {Integer.MIN_VALUE, -1, 0, 6, 7, 100, Integer.MAX_VALUE})
    void aScoreOutsideOneToFiveIsRefusedOnTheScoreField(int score) {
        assertThatThrownBy(() -> SafetyRatingRules.order(new SafetyRatingBody(RIDE, score, null)))
                .isInstanceOfSatisfying(SafetyException.class, e -> {
                    assertThat(e.code()).isEqualTo(SafetyErrorCode.VALIDATION_ERROR);
                    assertThat(e.field()).isEqualTo("score");
                });
    }

    @Test
    void theRideAndTheScoreAreRequired() {
        assertThatThrownBy(() -> SafetyRatingRules.order(new SafetyRatingBody(null, 5, null)))
                .isInstanceOfSatisfying(SafetyException.class, e -> assertThat(e.field()).isEqualTo("rideId"));
        assertThatThrownBy(() -> SafetyRatingRules.order(new SafetyRatingBody(RIDE, null, null)))
                .isInstanceOfSatisfying(SafetyException.class, e -> assertThat(e.field()).isEqualTo("score"));
    }

    @Test
    void theCommentIsLimitedToOneThousandCharacters() {
        assertThat(SafetyRatingRules.order(new SafetyRatingBody(RIDE, 5, "a".repeat(1000))).comment())
                .hasSize(1000);
        // 1000 caractères hors du plan de base (2 unités chacun) : comptés en caractères, pas en unités UTF-16.
        String emojis = "😀".repeat(1000);
        assertThat(SafetyRatingRules.order(new SafetyRatingBody(RIDE, 5, emojis)).comment()).isEqualTo(emojis);

        assertThatThrownBy(() -> SafetyRatingRules.order(new SafetyRatingBody(RIDE, 5, "a".repeat(1001))))
                .isInstanceOfSatisfying(SafetyException.class, e -> {
                    assertThat(e.code()).isEqualTo(SafetyErrorCode.VALIDATION_ERROR);
                    assertThat(e.field()).isEqualTo("comment");
                });
    }

    @Test
    void anEmptyOrBlankCommentIsAnAbsentComment() {
        assertThat(SafetyRatingRules.order(new SafetyRatingBody(RIDE, 5, "")).comment()).isNull();
        assertThat(SafetyRatingRules.order(new SafetyRatingBody(RIDE, 5, "  \n ")).comment()).isNull();
        assertThat(SafetyRatingRules.order(new SafetyRatingBody(RIDE, 5, " bien ")).comment()).isEqualTo(" bien ");
    }

    @Test
    void aNullCharacterInTheCommentIsRefused() {
        assertThatThrownBy(() -> SafetyRatingRules.order(new SafetyRatingBody(RIDE, 5, "a\u0000b")))
                .isInstanceOfSatisfying(SafetyException.class, e -> assertThat(e.field()).isEqualTo("comment"));
    }

    @ParameterizedTest
    @EnumSource(RideStatus.class)
    void onlyFinishedRidesCanBeRated(RideStatus status) {
        assertThat(SafetyRatingRules.isRateable(status))
                .isEqualTo(status == RideStatus.TERMINEE || status == RideStatus.PAYEE);
    }

    @Test
    void theFingerprintDistinguishesTheRideTheScoreAndTheComment() {
        UUID other = UUID.fromString("0190d0a0-0000-7000-8000-00000000c102");
        String base = SafetyRatingRules.fingerprint(new SafetyRatingOrder(RIDE, 4, "bien"));

        assertThat(SafetyRatingRules.fingerprint(new SafetyRatingOrder(RIDE, 4, "bien"))).isEqualTo(base);
        assertThat(SafetyRatingRules.fingerprint(new SafetyRatingOrder(other, 4, "bien"))).isNotEqualTo(base);
        assertThat(SafetyRatingRules.fingerprint(new SafetyRatingOrder(RIDE, 5, "bien"))).isNotEqualTo(base);
        assertThat(SafetyRatingRules.fingerprint(new SafetyRatingOrder(RIDE, 4, "mal"))).isNotEqualTo(base);
        assertThat(SafetyRatingRules.fingerprint(new SafetyRatingOrder(RIDE, 4, null)))
                .isNotEqualTo(SafetyRatingRules.fingerprint(new SafetyRatingOrder(RIDE, 4, "-")));
    }

    @Test
    void theCommentNeverAppearsInToString() {
        assertThat(new SafetyRatingBody(RIDE, 5, "texte-libre-fictif").toString()).doesNotContain("texte-libre-fictif");
        assertThat(new SafetyRatingOrder(RIDE, 5, "texte-libre-fictif").toString())
                .doesNotContain("texte-libre-fictif");
    }
}
