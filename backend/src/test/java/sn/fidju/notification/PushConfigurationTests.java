package sn.fidju.notification;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPairGenerator;
import java.time.Clock;
import java.util.Base64;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/**
 * Choix du fournisseur push : aucun envoi sans configuration explicite, jamais d'échec du démarrage, faux fournisseur
 * seulement sur demande, FCM seulement avec une configuration complète et en {@code https} (hors profil {@code dev}).
 */
@ExtendWith(OutputCaptureExtension.class)
class PushConfigurationTests {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withBean(Clock.class, Clock::systemUTC)
            .withUserConfiguration(PushConfiguration.class);

    @TempDir
    Path directory;

    private Path credentials() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        String pem = "-----BEGIN PRIVATE KEY-----\\n"
                + Base64.getEncoder().encodeToString(generator.generateKeyPair().getPrivate().getEncoded())
                + "\\n-----END PRIVATE KEY-----\\n";
        Path file = directory.resolve("compte.json");
        Files.writeString(
                file,
                "{\"client_email\":\"a@projet-fictif.example\",\"private_key\":\"" + pem
                        + "\",\"token_uri\":\"https://oauth2.example/token\"}",
                StandardCharsets.UTF_8);
        return file;
    }

    @Test
    void withoutConfigurationNothingIsSentAndOneLineIsLogged(CapturedOutput output) {
        runner.run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(PushSender.class);
            assertThat(context.getBean(PushSender.class)).isInstanceOf(DisabledPushSender.class);
            assertThat(context.getBean(PushSender.class).send(new PushMessage("t", "a", "b", java.util.Map.of())))
                    .isEqualTo(PushOutcome.DISABLED);
        });
        assertThat(output.getAll()).contains("aucun fournisseur configuré");
    }

    @Test
    void anUnknownProviderSendsNothing() {
        runner.withPropertyValues("fidju.notification.push.provider=autre").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(PushSender.class)).isInstanceOf(DisabledPushSender.class);
        });
    }

    @Test
    void theFakeProviderIsActiveInTheDevProfile() {
        runner.withPropertyValues("spring.profiles.active=dev", "fidju.notification.push.provider=fake")
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(PushSender.class);
                    assertThat(context.getBean(PushSender.class)).isInstanceOf(FakePushSender.class);
                });
    }

    /** Hors du profil dev (recette comprise), « fake » se replie sur aucun envoi, avec un avertissement. */
    @Test
    void theFakeProviderOutsideDevFallsBackToDisabled(CapturedOutput output) {
        runner.withPropertyValues("spring.profiles.active=recette", "fidju.notification.push.provider=fake")
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(PushSender.class);
                    assertThat(context.getBean(PushSender.class)).isInstanceOf(DisabledPushSender.class);
                });
        assertThat(output.getAll()).contains("n'est admis que dans le profil dev");

        runner.withPropertyValues("fidju.notification.push.provider=fake").run(context -> {
            assertThat(context.getBean(PushSender.class)).isInstanceOf(DisabledPushSender.class);
        });
    }

    @Test
    void theTestOnlyPropertyAllowsTheFakeOutsideDev() {
        runner.withPropertyValues(
                        "fidju.notification.push.provider=fake", "fidju.notification.push.fake-allowed-outside-dev-tests-only=true")
                .run(context -> assertThat(context.getBean(PushSender.class)).isInstanceOf(FakePushSender.class));
    }

    @Test
    void fcmWithoutProjectOrCredentialsIsDisabledWithoutFailingAndTheLogNamesTheParameter(CapturedOutput output) {
        runner.withPropertyValues("fidju.notification.push.provider=fcm").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(PushSender.class)).isInstanceOf(DisabledPushSender.class);
        });
        assertThat(output.getAll()).contains("FCM non activé").contains("project-id");
    }

    @Test
    void fcmWithAnUnreadableCredentialsFileIsDisabledWithoutShowingThePath(CapturedOutput output) {
        runner.withPropertyValues(
                        "fidju.notification.push.provider=fcm",
                        "fidju.notification.push.fcm.project-id=projet-fictif",
                        "fidju.notification.push.fcm.credentials-file=/chemin/secret-fictif/absent.json")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(PushSender.class)).isInstanceOf(DisabledPushSender.class);
                });
        assertThat(output.getAll()).contains("FCM non activé").doesNotContain("secret-fictif");
    }

    @Test
    void fcmWithACompleteConfigurationIsActive(CapturedOutput output) throws Exception {
        Path file = credentials();
        runner.withPropertyValues(
                        "fidju.notification.push.provider=fcm",
                        "fidju.notification.push.fcm.project-id=projet-fictif",
                        "fidju.notification.push.fcm.credentials-file=" + file)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(PushSender.class)).isInstanceOf(FcmPushSender.class);
                });
        assertThat(output.getAll()).doesNotContain(file.toString());
    }

    @Test
    void fcmOutsideDevRefusesAnHttpAddress() throws Exception {
        Path file = credentials();
        runner.withPropertyValues(
                        "fidju.notification.push.provider=fcm",
                        "fidju.notification.push.fcm.project-id=projet-fictif",
                        "fidju.notification.push.fcm.credentials-file=" + file,
                        "fidju.notification.push.fcm.api-base-url=http://fcm.example")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(PushSender.class)).isInstanceOf(DisabledPushSender.class);
                });
    }

    @Test
    void fcmInDevAcceptsAnHttpAddress() throws Exception {
        Path file = credentials();
        runner.withPropertyValues(
                        "spring.profiles.active=dev",
                        "fidju.notification.push.provider=fcm",
                        "fidju.notification.push.fcm.project-id=projet-fictif",
                        "fidju.notification.push.fcm.credentials-file=" + file,
                        "fidju.notification.push.fcm.api-base-url=http://localhost:9999")
                .run(context -> assertThat(context.getBean(PushSender.class)).isInstanceOf(FcmPushSender.class));
    }

    @Test
    void addressesWithCredentialsOrWithoutHostAreRefused() {
        for (String value : new String[] {"https://u:p@fcm.example", "https:///x", "ftp://fcm.example", " ", "pas une adresse"}) {
            org.junit.jupiter.api.Assertions.assertThrows(
                    IllegalStateException.class, () -> PushConfiguration.validateUri(value, "api-base-url", false));
        }
    }
}
