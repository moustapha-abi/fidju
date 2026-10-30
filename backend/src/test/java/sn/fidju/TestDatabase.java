package sn.fidju;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import org.testcontainers.containers.Container.ExecResult;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;

/**
 * Base PostgreSQL des tests (Testcontainers), partagée par toute l'exécution : démarrée une fois, arrêtée par
 * Testcontainers à la fin de la JVM.
 *
 * <p>Les rôles et le schéma viennent du script réel de l'infrastructure ({@code infra/recette/postgres/roles-coeur.sh}),
 * joué dans le conteneur comme le fait le service {@code postgres-roles} : Flyway migre sous {@code fidju_migration},
 * le cœur s'exécute sous {@code fidju_app}. Un droit manquant fait donc échouer les tests, comme il ferait échouer la
 * recette.
 *
 * <p>Image : PostgreSQL 17 avec PostGIS, même version majeure que {@code timescale/timescaledb-ha:pg17.11-ts2.30.2}
 * de {@code infra/docker-compose.yml}. TimescaleDB n'est pas nécessaire tant qu'aucune migration ne crée d'hypertable.
 *
 * <p>Mots de passe de test seulement, jamais utilisés ailleurs.
 */
public final class TestDatabase {

    public static final String APP_USER = "fidju_app";
    public static final String APP_PASSWORD = "test-fidju-app";
    public static final String MIGRATION_USER = "fidju_migration";
    public static final String MIGRATION_PASSWORD = "test-fidju-migration";

    private static final DockerImageName IMAGE =
            DockerImageName.parse("postgis/postgis:17-3.5").asCompatibleSubstituteFor("postgres");
    private static final String SUPERUSER_PASSWORD = "test-postgres";
    private static final String ROLES_SCRIPT_IN_CONTAINER = "/opt/fidju/roles-coeur.sh";

    private static PostgreSQLContainer<?> container;

    private TestDatabase() {}

    /** Conteneur démarré, rôles et schéma {@code fidju} en place. */
    public static synchronized PostgreSQLContainer<?> container() {
        if (container == null) {
            PostgreSQLContainer<?> started = new PostgreSQLContainer<>(IMAGE)
                    .withDatabaseName("fidju")
                    .withUsername("postgres")
                    .withPassword(SUPERUSER_PASSWORD)
                    .withCopyFileToContainer(MountableFile.forHostPath(rolesScript()), ROLES_SCRIPT_IN_CONTAINER);
            started.start();
            applyRoles(started);
            container = started;
        }
        return container;
    }

    /**
     * Propriétés Spring du cœur pour cette base : exécution sous {@code fidju_app}, migrations sous
     * {@code fidju_migration}, petit pool (chaque contexte de test en cache garde le sien).
     */
    public static Map<String, String> properties() {
        PostgreSQLContainer<?> db = container();
        Map<String, String> properties = new LinkedHashMap<>();
        properties.put("spring.datasource.url", db.getJdbcUrl());
        properties.put("spring.datasource.username", APP_USER);
        properties.put("spring.datasource.password", APP_PASSWORD);
        properties.put("spring.datasource.hikari.maximum-pool-size", "3");
        properties.put("spring.datasource.hikari.minimum-idle", "0");
        properties.put("spring.flyway.user", MIGRATION_USER);
        properties.put("spring.flyway.password", MIGRATION_PASSWORD);
        return properties;
    }

    /** Les mêmes propriétés, en arguments de ligne de commande ({@code --clé=valeur}). */
    public static String[] commandLineArguments() {
        return properties().entrySet().stream()
                .map(entry -> "--" + entry.getKey() + "=" + entry.getValue())
                .toArray(String[]::new);
    }

    /**
     * Rejoue {@code roles-coeur.sh} sur la base déjà migrée, comme le service {@code postgres-roles} à chaque
     * déploiement, avant le démarrage du cœur.
     */
    public static synchronized void replayRolesScript() {
        applyRoles(container());
    }

    private static Path rolesScript() {
        // Les tests tournent depuis backend/ (répertoire de travail de Maven Surefire).
        Path script = Path.of("..", "infra", "recette", "postgres", "roles-coeur.sh").toAbsolutePath().normalize();
        if (!Files.isRegularFile(script)) {
            throw new IllegalStateException("Script des rôles introuvable : " + script);
        }
        return script;
    }

    private static void applyRoles(PostgreSQLContainer<?> db) {
        try {
            ExecResult result = db.execInContainer(
                    "env",
                    "PGHOST=127.0.0.1",
                    "PGUSER=postgres",
                    "PGDATABASE=fidju",
                    "POSTGRES_PASSWORD=" + SUPERUSER_PASSWORD,
                    "FIDJU_DB_MIGRATION_PASSWORD=" + MIGRATION_PASSWORD,
                    "FIDJU_DB_APP_PASSWORD=" + APP_PASSWORD,
                    "bash",
                    ROLES_SCRIPT_IN_CONTAINER);
            if (result.getExitCode() != 0) {
                throw new IllegalStateException("roles-coeur.sh a échoué (" + result.getExitCode() + ") : "
                        + result.getStderr() + result.getStdout());
            }
        } catch (IOException e) {
            throw new IllegalStateException("roles-coeur.sh n'a pas pu être lancé", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("roles-coeur.sh interrompu", e);
        }
    }
}
