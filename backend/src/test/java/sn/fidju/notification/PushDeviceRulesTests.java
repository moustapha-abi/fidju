package sn.fidju.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Contrôle du corps de {@code registerPushDevice}, appartenance de l'app au rôle de l'appelant, empreinte d'idempotence
 * et {@code toString()} sans jeton. Sans base.
 *
 * <p><strong>Données de test fictives</strong> : le jeton est une chaîne inventée, reconnaissable.
 */
class PushDeviceRulesTests {

    private static final UUID INSTALLATION = UUID.fromString("0190d0a0-0000-7000-8000-0000000007a1");
    private static final String TOKEN = "jeton-fcm-fictif-0123456789";

    private static final PushDeviceCaller PASSENGER = new PushDeviceCaller(UUID.randomUUID(), Set.of("PASSENGER"));
    private static final PushDeviceCaller DRIVER = new PushDeviceCaller(UUID.randomUUID(), Set.of("DRIVER"));

    private static PushDeviceRegistrationBody body(String platform, String app, String token, String version) {
        return new PushDeviceRegistrationBody(platform, app, token, version);
    }

    @Test
    void aCompleteBodyBecomesAnOrder() {
        PushDeviceOrder order = PushDeviceRules.order(INSTALLATION, body("ANDROID", "PASSENGER", TOKEN, "1.2.3"), PASSENGER);

        assertThat(order.installationId()).isEqualTo(INSTALLATION);
        assertThat(order.platform()).isEqualTo(PushPlatform.ANDROID);
        assertThat(order.app()).isEqualTo(PushApp.PASSENGER);
        assertThat(order.pushToken()).isEqualTo(TOKEN);
        assertThat(order.appVersion()).isEqualTo("1.2.3");
    }

    @Test
    void theAppVersionIsOptionalAndAnEmptyOneIsAbsent() {
        assertThat(PushDeviceRules.order(INSTALLATION, body("IOS", "DRIVER", TOKEN, null), DRIVER).appVersion())
                .isNull();
        assertThat(PushDeviceRules.order(INSTALLATION, body("IOS", "DRIVER", TOKEN, ""), DRIVER).appVersion()).isNull();
    }

    @Test
    void platformAndAppAreRequired() {
        assertInvalid(body(null, "PASSENGER", TOKEN, null), PASSENGER, "platform");
        assertInvalid(body("ANDROID", null, TOKEN, null), PASSENGER, "app");
    }

    @ParameterizedTest
    @ValueSource(strings = {"android", "WINDOWS", "", " IOS", "Ios"})
    void platformMustBeOneOfTheEnumValues(String platform) {
        assertInvalid(body(platform, "PASSENGER", TOKEN, null), PASSENGER, "platform");
    }

