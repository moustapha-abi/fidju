package sn.fidju.account;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import sn.fidju.account.PassengerDataEraser.OwningModule;

/** Verrou de l'effacement (L1-ACC-03), sans base ni contexte. Les durées sont des valeurs d'essai. */
class PassengerErasureLockTests {

    @ParameterizedTest
    @EnumSource(OwningModule.class)
    void eachModuleIsRequired(OwningModule absent) {
        OwningModule[] others = Arrays.stream(OwningModule.values())
                .filter(module -> module != absent)
                .toArray(OwningModule[]::new);

        assertThatThrownBy(() -> lock(true, 7, others).afterSingletonsInstantiated())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Modules sans PassengerDataEraser : " + absent.name().toLowerCase() + ".");
    }

    /** L'interrupteur seul suffit : l'absence des durées ne lève pas le refus. */
    @ParameterizedTest
    @CsvSource(nullValues = "-", value = {"7", "-"})
    void theSwitchAloneIsEnoughToRefuse(Integer days) {
        assertThatThrownBy(() -> lock(true, days).afterSingletonsInstantiated())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Modules sans PassengerDataEraser : ride, safety, notification, pricing, payment.");
    }

    @ParameterizedTest
    @CsvSource({"false", "true"})
    void nothingIsRefusedWithAllModules(boolean enabled) {
        assertThatCode(() -> lock(enabled, 7, OwningModule.values()).afterSingletonsInstantiated())
                .doesNotThrowAnyException();
    }

    @ParameterizedTest
    @CsvSource(nullValues = "-", value = {"7", "-"})
    void nothingIsCheckedWhileTheSwitchIsOff(Integer days) {
        assertThatCode(() -> lock(false, days).afterSingletonsInstantiated()).doesNotThrowAnyException();
    }

    private static PassengerErasureLock lock(boolean enabled, Integer days, OwningModule... modules) {
        Map<String, Object> erasers = new LinkedHashMap<>();
        for (OwningModule module : modules) {
            erasers.put(module.name(), new NoOpPassengerDataEraser(module));
        }
        return new PassengerErasureLock(
                new AccountDeletionProperties(days, days, null, Duration.ofMinutes(1), enabled),
                new StaticListableBeanFactory(erasers).getBeanProvider(PassengerDataEraser.class));
    }
}
