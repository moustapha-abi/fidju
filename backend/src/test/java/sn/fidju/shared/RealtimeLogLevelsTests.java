package sn.fidju.shared;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.DefaultBootstrapContext;
import org.springframework.boot.context.config.ConfigDataEnvironmentPostProcessor;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.logging.LogLevel;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.Environment;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.DefaultResourceLoader;
import org.springframework.mock.env.MockEnvironment;

/**
 * Niveaux des journaux du temps réel (issue #243, constat 8 de la revue de conformité de la PR #241).
 *
 * <p>Aux niveaux {@code DEBUG} et {@code TRACE}, les catégories de Spring ci-dessous écrivent les en-têtes natifs des
 * trames STOMP, dont l'en-tête {@code Authorization} de la trame {@code CONNECT} : le jeton du back-office. Hors du
 * profil {@code dev}, chacune doit être fixée explicitement à {@code INFO} ou au-dessus (aucun héritage de la racine ou
 * d'une catégorie parente), et aucune catégorie qu'elle contient ne doit être descendue sous {@code INFO}, ni
 * directement ni par un groupe ({@code logging.group}).
 *
 * <p>La configuration est chargée comme au démarrage du cœur ({@link ConfigDataEnvironmentPostProcessor} : fichiers
 * {@code application*.yml} du profil, variables d'environnement et propriétés système du poste), sans contexte Spring
 * ni base de données.
 */
class RealtimeLogLevelsTests {

    /** Catégories qui journalisent les en-têtes natifs STOMP en {@code DEBUG} ou {@code TRACE}. */
    static final List<String> PROTECTED_CATEGORIES = List.of(
            "org.springframework.messaging",
            "org.springframework.messaging.simp",
            "org.springframework.web.socket",
            "org.springframework.web.socket.messaging",
            // Journal de repli (SimpLogging.forLogName) de StompDecoder et des canaux du courtier quand leur journal
            // n'est pas actif ; en TRACE, StompDecoder y écrit tous les en-têtes natifs (seul passcode est masqué).
            "org.springframework.web.SimpLogging",
            // Hors temps réel, même contrôle (L1-ACC-01) : à DEBUG, RestClient écrit le corps des requêtes sortantes
            // (création d'un compte dans Keycloak : un numéro de téléphone).
            "org.springframework.web.client");

    private static final Set<LogLevel> TOO_VERBOSE = Set.of(LogLevel.TRACE, LogLevel.DEBUG);

    /** Profil recette, et configuration commune sans profil (celle dont hérite tout profil hors {@code dev}). */
    @ParameterizedTest(name = "profil « {0} »")
    @ValueSource(strings = {"recette", ""})
    void stompHeadersAreNeverLoggedOutsideDev(String profile) {
        ConfigurableEnvironment environment = load(profile);

        assertThat(environment.getActiveProfiles()).doesNotContain("dev");
        assertThat(violations(environment)).isEmpty();
    }

    @Test
    void theRecetteProfileActivatesNothingElse() {
        assertThat(load("recette").getActiveProfiles()).containsExactly("recette");
    }

    // Le contrôle lui-même : il échoue sur chacun des réglages qu'il doit refuser.

    @Test
    void aMissingExplicitLevelIsAViolation() {
        MockEnvironment withoutOne = new MockEnvironment().withProperty("logging.level.root", "INFO");
        PROTECTED_CATEGORIES.stream()
                .filter(category -> !category.equals("org.springframework.web.socket"))
                .forEach(category -> withoutOne.setProperty("logging.level." + category, "INFO"));

        assertThat(violations(withoutOne))
                .containsExactly("org.springframework.web.socket : aucun niveau explicite");
    }

    @Test
    void aDebugOrTraceLevelIsAViolation() {
        MockEnvironment environment = allAtInfo()
                .withProperty("logging.level.org.springframework.messaging", "DEBUG")
                .withProperty("logging.level.org.springframework.web.socket.messaging", "trace");

        assertThat(violations(environment)).containsExactlyInAnyOrder(
                "org.springframework.messaging : DEBUG",
                "org.springframework.web.socket.messaging : TRACE");
    }

    @Test
    void aVerboseSubCategoryIsAViolation() {
        MockEnvironment environment = allAtInfo()
                .withProperty("logging.level.org.springframework.messaging.simp.stomp", "DEBUG");

        assertThat(violations(environment))
                .containsExactly("org.springframework.messaging.simp.stomp : DEBUG");
    }

