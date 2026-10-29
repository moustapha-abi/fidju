package sn.fidju;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.modulith.core.ApplicationModule;
import org.springframework.modulith.core.ApplicationModules;

/** Frontières des modules vérifiées par Spring Modulith (ADR 0006). */
class ModularityTests {

    private static final ApplicationModules MODULES = ApplicationModules.of(FidjuApplication.class);

    @Test
    void verifiesModularStructure() {
        MODULES.verify();
    }

    @Test
    void detectsTheTenDomainModulesAndTheSharedPackage() {
        assertThat(MODULES.stream().map(ApplicationModule::getIdentifier).map(Object::toString))
                .containsExactlyInAnyOrder(
                        "shared",
                        "account",
                        "pricing",
                        "ride",
                        "dispatch",
                        "tracking",
                        "payment",
                        "driver",
                        "fleet",
                        "safety",
                        "notification");
    }
}
