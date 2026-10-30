package sn.fidju;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistrar;

/**
 * Configuration de test partagée : branche le contexte Spring sur la base Testcontainers de {@link TestDatabase}. À
 * importer ({@code @Import(TestDatabaseConfiguration.class)}) dans tout test qui démarre le cœur.
 *
 * <p>Pas de {@code @ServiceConnection} : il connecterait le cœur et Flyway sous le superutilisateur du conteneur, et
 * masquerait un droit manquant au rôle d'exécution {@code fidju_app}.
 */
@TestConfiguration(proxyBeanMethods = false)
public class TestDatabaseConfiguration {

    @Bean
    DynamicPropertyRegistrar testDatabaseProperties() {
        return registry -> TestDatabase.properties().forEach((name, value) -> registry.add(name, () -> value));
    }
}
