package sn.fidju.fleet;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** IMEI et numéro de SIM jamais rendus par {@code toString()}, donc jamais écrits par mégarde dans un journal (C47). */
class TabletToStringTests {

    private static final String IMEI = "356938035643809";
    private static final String SIM = "770000001";

    @Test
    void tabletHidesImeiAndSimNumber() {
        Tablet tablet = new Tablet(UUID.randomUUID(), IMEI, "Galaxy Tab A9", SIM, "1.0.0", null, null, null, Instant.EPOCH);

        assertThat(tablet.toString()).doesNotContain(IMEI, SIM).contains("Galaxy Tab A9", "imei=***");
    }

    @Test
    void newTabletHidesImeiAndSimNumber() {
        assertThat(new NewTablet(IMEI, "Galaxy Tab A9", SIM, null).toString())
                .doesNotContain(IMEI, SIM)
                .contains("simNumber=***");
    }

    @Test
    void tabletChangesHidesSimNumber() {
        assertThat(new TabletChanges(null, SIM, null).toString()).doesNotContain(SIM);
        assertThat(new TabletChanges("Tab", null, null).toString()).contains("simNumber=null");
    }
}
