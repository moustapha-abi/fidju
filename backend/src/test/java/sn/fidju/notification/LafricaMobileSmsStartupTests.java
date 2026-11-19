package sn.fidju.notification;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.assertj.AssertableApplicationContext;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Choix du fournisseur SMS et validation des paramètres de LAfricaMobile au démarrage (ADR 0062, « Appels sortants ») :
 * refus avec un message qui nomme la propriété sans citer la valeur ; le faux fournisseur démarre sans aucun paramètre
 * LAfricaMobile. Sans base, sans réseau.
 */
class LafricaMobileSmsStartupTests {

    private static final String PREFIX = "fidju.notification.sms.lafricamobile.";
    private static final String PASSWORD = "mot-de-passe-factice-7731";
    private static final String ACCOUNT = "compte-factice-4482";
    private static final String URL = "https://api.exemple.invalid/secret-chemin";

    @Configuration(proxyBeanMethods = false)
    static class ClockConfiguration {
        @Bean
        Clock clock() {
            return Clock.systemUTC();
        }
    }

    private ApplicationContextRunner runner(String... profiles) {
        return new ApplicationContextRunner()
                .withUserConfiguration(
                        ClockConfiguration.class,
                        FakeSmsGateway.class,
                        UnrestrictedSmsSendPolicy.class,
                        RestrictedSmsSendPolicy.class,
                        LafricaMobileSmsConfiguration.class)
                .withInitializer(context -> {
                    for (String profile : profiles) {
                        context.getEnvironment().addActiveProfile(profile);
                    }
                });
    }

    private static String[] valid(String... overrides) {
        java.util.Map<String, String> values = new java.util.LinkedHashMap<>();
        values.put("fidju.notification.sms.provider", "lafricamobile");
        values.put(PREFIX + "api-url", URL);
        values.put(PREFIX + "account-id", ACCOUNT);
        values.put(PREFIX + "password", PASSWORD);
        values.put(PREFIX + "sender", "Fidju");
        for (int i = 0; i < overrides.length; i += 2) {
            if (overrides[i + 1] == null) {
                values.remove(overrides[i]);
            } else {
                values.put(overrides[i], overrides[i + 1]);
            }
        }
        return values.entrySet().stream().map(e -> e.getKey() + "=" + e.getValue()).toArray(String[]::new);
    }

    private static String chain(Throwable failure) {
        StringBuilder messages = new StringBuilder();
        for (Throwable t = failure; t != null; t = t.getCause()) {
            messages.append(t.getMessage()).append('\n');
        }
        return messages.toString();
    }

    private static void assertRefused(AssertableApplicationContext context, String property) {
        assertThat(context).hasFailed();
        String messages = chain(context.getStartupFailure());
        assertThat(messages).contains(property).doesNotContain(PASSWORD).doesNotContain(ACCOUNT);
        assertThat(messages).doesNotContain("secret-chemin");
    }

