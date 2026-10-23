package sn.fidju;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.modulith.Modulithic;

/**
 * Point d'entrée du cœur FIDJU : monolithe modulaire (ADR 0006).
 *
 * <p>Chaque sous-paquet direct de {@code sn.fidju} est un module applicatif ; ses frontières sont vérifiées par
 * le test de modularité.
 */
@Modulithic(systemName = "FIDJU")
@SpringBootApplication
public class FidjuApplication {

    public static void main(String[] args) {
        SpringApplication.run(FidjuApplication.class, args);
    }
}
