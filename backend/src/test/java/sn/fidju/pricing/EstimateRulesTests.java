package sn.fidju.pricing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.security.access.AccessDeniedException;
import sn.fidju.shared.GeoPoint;
import sn.fidju.shared.PhoneNumber;

/**
 * Règles de l'estimation du prix, sans base ni Spring. Données fictives : points arbitraires, numéros de test
 * ({@code +22170000000x}) qui ne désignent personne.
 */
class EstimateRulesTests {

    private static final GeoPoint A = new GeoPoint(0.5, 0.5);
    private static final GeoPoint B = new GeoPoint(0.25, 0.75);
    private static final PhoneNumber PHONE = PhoneNumber.of("+221700000001");
    private static final PhoneNumber OTHER_PHONE = PhoneNumber.of("+221700000002");
    private static final UUID FARE = UUID.fromString("0190d0a0-0000-7000-8000-0000000000f1");
    private static final UUID OTHER_FARE = UUID.fromString("0190d0a0-0000-7000-8000-0000000000f2");
    private static final UUID ACCOUNT = UUID.fromString("0190d0a0-0000-7000-8000-0000000000a1");
    private static final UUID OTHER_ACCOUNT = UUID.fromString("0190d0a0-0000-7000-8000-0000000000a2");
    private static final UUID ESTIMATE = UUID.fromString("0190d0a0-0000-7000-8000-0000000000e1");
    private static final Instant CREATED = Instant.parse("2026-10-30T09:00:00.123Z");
    private static final Instant EXPIRES = Instant.parse("2026-10-30T09:10:00.123Z");

    // ---------------------------------------------------------------- points

    @Test
    void aPointIsReadWithinItsBounds() {
        GeoPoint point = EstimateRules.point("pickup", -90.0, 180.0, true);
        assertThat(point.lat()).isEqualTo(-90.0);
        assertThat(point.lng()).isEqualTo(180.0);
    }

    @Test
    void aMissingOrInvalidPointIsRefusedWithItsField() {
        assertInvalid(() -> EstimateRules.point("pickup", null, null, false), "pickup");
        assertInvalid(() -> EstimateRules.point("dropoff", null, 1.0, true), "dropoff.lat");
        assertInvalid(() -> EstimateRules.point("dropoff", 1.0, null, true), "dropoff.lng");
        assertInvalid(() -> EstimateRules.point("pickup", 90.5, 1.0, true), "pickup.lat");
        assertInvalid(() -> EstimateRules.point("pickup", 1.0, -180.5, true), "pickup.lng");
        assertInvalid(() -> EstimateRules.point("pickup", Double.NaN, 1.0, true), "pickup.lat");
        assertInvalid(() -> EstimateRules.point("pickup", 1.0, Double.POSITIVE_INFINITY, true), "pickup.lng");
    }

    @Test
    void anErrorMessageNeverRepeatsTheReceivedCoordinate() {
        assertThatThrownBy(() -> EstimateRules.point("pickup", 91.123456, 1.0, true))
                .message()
                .doesNotContain("91.123456");
    }

    // ---------------------------------------------------------------- rôle de l'auteur

    @Test
    void theRoleComesFromTheAuthorities() {
        assertThat(EstimateRules.requesterRole(Set.of("ROLE_PASSENGER"))).isEqualTo(EstimateRequesterRole.PASSENGER);
        assertThat(EstimateRules.requesterRole(Set.of("ROLE_DRIVER"))).isEqualTo(EstimateRequesterRole.DRIVER);
        assertThat(EstimateRules.requesterRole(Set.of("ROLE_OPERATOR"))).isEqualTo(EstimateRequesterRole.OPERATOR);
    }

    @Test
    void severalRolesAreDecidedInAFixedOrder() {
        assertThat(EstimateRules.requesterRole(Set.of("ROLE_PASSENGER", "ROLE_DRIVER", "ROLE_OPERATOR")))
                .isEqualTo(EstimateRequesterRole.OPERATOR);
        assertThat(EstimateRules.requesterRole(Set.of("ROLE_PASSENGER", "ROLE_DRIVER")))
                .isEqualTo(EstimateRequesterRole.DRIVER);
    }