    @ParameterizedTest
    @ValueSource(strings = {"passenger", "OPERATOR", "TABLET", "", "ADMIN"})
    void appMustBeOneOfTheEnumValues(String app) {
        assertInvalid(body("ANDROID", app, TOKEN, null), PASSENGER, "app");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "\t\n"})
    void theTokenIsRequiredAndNotBlank(String token) {
        assertInvalid(body("ANDROID", "PASSENGER", token, null), PASSENGER, "pushToken");
        assertInvalid(body("ANDROID", "PASSENGER", null, null), PASSENGER, "pushToken");
    }

    @Test
    void theTokenIsLimitedTo4096Characters() {
        String atLimit = "a".repeat(4096);
        assertThat(PushDeviceRules.order(INSTALLATION, body("ANDROID", "PASSENGER", atLimit, null), PASSENGER)
                        .pushToken())
                .hasSize(4096);

        assertInvalid(body("ANDROID", "PASSENGER", "a".repeat(4097), null), PASSENGER, "pushToken");
    }

    @Test
    void theAppVersionIsLimitedTo30Characters() {
        assertThat(PushDeviceRules.order(INSTALLATION, body("ANDROID", "PASSENGER", TOKEN, "v".repeat(30)), PASSENGER)
                        .appVersion())
                .hasSize(30);

        assertInvalid(body("ANDROID", "PASSENGER", TOKEN, "v".repeat(31)), PASSENGER, "appVersion");
    }

    @Test
    void theAppMustMatchTheRoleOfTheCaller() {
        assertInvalid(body("ANDROID", "DRIVER", TOKEN, null), PASSENGER, "app");
        assertInvalid(body("ANDROID", "PASSENGER", TOKEN, null), DRIVER, "app");
    }

    @Test
    void anErrorMessageNeverRepeatsTheReceivedToken() {
        String longToken = "secret-" + "a".repeat(5000);

        assertThatThrownBy(() -> PushDeviceRules.order(
                        INSTALLATION, body("ANDROID", "PASSENGER", longToken, null), PASSENGER))
                .isInstanceOf(PushDeviceException.class)
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("secret"));
        assertThatThrownBy(() -> PushDeviceRules.order(
                        INSTALLATION, body("WINDOWS-" + TOKEN, "PASSENGER", TOKEN, null), PASSENGER))
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain(TOKEN));
    }

    @Test
    void theFingerprintDistinguishesEachField() {
        PushDeviceOrder base = PushDeviceRules.order(INSTALLATION, body("ANDROID", "PASSENGER", TOKEN, "1"), PASSENGER);

        assertThat(PushDeviceRules.fingerprint(base))
                .isEqualTo(PushDeviceRules.fingerprint(
                        PushDeviceRules.order(INSTALLATION, body("ANDROID", "PASSENGER", TOKEN, "1"), PASSENGER)));
        assertThat(PushDeviceRules.fingerprint(base))
                .isNotEqualTo(PushDeviceRules.fingerprint(
                        PushDeviceRules.order(INSTALLATION, body("ANDROID", "PASSENGER", TOKEN + "x", "1"), PASSENGER)))
                .isNotEqualTo(PushDeviceRules.fingerprint(
                        PushDeviceRules.order(INSTALLATION, body("IOS", "PASSENGER", TOKEN, "1"), PASSENGER)))
                .isNotEqualTo(PushDeviceRules.fingerprint(
                        PushDeviceRules.order(INSTALLATION, body("ANDROID", "PASSENGER", TOKEN, "2"), PASSENGER)))
                .isNotEqualTo(PushDeviceRules.fingerprint(
                        PushDeviceRules.order(UUID.randomUUID(), body("ANDROID", "PASSENGER", TOKEN, "1"), PASSENGER)));
    }

    @Test
    void theFingerprintIsNotAmbiguous() {
        assertThat(fp("ANDROID", "PASSENGER", "x", null)).isNotEqualTo(fp("ANDROID", "PASSENGER", "x", "-"));
        assertThat(fp("ANDROID", "PASSENGER", "x|pushToken=y", "1"))
                .isNotEqualTo(fp("ANDROID", "PASSENGER", "y", "1|pushToken=x"));
        assertThat(fp("ANDROID", "PASSENGER", "x", "1")).isNotEqualTo(fp("ANDROID", "PASSENGER", "y", "1"));
        assertThat(fp("ANDROID", "PASSENGER", "x", "1")).isEqualTo(fp("ANDROID", "PASSENGER", "x", "1"));
        assertThat(fp("ANDROID", "PASSENGER", "x", "")).isEqualTo(fp("ANDROID", "PASSENGER", "x", null));
        assertThat(fp("ANDROID", "PASSENGER", TOKEN, "1")).doesNotContain(TOKEN).matches("[0-9a-f]{64}");
    }

    @Test
    void registrationAndRemovalHaveDifferentFingerprints() {
        assertThat(PushDeviceRules.fingerprint(INSTALLATION))
                .isNotEqualTo(fp("ANDROID", "PASSENGER", TOKEN, "1"))
                .isEqualTo(PushDeviceRules.fingerprint(INSTALLATION))
                .isNotEqualTo(PushDeviceRules.fingerprint(UUID.randomUUID()));
    }

    private static String fp(String platform, String app, String token, String version) {
        return PushDeviceRules.fingerprint(
                PushDeviceRules.order(INSTALLATION, body(platform, app, token, version), PASSENGER));
    }

    @Test
    void noToStringShowsTheToken() {
        PushDeviceRegistrationBody body = body("ANDROID", "PASSENGER", TOKEN, "1.0");
        PushDeviceOrder order = PushDeviceRules.order(INSTALLATION, body, PASSENGER);
        PushDeviceIdempotency.Call call = new PushDeviceIdempotency.Call(
                PASSENGER.userId(),
                UUID.randomUUID(),
                "registerPushDevice",
                PushDeviceRules.fingerprint(order),
                200,
                "/api/v1/notifications/devices/" + INSTALLATION);

        assertThat(body.toString()).doesNotContain(TOKEN).contains("ANDROID");
        assertThat(order.toString()).doesNotContain(TOKEN).contains(INSTALLATION.toString());
        assertThat(call.toString()).doesNotContain(TOKEN);
    }

    @Test
    void theViewHasNoTokenComponent() {
        assertThat(PushDeviceView.class.getRecordComponents())
                .extracting(component -> component.getName())
                .containsExactly("installationId", "platform", "app", "appVersion", "updatedAt");
    }

    private static void assertInvalid(PushDeviceRegistrationBody body, PushDeviceCaller caller, String field) {
        assertThatThrownBy(() -> PushDeviceRules.order(INSTALLATION, body, caller))
                .isInstanceOfSatisfying(PushDeviceException.class, e -> {
                    assertThat(e.code()).isEqualTo(PushDeviceErrorCode.VALIDATION_ERROR);
                    assertThat(e.field()).isEqualTo(field);
                });
    }
}
