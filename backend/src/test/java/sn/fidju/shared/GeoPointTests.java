package sn.fidju.shared;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Point WGS84 partagé : bornes et masquage des coordonnées. Coordonnées fictives. */
class GeoPointTests {

    @Test
    void boundsAreInclusive() {
        assertThat(new GeoPoint(90, 180).lat()).isEqualTo(90);
        assertThat(new GeoPoint(-90, -180).lng()).isEqualTo(-180);
    }

    @ParameterizedTest
    @CsvSource({"90.0001, 0", "-91, 0", "0, 180.5", "0, -181", "NaN, 0", "0, Infinity"})
    void outOfBoundsOrNonFiniteCoordinatesAreRefused(double lat, double lng) {
        assertThatThrownBy(() -> new GeoPoint(lat, lng))
                .isInstanceOf(IllegalArgumentException.class)
                .message()
                .doesNotContain(String.valueOf(lat), String.valueOf(lng));
    }

    @Test
    void toStringNeverShowsTheCoordinates() {
        assertThat(new GeoPoint(0.123456, 0.654321).toString()).doesNotContain("0.123456", "0.654321");
    }
}
