package sn.fidju.shared;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

/** Date du jour dans le fuseau métier (ADR 0015, point 5), jamais dans le fuseau de l'horloge ou du serveur. */
class BusinessZoneTests {

    @Test
    void todayInDakarFollowsTheDakarCalendarDay() {
        BusinessZone dakar = new BusinessZone(ZoneId.of("Africa/Dakar"));

        assertThat(dakar.today(Clock.fixed(Instant.parse("2026-11-29T23:59:59.999Z"), ZoneOffset.UTC)))
                .isEqualTo(LocalDate.of(2026, 11, 29));
        assertThat(dakar.today(Clock.fixed(Instant.parse("2026-11-30T00:00:00Z"), ZoneOffset.UTC)))
                .isEqualTo(LocalDate.of(2026, 11, 30));
    }

    @Test
    void theZoneOfTheClockIsIgnored() {
        BusinessZone dakar = new BusinessZone(ZoneId.of("Africa/Dakar"));
        Clock tokyoClock = Clock.fixed(Instant.parse("2026-11-29T20:00:00Z"), ZoneId.of("Asia/Tokyo"));

        // À Tokyo, il est déjà le 30 à 5 h ; à Dakar, c'est toujours le 29.
        assertThat(dakar.today(tokyoClock)).isEqualTo(LocalDate.of(2026, 11, 29));
    }

    @Test
    void theCodeDoesNotRelyOnDakarBeingUtc() {
        // Un fuseau métier qui ne serait pas UTC+0 décale bien le jour.
        BusinessZone kiritimati = new BusinessZone(ZoneId.of("Pacific/Kiritimati"));

        assertThat(kiritimati.today(Clock.fixed(Instant.parse("2026-11-29T10:00:00Z"), ZoneOffset.UTC)))
                .isEqualTo(LocalDate.of(2026, 11, 30));
    }

    @Test
    void aZoneIsRequired() {
        assertThatThrownBy(() -> new BusinessZone(null)).isInstanceOf(NullPointerException.class);
    }
}
