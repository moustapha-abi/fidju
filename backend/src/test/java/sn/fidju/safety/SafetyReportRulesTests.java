package sn.fidju.safety;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import sn.fidju.ride.RideQueries.RideParties;
import sn.fidju.ride.RideStatus;

/** Règles de {@code reportRideIssue} (L1-SAF-02, partie 4) sans base : corps, course signalable, empreinte. */
class SafetyReportRulesTests {

    private static final UUID RIDE = UUID.fromString("0190d0a0-0000-7000-8000-00000000d001");

    // ---------------------------------------------------------------- corps

    @ParameterizedTest
    @ValueSource(ints = {1, 2000})
    void aDescriptionFromOneToTwoThousandCharactersIsAccepted(int length) {
        SafetyReportOrder order = SafetyReportRules.order(new SafetyReportBody(RIDE, "é".repeat(length)));

        assertThat(order.rideId()).isEqualTo(RIDE);
        assertThat(order.description()).hasSize(length);
    }

    @Test
    void theDescriptionIsKeptAsReceived() {
        assertThat(SafetyReportRules.order(new SafetyReportBody(RIDE, "  Conduite dangereuse \n")).description())
                .isEqualTo("  Conduite dangereuse \n");
    }

    @Test
    void theLengthIsCountedInCharactersNotInUtf16Units() {
        // 2000 caractères hors plan multilingue de base : 4000 unités UTF-16, accepté.
        String emojis = "😀".repeat(2000);

        assertThat(SafetyReportRules.order(new SafetyReportBody(RIDE, emojis)).description()).isEqualTo(emojis);
        assertThatThrownBy(() -> SafetyReportRules.order(new SafetyReportBody(RIDE, emojis + "a")))
                .isInstanceOf(SafetyException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "\n\t "})
    void anEmptyOrBlankDescriptionIsRefused(String description) {
        assertInvalid(new SafetyReportBody(RIDE, description), "description");
    }

    @Test
    void aMissingFieldOrATooLongOrNulCharacterDescriptionIsRefused() {
        assertInvalid(new SafetyReportBody(null, "Problème"), "rideId");
        assertInvalid(new SafetyReportBody(RIDE, null), "description");
        assertInvalid(new SafetyReportBody(RIDE, "a".repeat(2001)), "description");
        assertInvalid(new SafetyReportBody(RIDE, "a\u0000b"), "description");
    }

    @Test
    void theRefusalNeverRepeatsTheDescription() {
        String secret = "texte-libre-fictif-" + "x".repeat(2001);

        assertThatThrownBy(() -> SafetyReportRules.order(new SafetyReportBody(RIDE, secret)))
                .isInstanceOfSatisfying(SafetyException.class, e -> assertThat(e.getMessage())
                        .doesNotContain("texte-libre-fictif"));
    }

    @Test
    void noToStringShowsTheDescription() {
        String secret = "texte-libre-fictif";

        assertThat(new SafetyReportBody(RIDE, secret).toString()).doesNotContain(secret);
        assertThat(new SafetyReportOrder(RIDE, secret).toString()).doesNotContain(secret);
        assertThat(new ReportView(UUID.randomUUID(), RIDE, null, secret, null).toString()).doesNotContain(secret);
    }

    // ---------------------------------------------------------------- course signalable

    @ParameterizedTest
    @EnumSource(value = RideStatus.class, names = {"TERMINEE", "PAYEE"})
    void aFinishedRideIsReportable(RideStatus status) {
        assertThat(SafetyReportRules.isReportable(ride(status, UUID.randomUUID()))).isTrue();
    }

    @Test
    void aCancelledRideIsReportableOnlyAfterAssignment() {
        assertThat(SafetyReportRules.isReportable(ride(RideStatus.ANNULEE, UUID.randomUUID())))
                .isTrue();
        assertThat(SafetyReportRules.isReportable(ride(RideStatus.ANNULEE, null))).isFalse();
    }

    @ParameterizedTest
    @EnumSource(
            value = RideStatus.class,
            names = {"DEMANDEE", "RECHERCHE", "DISPATCH_OPERATEUR", "ACCEPTEE", "SUR_PLACE", "EN_COURSE"})
    void aRideNotYetClosedIsNotReportable(RideStatus status) {
        assertThat(SafetyReportRules.isReportable(ride(status, UUID.randomUUID()))).isFalse();
    }

    // ---------------------------------------------------------------- idempotence

    @Test
    void theFingerprintCoversTheRideAndTheDescription() {
        String base = SafetyReportRules.fingerprint(new SafetyReportOrder(RIDE, "A"));

        assertThat(SafetyReportRules.fingerprint(new SafetyReportOrder(RIDE, "A"))).isEqualTo(base);
        assertThat(SafetyReportRules.fingerprint(new SafetyReportOrder(RIDE, "B"))).isNotEqualTo(base);
        assertThat(SafetyReportRules.fingerprint(new SafetyReportOrder(UUID.randomUUID(), "A")))
                .isNotEqualTo(base);
    }

    private static void assertInvalid(SafetyReportBody body, String field) {
        assertThatThrownBy(() -> SafetyReportRules.order(body))
                .isInstanceOfSatisfying(SafetyException.class, e -> {
                    assertThat(e.code()).isEqualTo(SafetyErrorCode.VALIDATION_ERROR);
                    assertThat(e.field()).isEqualTo(field);
                });
    }

    private static RideParties ride(RideStatus status, UUID driver) {
        return new RideParties(RIDE, status, UUID.randomUUID(), driver, driver == null ? null : UUID.randomUUID(), null);
    }
}
