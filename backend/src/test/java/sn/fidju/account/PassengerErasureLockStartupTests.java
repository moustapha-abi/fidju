package sn.fidju.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.support.BeanDefinitionRegistry;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import sn.fidju.FidjuApplication;
import sn.fidju.TestDatabase;
import sn.fidju.account.PassengerDataEraser.OwningModule;

/** Démarrage du cœur avec le verrou de l'effacement (L1-ACC-03). */
@ExtendWith(OutputCaptureExtension.class)
class PassengerErasureLockStartupTests {

    private static final String OPEN = "--fidju.account.deletion.erasure-enabled=true";

    /** Les cinq modules ont leur implémentation : celle de {@code ride} est retirée du contexte pour l'essai. */
    @Test
    void refusesToStartWhenOpenWithoutAnImplementation(CapturedOutput output) {
        assertThatThrownBy(() -> {
                    try (ConfigurableApplicationContext context = runWithout("ridePassengerDataEraser", OPEN)) {
                        // Ne doit pas démarrer.
                    }
                })
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Modules sans PassengerDataEraser : ride.");
        assertThat(output.getAll()).contains("Démarrage refusé : fidju.account.deletion.erasure-enabled=true");
    }

    @Test
    void refusesToStartWhenOpenWithoutThePricingImplementation() {
        assertThatThrownBy(() -> {
                    try (ConfigurableApplicationContext context = runWithout("pricingPassengerDataEraser", OPEN)) {
                        // Ne doit pas démarrer.
                    }
                })
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Modules sans PassengerDataEraser : pricing.");
    }

    @Test
    void refusesToStartWhenOpenWithoutThePaymentImplementation() {
        assertThatThrownBy(() -> {
                    try (ConfigurableApplicationContext context = runWithout("paymentPassengerDataEraser", OPEN)) {
                        // Ne doit pas démarrer.
                    }
                })
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Modules sans PassengerDataEraser : payment.");
    }

    @Test
    void startsWhenClosedWithoutAnImplementation() {
        try (ConfigurableApplicationContext context =
                runWithout("ridePassengerDataEraser", "--fidju.account.deletion.erasure-enabled=false")) {
            assertThat(context.isRunning()).isTrue();
        }
    }

    @Test
    void startsWhenOpenWithEveryImplementation() {
        try (ConfigurableApplicationContext context = run(unchanged -> {}, OPEN)) {
            assertThat(context.isRunning()).isTrue();
            assertThat(context.getBeansOfType(PassengerDataEraser.class).values())
                    .extracting(PassengerDataEraser::module)
                    .containsExactlyInAnyOrder(OwningModule.values());
        }
    }

    private static ConfigurableApplicationContext runWithout(String beanName, String argument) {
        return run(
                context -> context.addBeanFactoryPostProcessor(
                        factory -> ((BeanDefinitionRegistry) factory).removeBeanDefinition(beanName)),
                argument);
    }

    /** Profil par défaut, base de test. */
    private static ConfigurableApplicationContext run(
            ApplicationContextInitializer<ConfigurableApplicationContext> initializer, String argument) {
        List<String> all = new ArrayList<>();
        all.add("--server.port=0");
        all.addAll(List.of(TestDatabase.commandLineArguments()));
        all.add(argument);
        return new SpringApplicationBuilder(FidjuApplication.class)
                .initializers(initializer)
                .run(all.toArray(String[]::new));
    }
}
