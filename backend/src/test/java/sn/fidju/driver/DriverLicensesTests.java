package sn.fidju.driver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import sn.fidju.shared.BusinessZone;

/** Jour du fuseau métier à la frontière de minuit, et publications. Préavis : valeurs d'essai. */
class DriverLicensesTests {

    private static final UUID DRIVER = UUID.fromString("0190d0a0-0000-7000-8000-0000000000d1");
    private static final UUID DOCUMENT = UUID.fromString("0190d0a0-0000-7000-8000-0000000000e1");

    private final DriverDocumentStore documents = mock(DriverDocumentStore.class);
    private final DriverSettingsStore settings = mock(DriverSettingsStore.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);

    private DriverLicenses at(String instant, String zone) {
        return new DriverLicenses(
                documents,
                settings,
                events,
                Clock.fixed(Instant.parse(instant), ZoneOffset.UTC),
                new BusinessZone(ZoneId.of(zone)));
    }

    private void license(String expiresOn) {
        var current = new DriverDocumentStore.CurrentLicense(DRIVER, DOCUMENT, LocalDate.parse(expiresOn));
        when(documents.currentLicense(DRIVER)).thenReturn(Optional.of(current));
        when(documents.currentLicenses()).thenReturn(List.of(current));
    }

    @Test
    void theNoticeIsReachedAtMidnightInDakar() {
        license("2027-01-10");
        when(settings.find()).thenReturn(Optional.of(new DriverSettings(12, 0)));

        assertThat(at("2026-12-28T23:59:59Z", "Africa/Dakar").currentLicense(DRIVER).orElseThrow().inNotice())
                .isFalse();
        assertThat(at("2026-12-29T00:00:00Z", "Africa/Dakar").currentLicense(DRIVER).orElseThrow().inNotice())
                .isTrue();
    }

    /** Le jour est celui du fuseau métier configuré, jamais celui d'UTC. */
    @Test
    void theDayIsTheOneOfTheBusinessZone() {
        license("2027-01-10");
        when(settings.find()).thenReturn(Optional.of(new DriverSettings(12, 0)));

        assertThat(at("2026-12-28T23:30:00Z", "Europe/Paris").currentLicense(DRIVER).orElseThrow().inNotice())
                .isTrue();
    }

    @Test
    void theDailyPassPublishesTheDueLicensesOnly() {
        license("2026-12-28");
        assertThat(at("2026-12-29T00:05:00Z", "Africa/Dakar").publishDue()).isEqualTo(1);
        license("2026-12-29");
        assertThat(at("2026-12-29T00:05:00Z", "Africa/Dakar").publishDue()).isZero();

        verify(events, times(1)).publishEvent(any(DriverLicenseExpiryChanged.class));
    }

    @Test
    void aDeletedLicenseIsPublishedAsOutOfNotice() {
        when(documents.currentLicense(DRIVER)).thenReturn(Optional.empty());

        at("2026-12-29T10:00:00Z", "Africa/Dakar").licenseChanged(DRIVER, DOCUMENT);

        ArgumentCaptor<DriverLicenseExpiryChanged> event = ArgumentCaptor.forClass(DriverLicenseExpiryChanged.class);
        verify(events).publishEvent(event.capture());
        assertThat(event.getValue())
                .isEqualTo(new DriverLicenseExpiryChanged(
                        DRIVER, DOCUMENT, false, Instant.parse("2026-12-29T10:00:00Z")));
    }
}
