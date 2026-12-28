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

    /** La SPI {@code OtpSender} inverse la dépendance : {@code notification → account}, jamais l'inverse. */
    @Test
    void accountDoesNotDependOnNotificationButNotificationDependsOnAccount() {
        ApplicationModule account = MODULES.getModuleByName("account").orElseThrow();
        ApplicationModule notification = MODULES.getModuleByName("notification").orElseThrow();

        assertThat(account.getDirectDependencies(MODULES).stream()
                        .map(dependency -> dependency.getTargetModule().getIdentifier().toString()))
                .doesNotContain("notification");
        assertThat(notification.getDirectDependencies(MODULES).stream()
                        .map(dependency -> dependency.getTargetModule().getIdentifier().toString()))
                .contains("account");
    }

    /**
     * L1-SAF-02, partie 1 : la SPI {@code DriverRatingProvider} est définie par {@code driver} et implémentée par
     * {@code safety} ; la dépendance va de {@code safety} vers {@code driver}, jamais l'inverse.
     */
    @Test
    void safetyImplementsTheDriverRatingProviderButDriverDoesNotDependOnSafety() {
        ApplicationModule driver = MODULES.getModuleByName("driver").orElseThrow();
        ApplicationModule safety = MODULES.getModuleByName("safety").orElseThrow();

        assertThat(driver.getDirectDependencies(MODULES).stream()
                        .map(dependency -> dependency.getTargetModule().getIdentifier().toString()))
                .doesNotContain("safety");
        assertThat(safety.getDirectDependencies(MODULES).stream()
                        .map(dependency -> dependency.getTargetModule().getIdentifier().toString()))
                .contains("driver");
    }

    /**
     * L1-RID-04, position du chauffeur : les SPI {@code VehiclePositionObserver} (définie par {@code tracking}) et
     * {@code RideRealtimeAccess} (définie par {@code account}) sont implémentées par {@code ride} ; les dépendances
     * vont de {@code ride} vers {@code tracking} et {@code account}, jamais l'inverse.
     */
    @Test
    void rideImplementsTheTrackingAndAccountSpisButTheyDoNotDependOnRide() {
        ApplicationModule ride = MODULES.getModuleByName("ride").orElseThrow();
        for (String module : new String[] {"tracking", "account"}) {
            ApplicationModule spiOwner = MODULES.getModuleByName(module).orElseThrow();

            assertThat(spiOwner.getDirectDependencies(MODULES).stream()
                            .map(dependency -> dependency.getTargetModule().getIdentifier().toString()))
                    .as(module)
                    .doesNotContain("ride");
        }
        assertThat(ride.getDirectDependencies(MODULES).stream()
                        .map(dependency -> dependency.getTargetModule().getIdentifier().toString()))
                .contains("tracking", "account");
    }

    /**
     * L1-RID-04, note du chauffeur au passager (issue #714) : {@code ride} lit la note par l'API publique de
     * {@code driver} ({@code DriverRatings}) ; {@code driver} ne dépend ni de {@code ride} ni de {@code safety}, donc la
     * chaîne ride, driver, safety (SPI {@code DriverRatingProvider}) ne boucle pas.
     */
    @Test
    void rideReadsTheDriverRatingThroughTheDriverApiWithoutAnyCycle() {
        ApplicationModule ride = MODULES.getModuleByName("ride").orElseThrow();
        ApplicationModule driver = MODULES.getModuleByName("driver").orElseThrow();

        assertThat(ride.getDirectDependencies(MODULES).stream()
                        .map(dependency -> dependency.getTargetModule().getIdentifier().toString()))
                .contains("driver");
        assertThat(driver.getDirectDependencies(MODULES).stream()
                        .map(dependency -> dependency.getTargetModule().getIdentifier().toString()))
                .doesNotContain("ride", "safety");
    }

    /** L1-NOT-01, partie 2 : {@code notification} écoute l'événement de {@code ride} ; l'inverse n'existe pas. */
    @Test
    void notificationListensToRideButRideDoesNotDependOnNotification() {
        ApplicationModule ride = MODULES.getModuleByName("ride").orElseThrow();
        ApplicationModule notification = MODULES.getModuleByName("notification").orElseThrow();

        assertThat(ride.getDirectDependencies(MODULES).stream()
                        .map(dependency -> dependency.getTargetModule().getIdentifier().toString()))
                .doesNotContain("notification");
        assertThat(notification.getDirectDependencies(MODULES).stream()
                        .map(dependency -> dependency.getTargetModule().getIdentifier().toString()))
                .contains("ride");
    }

    /**
     * L1-SAF-01, partie 2b-2b : {@code safety} envoie le SMS d'escalade par l'API publique de {@code notification}
     * ({@code SafetyEscalationSms}) et lit puis marque l'alerte par celle de {@code tracking} ({@code AlertEscalations}) ;
     * ni {@code notification} ni {@code tracking} ne dépendent de {@code safety}.
     */
    @Test
    void safetySendsTheEscalationSmsThroughNotificationAndTrackingButTheyDoNotDependOnSafety() {
        ApplicationModule safety = MODULES.getModuleByName("safety").orElseThrow();
        ApplicationModule notification = MODULES.getModuleByName("notification").orElseThrow();
        ApplicationModule tracking = MODULES.getModuleByName("tracking").orElseThrow();

        assertThat(safety.getDirectDependencies(MODULES).stream()
                        .map(dependency -> dependency.getTargetModule().getIdentifier().toString()))
                .contains("notification", "tracking");
        assertThat(notification.getDirectDependencies(MODULES).stream()
                        .map(dependency -> dependency.getTargetModule().getIdentifier().toString()))
                .doesNotContain("safety");
        assertThat(tracking.getDirectDependencies(MODULES).stream()
                        .map(dependency -> dependency.getTargetModule().getIdentifier().toString()))
                .doesNotContain("safety");
    }
}