    @Test
    void theFakeProviderIsTheDefaultAndStartsWithoutAnyLafricaMobileParameter() {
        runner().run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(SmsGateway.class).hasSingleBean(SmsSendPolicy.class);
            assertThat(context.getBean(SmsGateway.class)).isInstanceOf(FakeSmsGateway.class);
            assertThat(context.getBean(SmsSendPolicy.class)).isInstanceOf(UnrestrictedSmsSendPolicy.class);
        });
    }

    @Test
    void theExplicitFakeProviderStartsWithoutAnyLafricaMobileParameter() {
        runner("recette").withPropertyValues("fidju.notification.sms.provider=fake").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(SmsGateway.class)).isInstanceOf(FakeSmsGateway.class);
        });
    }

    @Test
    void theLafricaMobileProviderReplacesTheFakeOneAndKeepsTheSendPolicyInFront() {
        runner().withPropertyValues(valid()).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(SmsGateway.class);
            assertThat(context.getBean(SmsGateway.class)).isInstanceOf(LafricaMobileSmsGateway.class);
            // La politique (liste fermée, plafond) reste en place : refus par défaut sans liste ni plafond.
            assertThat(context.getBean(SmsSendPolicy.class)).isInstanceOf(RestrictedSmsSendPolicy.class);
        });
    }

    @Test
    void anUnknownProviderProvidesNoGateway() {
        runner().withPropertyValues("fidju.notification.sms.provider=autre").run(context ->
                assertThat(context).doesNotHaveBean(SmsGateway.class));
    }

    @Test
    void httpIsRefusedOutsideTheDevProfile() {
        for (String profile : new String[] {"recette", "prod"}) {
            runner(profile)
                    .withPropertyValues(valid(PREFIX + "api-url", "http://api.exemple.invalid/secret-chemin"))
                    .run(context -> assertRefused(context, PREFIX + "api-url"));
        }
        runner()
                .withPropertyValues(valid(PREFIX + "api-url", "http://api.exemple.invalid/secret-chemin"))
                .run(context -> assertRefused(context, PREFIX + "api-url"));
    }

    @Test
    void httpIsAcceptedInTheDevProfile() {
        runner("dev")
                .withPropertyValues(valid(PREFIX + "api-url", "http://localhost:8099/api"))
                .run(context -> assertThat(context.getBean(SmsGateway.class))
                        .isInstanceOf(LafricaMobileSmsGateway.class));
    }

    @Test
    void otherSchemesAreRefusedEvenInTheDevProfile() {
        runner("dev")
                .withPropertyValues(valid(PREFIX + "api-url", "ftp://api.exemple.invalid/secret-chemin"))
                .run(context -> assertRefused(context, PREFIX + "api-url"));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "api.exemple.invalid/secret-chemin",
                "/secret-chemin",
                "https://",
                "https://u:p@api.exemple.invalid/secret-chemin",
                "https://api exemple/secret-chemin"
            })
    void aMalformedOrRelativeAddressIsRefusedWithoutQuotingIt(String url) {
        runner().withPropertyValues(valid(PREFIX + "api-url", url)).run(context -> {
            assertThat(context).hasFailed();
            String messages = chain(context.getStartupFailure());
            assertThat(messages).contains(PREFIX + "api-url").doesNotContain("secret-chemin").doesNotContain("u:p");
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"api-url", "account-id", "password", "sender"})
    void aMissingParameterIsRefusedAndNamed(String name) {
        runner().withPropertyValues(valid(PREFIX + name, null)).run(context -> assertRefused(context, PREFIX + name));
    }

    @ParameterizedTest
    @ValueSource(strings = {"api-url", "account-id", "password", "sender"})
    void aBlankParameterIsRefusedAndNamed(String name) {
        runner().withPropertyValues(valid(PREFIX + name, "   ")).run(context -> assertRefused(context, PREFIX + name));
    }

    @ParameterizedTest
    @ValueSource(strings = {"FidjuFidjuFi", "123Fidju", "0"})
    void anInvalidSenderIsRefused(String sender) {
        runner().withPropertyValues(valid(PREFIX + "sender", sender))
                .run(context -> assertRefused(context, PREFIX + "sender"));
    }

    @Test
    void theExpectedSenderIsAccepted() {
        runner().withPropertyValues(valid(PREFIX + "sender", "Fidju"))
                .run(context -> assertThat(context).hasNotFailed());
        runner().withPropertyValues(valid(PREFIX + "sender", "A")).run(context -> assertThat(context).hasNotFailed());
        runner().withPropertyValues(valid(PREFIX + "sender", "Fidju123456"))
                .run(context -> assertThat(context).hasNotFailed());
    }

    @Test
    void timeoutsMustBePositive() {
        runner().withPropertyValues(valid(PREFIX + "connect-timeout", "0s")).run(context ->
                assertRefused(context, PREFIX + "connect-timeout"));
        runner().withPropertyValues(valid(PREFIX + "read-timeout", "-1s")).run(context ->
                assertRefused(context, PREFIX + "read-timeout"));
    }

    @Test
    void defaultTimeoutsAreShortAndTechnical() {
        runner().withPropertyValues(valid()).run(context -> {
            LafricaMobileProperties properties = context.getBean(LafricaMobileProperties.class);
            assertThat(properties.connectTimeout()).hasSeconds(2);
            assertThat(properties.readTimeout()).hasSeconds(10);
        });
    }

    @Test
    void theBoundPropertiesNeverShowThePassword() {
        runner().withPropertyValues(valid()).run(context ->
                assertThat(context.getBean(LafricaMobileProperties.class).toString())
                        .doesNotContain(PASSWORD)
                        .doesNotContain(ACCOUNT));
    }
}
