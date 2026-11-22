package sn.fidju.notification;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.test.context.assertj.AssertableApplicationContext;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.PropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.core.io.ClassPathResource;

/**
 * Démarrage avec le vrai {@code application.yml} et des variables d'environnement aux noms documentés dans le README
 * (et non aux noms de propriétés) : le lien souple de Spring Boot lirait {@code ..._API_URL} comme {@code api.url}, les
 * variables sont donc reliées explicitement dans le fichier. Valeurs factices. Sans base, sans réseau.
 */
class LafricaMobileSmsEnvironmentTests {

    private static final String ENV = "FIDJU_NOTIFICATION_SMS_";
    private static final String PASSWORD = "mot-de-passe-factice-7731";
    private static final String ACCOUNT = "compte-factice-4482";

    @Configuration(proxyBeanMethods = false)
    static class ClockConfiguration {
        @Bean
        Clock clock() {
            return Clock.systemUTC();
        }
    }

    private static Map<String, Object> environment(String... removed) {
        Map<String, Object> env = new LinkedHashMap<>();
        env.put(ENV + "PROVIDER", "lafricamobile");
        env.put(ENV + "LAFRICAMOBILE_API_URL", "https://api.exemple.invalid/envoi");
        env.put(ENV + "LAFRICAMOBILE_ACCOUNT_ID", ACCOUNT);
        env.put(ENV + "LAFRICAMOBILE_PASSWORD", PASSWORD);
        env.put(ENV + "LAFRICAMOBILE_SENDER", "Fidju");
        env.put(ENV + "LAFRICAMOBILE_CONNECT_TIMEOUT", "3s");
        for (String name : removed) {
            env.remove(ENV + name);
        }
        return env;
    }

    private static ApplicationContextRunner runner(Map<String, Object> env) {
        return new ApplicationContextRunner()
                .withUserConfiguration(
                        ClockConfiguration.class,
                        FakeSmsGateway.class,
                        UnrestrictedSmsSendPolicy.class,
                        RestrictedSmsSendPolicy.class,
                        LafricaMobileSmsConfiguration.class)
                .withInitializer(context -> {
                    StandardEnvironment target = (StandardEnvironment) context.getEnvironment();
                    try {
                        for (PropertySource<?> yaml : new YamlPropertySourceLoader()
                                .load("application", new ClassPathResource("application.yml"))) {
                            target.getPropertySources().addLast(yaml);
                        }
                    } catch (IOException e) {
                        throw new IllegalStateException(e);
                    }
                    // Même type et même nom que la source du système : mêmes règles de correspondance des noms.
                    target.getPropertySources().replace(
                            StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                            new SystemEnvironmentPropertySource(
                                    StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME, env));
                });
    }

    @Test
    void theDocumentedEnvironmentVariablesAreBound() {
        runner(environment()).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(SmsGateway.class)).isInstanceOf(LafricaMobileSmsGateway.class);
            LafricaMobileProperties properties = context.getBean(LafricaMobileProperties.class);
            assertThat(properties.apiUrl()).isEqualTo("https://api.exemple.invalid/envoi");
            assertThat(properties.accountId()).isEqualTo(ACCOUNT);
            assertThat(properties.password()).isEqualTo(PASSWORD);
            assertThat(properties.sender()).isEqualTo("Fidju");
            assertThat(properties.connectTimeout()).isEqualTo(Duration.ofSeconds(3));
            assertThat(properties.readTimeout()).isEqualTo(Duration.ofSeconds(10));
        });
    }

    @Test
    void absentTimeoutVariablesKeepTheDefaults() {
        runner(environment("LAFRICAMOBILE_CONNECT_TIMEOUT")).run(context -> {
            assertThat(context).hasNotFailed();
            LafricaMobileProperties properties = context.getBean(LafricaMobileProperties.class);
            assertThat(properties.connectTimeout()).isEqualTo(Duration.ofSeconds(2));
            assertThat(properties.readTimeout()).isEqualTo(Duration.ofSeconds(10));
        });
    }

    @Test
    void aMissingAddressVariableRefusesTheStartup() {
        runner(environment("LAFRICAMOBILE_API_URL")).run(context -> assertRefused(context, "api-url"));
    }

    @Test
    void aMissingAccountPasswordOrSenderVariableRefusesTheStartup() {
        runner(environment("LAFRICAMOBILE_ACCOUNT_ID")).run(context -> assertRefused(context, "account-id"));
        runner(environment("LAFRICAMOBILE_PASSWORD")).run(context -> assertRefused(context, "password"));
        runner(environment("LAFRICAMOBILE_SENDER")).run(context -> assertRefused(context, "sender"));
    }

    @Test
    void emptyVariablesAreTreatedAsAbsent() {
        Map<String, Object> env = environment();
        env.put(ENV + "LAFRICAMOBILE_API_URL", "");
        runner(env).run(context -> assertRefused(context, "api-url"));
    }

    @Test
    void theFakeProviderNeedsNoLafricaMobileVariable() {
        runner(Map.of(ENV + "PROVIDER", "fake")).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(SmsGateway.class)).isInstanceOf(FakeSmsGateway.class);
        });
        runner(Map.of()).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(SmsGateway.class)).isInstanceOf(FakeSmsGateway.class);
        });
    }

    private static void assertRefused(AssertableApplicationContext context, String property) {
        assertThat(context).hasFailed();
        StringBuilder messages = new StringBuilder();
        for (Throwable t = context.getStartupFailure(); t != null; t = t.getCause()) {
            messages.append(t.getMessage()).append('\n');
        }
        assertThat(messages.toString()).contains("fidju.notification.sms.lafricamobile." + property);
        assertThat(messages.toString()).doesNotContain(PASSWORD).doesNotContain(ACCOUNT);
    }
}
