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
import org.springframework.context.support.GenericApplicationContext;
import sn.fidju.FidjuApplication;
import sn.fidju.TestDatabase;
import sn.fidju.account.PassengerDataEraser.OwningModule;

/** Démarrage du cœur avec le verrou de l'effacement (L1-ACC-03). */
@ExtendWith(OutputCaptureExtension.class)
class PassengerErasureLockStartupTests {

    private static final String OPEN = "--fidju.account.deletion.erasure-enabled=true";

    @Test
    void refusesToStartWhenOpenWithoutTheImplementations(CapturedOutput output) {
        assertThatThrownBy(() -> {
                    try (ConfigurableApplicationContext context = run(List.of(), OPEN)) {
                        // Ne doit pas démarrer.
                    }
                })
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Modules sans PassengerDataEraser : ride, safety.");
        assertThat(output.getAll()).contains("Démarrage refusé : fidju.account.deletion.erasure-enabled=true");
    }

    @Test
    void startsWhenClosedWithoutTheImplementations() {
        try (ConfigurableApplicationContext context =
                run(List.of(), "--fidju.account.deletion.erasure-enabled=false")) {
            assertThat(context.isRunning()).isTrue();
        }
    }

    @Test
    void startsWhenOpenWithTheThreeImplementations() {
        // notification a la sienne ; les implémentations d'essai complètent ride et safety.
        try (ConfigurableApplicationContext context = run(List.of(OwningModule.values()), OPEN)) {
            assertThat(context.isRunning()).isTrue();
        }
    }

    /** Profil par défaut, base de test ; les implémentations d'essai sont ajoutées au contexte. */
    private static ConfigurableApplicationContext run(List<OwningModule> modules, String argument) {
        List<String> all = new ArrayList<>();
        all.add("--server.port=0");
        all.addAll(List.of(TestDatabase.commandLineArguments()));
        all.add(argument);
        return new SpringApplicationBuilder(FidjuApplication.class)
                .initializers(context -> modules.forEach(module -> ((GenericApplicationContext) context)
                        .registerBean(module.name() + "TestEraser", PassengerDataEraser.class,
                                () -> new NoOpPassengerDataEraser(module))))
                .run(all.toArray(String[]::new));
    }
}