    @Test
    void anotherRoleIsRefused() {
        assertThatThrownBy(() -> EstimateRules.requesterRole(Set.of("ROLE_FLEET_MANAGER", "ROLE_ADMIN")))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> EstimateRules.requesterRole(Set.of("PASSENGER")))
                .isInstanceOf(AccessDeniedException.class);
    }

    // ---------------------------------------------------------------- numéro du client

    @Test
    void theCustomerPhoneIsKeptForTheOperatorOnly() {
        assertThat(EstimateRules.customerPhone(EstimateRequesterRole.OPERATOR, PHONE.value())).isEqualTo(PHONE);
        assertThat(EstimateRules.customerPhone(EstimateRequesterRole.PASSENGER, PHONE.value())).isNull();
        assertThat(EstimateRules.customerPhone(EstimateRequesterRole.DRIVER, PHONE.value())).isNull();
        assertThat(EstimateRules.customerPhone(EstimateRequesterRole.OPERATOR, null)).isNull();
    }

    @ParameterizedTest
    @EnumSource(EstimateRequesterRole.class)
    void aCustomerPhoneOutOfTheContractFormatIsRefused(EstimateRequesterRole role) {
        for (String value : new String[] {"", "700000001", "+22170000000", "+2217000000011", "+33700000001"}) {
            assertInvalid(() -> EstimateRules.customerPhone(role, value), "customerPhone");
        }
        assertThatThrownBy(() -> EstimateRules.customerPhone(role, "+22170000000x"))
                .message()
                .doesNotContain("+22170000000x");
    }

    // ---------------------------------------------------------------- code promotionnel

    @Test
    void withoutPromoCodeThereIsNothingToCheck() {
        for (EstimateRequesterRole role : EstimateRequesterRole.values()) {
            assertThat(EstimateRules.promoCode(role, null, null)).isNull();
        }
    }

    @Test
    void aPassengerAndAnOperatorWithACustomerPhoneMayEnterACode() {
        assertThat(EstimateRules.promoCode(EstimateRequesterRole.PASSENGER, "BIENVENUE", null)).isEqualTo("BIENVENUE");
        assertThat(EstimateRules.promoCode(EstimateRequesterRole.OPERATOR, "x", PHONE)).isEqualTo("x");
        assertThat(EstimateRules.promoCode(EstimateRequesterRole.OPERATOR, "A".repeat(30), PHONE)).hasSize(30);
    }

    @Test
    void theDriverCannotEnterACode() {
        assertInvalid(() -> EstimateRules.promoCode(EstimateRequesterRole.DRIVER, "BIENVENUE", null), "promoCode");
    }

    @Test
    void theOperatorNeedsTheCustomerPhoneWithACode() {
        assertInvalid(
                () -> EstimateRules.promoCode(EstimateRequesterRole.OPERATOR, "BIENVENUE", null), "customerPhone");
    }

    @Test
    void aCodeHasOneToThirtyCharacters() {
        assertInvalid(() -> EstimateRules.promoCode(EstimateRequesterRole.PASSENGER, "", null), "promoCode");
        assertInvalid(
                () -> EstimateRules.promoCode(EstimateRequesterRole.PASSENGER, "A".repeat(31), null), "promoCode");
        // Trente caractères hors du plan multilingue de base : la longueur compte les caractères, pas les unités UTF-16.
        assertThat(EstimateRules.promoCode(EstimateRequesterRole.PASSENGER, "🚕".repeat(30), null)).isNotNull();
    }

    // ---------------------------------------------------------------- empreinte et validité

    @Test
    void theFingerprintDistinguishesEveryField() {
        String base = EstimateRules.fingerprint(A, B, null, null);
        assertThat(EstimateRules.fingerprint(A, B, null, null)).isEqualTo(base);
        assertThat(EstimateRules.fingerprint(B, A, null, null)).isNotEqualTo(base);
        assertThat(EstimateRules.fingerprint(A, B, "X", null)).isNotEqualTo(base);
        assertThat(EstimateRules.fingerprint(A, B, null, "X")).isNotEqualTo(base);
        assertThat(EstimateRules.fingerprint(A, B, "X", null)).isNotEqualTo(EstimateRules.fingerprint(A, B, null, "X"));
        // Un code qui contient le séparateur n'imite pas un autre découpage.
        assertThat(EstimateRules.fingerprint(A, B, "1|2", null))
                .isNotEqualTo(EstimateRules.fingerprint(A, B, "1", "2"));
    }

    @Test
    void theValidityIsAddedAndTruncatedToTheMillisecond() {
        assertThat(EstimateRules.expiresAt(CREATED, Duration.ofMinutes(10))).isEqualTo(EXPIRES);
        assertThat(EstimateRules.expiresAt(CREATED, Duration.ofNanos(1_500_000)))
                .isEqualTo(Instant.parse("2026-10-30T09:00:00.124Z"));
    }

    // ---------------------------------------------------------------- contrôle à la création d'une course

    @Test
    void aValidEstimateGivesThePriceTheDiscountAndTheAmountDue() {
        EstimateCheck check = EstimateRules.check(estimate(null), ACCOUNT, null, FARE, CREATED);

        assertThat(check).isEqualTo(new EstimateCheck.Valid(ESTIMATE, FARE, 500, 0, 500, A, B));
    }

    @Test
    void anUnknownEstimateOrOneOfAnotherAccountIsUnknown() {
        assertThat(EstimateRules.check(null, ACCOUNT, null, FARE, CREATED)).isInstanceOf(EstimateCheck.Unknown.class);
        assertThat(EstimateRules.check(estimate(null), OTHER_ACCOUNT, null, FARE, CREATED))
                .isInstanceOf(EstimateCheck.Unknown.class);
    }

    @Test
    void anEstimateExpiresAtTheEndOfItsValidity() {
        assertThat(EstimateRules.check(estimate(null), ACCOUNT, null, FARE, EXPIRES.minusMillis(1)))
                .isInstanceOf(EstimateCheck.Valid.class);
        assertThat(EstimateRules.check(estimate(null), ACCOUNT, null, FARE, EXPIRES))
                .isInstanceOf(EstimateCheck.Expired.class);
        assertThat(EstimateRules.check(estimate(null), ACCOUNT, null, FARE, EXPIRES.plusSeconds(3600)))
                .isInstanceOf(EstimateCheck.Expired.class);
    }

    @Test
    void anEstimateExpiresAsSoonAsTheFareChanges() {
        assertThat(EstimateRules.check(estimate(null), ACCOUNT, null, OTHER_FARE, CREATED))
                .isInstanceOf(EstimateCheck.Expired.class);
    }

    @Test
    void anEstimateWithACustomerPhoneHoldsForThatPhoneOnly() {
        assertThat(EstimateRules.check(estimate(PHONE), ACCOUNT, PHONE, FARE, CREATED))
                .isInstanceOf(EstimateCheck.Valid.class);
        assertThat(EstimateRules.check(estimate(PHONE), ACCOUNT, PhoneNumber.of(PHONE.value()), FARE, CREATED))
                .isInstanceOf(EstimateCheck.Valid.class);
        assertThat(EstimateRules.check(estimate(PHONE), ACCOUNT, OTHER_PHONE, FARE, CREATED))
                .isInstanceOf(EstimateCheck.CustomerPhoneMismatch.class);
        assertThat(EstimateRules.check(estimate(PHONE), ACCOUNT, null, FARE, CREATED))
                .isInstanceOf(EstimateCheck.CustomerPhoneMismatch.class);
    }

    @Test
    void anEstimateWithoutCustomerPhoneHoldsForAnyPhone() {
        assertThat(EstimateRules.check(estimate(null), ACCOUNT, OTHER_PHONE, FARE, CREATED))
                .isInstanceOf(EstimateCheck.Valid.class);
    }

    @Test
    void anExpiredEstimateIsExpiredBeforeAnyPhoneMismatch() {
        assertThat(EstimateRules.check(estimate(PHONE), ACCOUNT, OTHER_PHONE, OTHER_FARE, CREATED))
                .isInstanceOf(EstimateCheck.Expired.class);
    }

    @Test
    void aValidResultRefusesInconsistentAmounts() {
        assertThatThrownBy(() -> new EstimateCheck.Valid(ESTIMATE, FARE, 500, 100, 500, A, B))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new EstimateCheck.Valid(ESTIMATE, FARE, 500, 600, -100, A, B))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new EstimateCheck.Valid(ESTIMATE, FARE, 0, 0, 0, A, B))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aStoredEstimateNeverShowsItsPointsOrPhone() {
        assertThat(estimate(PHONE).toString()).doesNotContain("0.5", "0.25", "0.75", "700000001");
    }

    // ---------------------------------------------------------------- outils

    private static StoredEstimate estimate(PhoneNumber customerPhone) {
        return new StoredEstimate(
                ESTIMATE,
                FARE,
                500,
                0,
                500,
                A,
                B,
                ACCOUNT,
                customerPhone == null ? EstimateRequesterRole.PASSENGER : EstimateRequesterRole.OPERATOR,
                customerPhone,
                CREATED,
                EXPIRES,
                null);
    }

    private static void assertInvalid(Runnable call, String field) {
        assertThatThrownBy(call::run)
                .isInstanceOfSatisfying(PricingException.class, e -> {
                    assertThat(e.code()).isEqualTo(PricingErrorCode.VALIDATION_ERROR);
                    assertThat(e.field()).isEqualTo(field);
                });
    }
}
