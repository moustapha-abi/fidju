package sn.fidju.notification;

import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;

/**
 * Choix du fournisseur push (L1-NOT-01, partie 2) selon {@code fidju.notification.push.provider} :
 *
 * <ul>
 *   <li>{@code fake} : {@link FakePushSender}, <strong>seulement dans le profil {@code dev}</strong> (L1-NOT-01) ou si la
 *       propriété réservée aux tests {@value #TEST_ONLY_FAKE} vaut {@code true} (fixée par la seule configuration des
 *       tests, {@code src/test/resources/config/application.yml}). Ailleurs, recette comprise, {@code fake} se replie sur
 *       {@link DisabledPushSender} avec un avertissement ;
 *   <li>{@code fcm} : {@link FcmPushSender}, si l'identifiant du projet et le fichier du compte de service sont
 *       renseignés et valides ; sinon aucun envoi, avec un avertissement qui nomme le paramètre, jamais sa valeur ;
 *   <li>vide ou autre valeur : {@link DisabledPushSender}, une ligne de journal au démarrage.
 * </ul>
 *
 * <p>Le démarrage du cœur n'échoue jamais à cause du push : un paramètre manquant ou invalide désactive l'envoi, il
 * n'arrête rien (le push n'est pas vital, la course continue). {@code https} est obligatoire hors du profil {@code
 * dev} pour l'adresse de l'API et celle du point d'accès des jetons.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(PushProperties.class)
class PushConfiguration {

    private static final Logger log = LoggerFactory.getLogger(PushConfiguration.class);
    static final String PREFIX = "fidju.notification.push.fcm.";
    /** Propriété RÉSERVÉE AUX TESTS : autorise le faux fournisseur hors du profil dev. Aucun profil applicatif ne la fixe. */
    static final String TEST_ONLY_FAKE = "fidju.notification.push.fake-allowed-outside-dev-tests-only";

    /** Faux fournisseur demandé ({@code provider=fake}) et admis : profil {@code dev}, ou propriété réservée aux tests. */
    static class FakeAllowed implements org.springframework.context.annotation.Condition {
        @Override
        public boolean matches(
                org.springframework.context.annotation.ConditionContext context,
                org.springframework.core.type.AnnotatedTypeMetadata metadata) {
            Environment environment = context.getEnvironment();
            return "fake".equals(environment.getProperty("fidju.notification.push.provider"))
                    && (environment.acceptsProfiles(Profiles.of("dev"))
                            || environment.getProperty(TEST_ONLY_FAKE, Boolean.class, false));
        }
    }

    @Bean
    @org.springframework.context.annotation.Conditional(FakeAllowed.class)
    FakePushSender fakePushSender() {
        log.info("Push : faux fournisseur actif ; aucune notification n'est envoyée.");
        return new FakePushSender();
    }

    @Bean
    @ConditionalOnProperty(prefix = "fidju.notification.push", name = "provider", havingValue = "fcm")
    PushSender fcmPushSender(PushProperties properties, Environment environment, Clock clock) {
        boolean dev = environment.acceptsProfiles(Profiles.of("dev"));
        try {
            PushProperties.Fcm fcm = properties.fcm();
            require(fcm.projectId(), "project-id", "FIDJU_NOTIFICATION_PUSH_FCM_PROJECT_ID");
            require(fcm.credentialsFile(), "credentials-file", "FIDJU_NOTIFICATION_PUSH_FCM_CREDENTIALS_FILE");
            requirePositive(fcm.connectTimeout(), "connect-timeout");
            requirePositive(fcm.readTimeout(), "read-timeout");
            if (!fcm.projectId().matches("[A-Za-z0-9._:-]{1,128}")) {
                throw new IllegalStateException(PREFIX + "project-id contient des caractères non admis.");
            }
            URI apiBase = validateUri(fcm.apiBaseUrl(), "api-base-url", dev);
            GoogleServiceAccount account = GoogleServiceAccount.load(Path.of(fcm.credentialsFile()), clock);
            validateUri(account.tokenUri().toString(), "token_uri du fichier du compte de service", dev);
            log.info("Push : adaptateur FCM actif.");
            return new FcmPushSender(
                    FcmPushSender.httpClient(fcm.connectTimeout()), account, apiBase, fcm.projectId(), fcm.readTimeout());
        } catch (IllegalStateException | IllegalArgumentException e) {
            // Les messages sont fixes et ne citent aucune valeur ; un chemin invalide (InvalidPathException) ne dit rien.
            log.warn(
                    "Push : FCM non activé, aucune notification ne sera envoyée. {}",
                    e instanceof IllegalStateException ? e.getMessage() : "Paramètre invalide.");
            return new DisabledPushSender();
        }
    }

    /** Aucun fournisseur : un seul message au démarrage, aucun envoi. */
    @Bean
    @ConditionalOnMissingBean(PushSender.class)
    PushSender disabledPushSender(Environment environment) {
        if ("fake".equals(environment.getProperty("fidju.notification.push.provider"))) {
            log.warn("Push : le faux fournisseur n'est admis que dans le profil dev ; aucune notification n'est envoyée.");
            return new DisabledPushSender();
        }
        log.info("Push : aucun fournisseur configuré (fidju.notification.push.provider), aucune notification n'est envoyée.");
        return new DisabledPushSender();
    }

    /**
     * @return l'adresse, validée
     * @throws IllegalStateException si l'adresse est absente, invalide, a des identifiants ou n'est pas en {@code https}
     *     (le {@code http} n'est admis que dans le profil {@code dev}) ; le message ne cite jamais la valeur
     */
    static URI validateUri(String value, String name, boolean dev) {
        if (value == null || value.isBlank()) {
            throw new IllegalStateException(PREFIX + name + " est obligatoire.");
        }
        URI uri;
        try {
            uri = new URI(value.trim());
        } catch (URISyntaxException e) {
            throw new IllegalStateException(PREFIX + name + " n'est pas une adresse valide.");
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (uri.getHost() == null || uri.getUserInfo() != null) {
            throw new IllegalStateException(PREFIX + name + " doit être une adresse absolue, sans identifiants.");
        }
        if (!scheme.equals("https") && !(dev && scheme.equals("http"))) {
            throw new IllegalStateException(
                    PREFIX + name + " doit commencer par https:// (http:// n'est admis que dans le profil dev).");
        }
        return uri;
    }

    private static void require(String value, String name, String variable) {
        if (value == null || value.isBlank()) {
            throw new IllegalStateException(PREFIX + name + " (" + variable + ") est obligatoire avec le fournisseur « fcm ».");
        }
    }

    private static void requirePositive(Duration value, String name) {
        if (value == null || value.isZero() || value.isNegative()) {
            throw new IllegalStateException(PREFIX + name + " doit être une durée strictement positive.");
        }
    }
}
