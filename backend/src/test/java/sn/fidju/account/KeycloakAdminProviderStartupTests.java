package sn.fidju.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ConfigurableApplicationContext;
import sn.fidju.FidjuApplication;
import sn.fidju.TestDatabase;

/**
 * Fournisseur d'administration Keycloak sans valeur par défaut (revue de conformité, C22, issue #52) : le cœur refuse
 * de démarrer sans {@code fidju.account.keycloak-admin.provider}, et signale le faux fournisseur au démarrage.
 */
@ExtendWith(OutputCaptureExtension.class)
class KeycloakAdminProviderStartupTests {

    @Test
    void refusesToStartWithoutProvider() {
        assertThatThrownBy(() -> {
                    try (ConfigurableApplicationContext context =
                            run("--fidju.account.keycloak-admin.provider=")) {
                        // Ne doit pas démarrer.
                    }
                })
                .rootCause()
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("fidju.account.keycloak-admin.provider")
                .hasMessageContaining("FIDJU_KC_ADMIN_PROVIDER");
    }

    @Test
    void warnsAtStartupWhenTheFakeProviderIsActive(CapturedOutput output) {
        try (ConfigurableApplicationContext context = run("--fidju.account.keycloak-admin.provider=fake")) {
            assertThat(context.getBean(KeycloakAdmin.class)).isInstanceOf(FakeKeycloakAdmin.class);
        }
        assertThat(output.getAll()).contains("WARN").contains("faux fournisseur Keycloak actif");
    }

    /** Profil par défaut, base de test ; réglages en arguments de ligne de commande (prioritaires sur les fichiers). */
    private static ConfigurableApplicationContext run(String... arguments) {
        List<String> all = new ArrayList<>();
        all.add("--server.port=0");
        all.addAll(List.of(TestDatabase.commandLineArguments()));
        all.addAll(List.of(arguments));
        return new SpringApplicationBuilder(FidjuApplication.class).run(all.toArray(String[]::new));
    }
}