    @Test
    void aVerboseGroupThatContainsACategoryIsAViolation() {
        MockEnvironment environment = allAtInfo()
                .withProperty("logging.group.stomp", "org.example.other,org.springframework.web.socket.handler")
                .withProperty("logging.level.stomp", "TRACE");

        assertThat(violations(environment))
                .containsExactly("org.springframework.web.socket.handler (groupe stomp) : TRACE");
    }

    @Test
    void aVerboseWebParentWithoutAnExplicitSimpLoggingLevelIsAViolation() {
        MockEnvironment environment = new MockEnvironment()
                .withProperty("logging.level.root", "TRACE")
                .withProperty("logging.level.org.springframework.web", "TRACE");
        PROTECTED_CATEGORIES.stream()
                .filter(category -> !category.equals("org.springframework.web.SimpLogging"))
                .forEach(category -> environment.setProperty("logging.level." + category, "INFO"));

        assertThat(violations(environment))
                .containsExactly("org.springframework.web.SimpLogging : aucun niveau explicite");
    }

    @Test
    void anEmptyLevelIsAMissingExplicitLevel() {
        MockEnvironment environment = allAtInfo()
                .withProperty("logging.level.org.springframework.messaging", "")
                .withProperty("logging.level.org.example.unrelated", " ");

        assertThat(violations(environment))
                .containsExactly("org.springframework.messaging : aucun niveau explicite");
    }

    @Test
    void aVerboseParentOrSiblingIsNotAViolation() {
        MockEnvironment environment = allAtInfo()
                .withProperty("logging.level.root", "TRACE")
                .withProperty("logging.level.org.springframework", "DEBUG")
                .withProperty("logging.level.org.springframework.web", "DEBUG")
                .withProperty("logging.level.org.springframework.messagingx", "DEBUG")
                .withProperty("logging.level.org.springframework.web.socket", "WARN")
                .withProperty("logging.level.org.springframework.messaging", "off");

        assertThat(violations(environment)).isEmpty();
    }

    private static MockEnvironment allAtInfo() {
        MockEnvironment environment = new MockEnvironment();
        PROTECTED_CATEGORIES.forEach(category -> environment.setProperty("logging.level." + category, "INFO"));
        return environment;
    }

    private static ConfigurableEnvironment load(String profile) {
        ConfigurableEnvironment environment = new StandardEnvironment();
        String[] profiles = profile.isEmpty() ? new String[0] : new String[] {profile};
        ConfigDataEnvironmentPostProcessor.applyTo(
                environment, new DefaultResourceLoader(), new DefaultBootstrapContext(), profiles);
        return environment;
    }

    /** Réglages qui feraient journaliser une catégorie protégée sous {@code INFO} ; vide si aucun. */
    static List<String> violations(Environment environment) {
        Binder binder = Binder.get(environment);
        Map<String, String> levels =
                binder.bind("logging.level", Bindable.mapOf(String.class, String.class)).orElse(Map.of());
        Map<String, String[]> groups =
                binder.bind("logging.group", Bindable.mapOf(String.class, String[].class)).orElse(Map.of());

        List<String> violations = new ArrayList<>();
        for (String category : PROTECTED_CATEGORIES) {
            // Une valeur vide (LOGGING_LEVEL_…=) rend la catégorie à l'héritage de son parent : pas de niveau explicite.
            String value = levels.get(category);
            if (value == null || value.isBlank()) {
                violations.add(category + " : aucun niveau explicite");
            }
        }
        levels.forEach((name, value) -> {
            if (value == null || value.isBlank()) {
                return;
            }
            LogLevel level = parse(value);
            if (!TOO_VERBOSE.contains(level)) {
                return;
            }
            if (isProtected(name)) {
                violations.add(name + " : " + level);
            }
            for (String member : groups.getOrDefault(name, new String[0])) {
                String logger = member.trim();
                if (isProtected(logger)) {
                    violations.add(logger + " (groupe " + name + ") : " + level);
                }
            }
        });
        return violations;
    }

    private static boolean isProtected(String logger) {
        return PROTECTED_CATEGORIES.stream()
                .anyMatch(category -> logger.equals(category) || logger.startsWith(category + "."));
    }

    /** Comme Spring Boot : sans casse, et {@code false} (le {@code off} de YAML) vaut {@code OFF}. */
    private static LogLevel parse(String value) {
        String trimmed = value.trim();
        if (trimmed.equalsIgnoreCase("false")) {
            return LogLevel.OFF;
        }
        return LogLevel.valueOf(trimmed.toUpperCase(Locale.ROOT));
    }
}
