package sn.fidju.tracking;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.DayOfWeek;
import java.util.List;
import org.junit.jupiter.api.Test;
import sn.fidju.tracking.PositionBatchResult.Rejection;
import sn.fidju.tracking.TrackingSettings.OperatingHours;
import sn.fidju.tracking.TrackingSettings.ReportingIntervals;
import sn.fidju.tracking.TrackingSettings.Slot;

/**
 * Forme JSON de {@link PositionBatchResult} (schéma du contrat 3.18.0) : {@code reportingIntervals} et
 * {@code operatingHours} sont absents tant que les paramètres de suivi n'ont jamais été saisis, et toujours présents
 * ensuite. Valeurs d'essai, pas des valeurs décidées. Sans base.
 */
class PositionBatchResultTests {

    private final ObjectMapper mapper = new ObjectMapper();

    private static TrackingSettings entered() {
        return new TrackingSettings(
                new ReportingIntervals(11, 12, 13),
                new OperatingHours(
                        "Africa/Dakar", List.of(new Slot(List.of(DayOfWeek.MONDAY, DayOfWeek.TUESDAY), "06:00", "20:00"))),
                14,
                15,
                16);
    }

    @Test
    void withoutEnteredSettingsTheTwoFieldsAreAbsent() {
        PositionBatchResult result = PositionBatchResult.of(
                2, 0, 1, List.of(new Rejection(3, RejectionReason.INVALID_POINT)), null);

        JsonNode json = mapper.valueToTree(result);

        assertThat(json.has("reportingIntervals")).isFalse();
        assertThat(json.has("operatingHours")).isFalse();
        assertThat(json.get("acceptedCount").asInt()).isEqualTo(2);
        assertThat(json.get("duplicateCount").asInt()).isEqualTo(1);
        assertThat(json.get("rejected").get(0).get("index").asInt()).isEqualTo(3);
    }

    @Test
    void withEnteredSettingsTheTwoFieldsAreTheEnteredOnes() {
        PositionBatchResult result = PositionBatchResult.of(1, 0, 0, List.of(), entered());

        JsonNode json = mapper.valueToTree(result);

        assertThat(json.get("reportingIntervals").get("idleSeconds").asInt()).isEqualTo(11);
        assertThat(json.get("reportingIntervals").get("onRideSeconds").asInt()).isEqualTo(12);
        assertThat(json.get("reportingIntervals").get("offDutySeconds").asInt()).isEqualTo(13);
        JsonNode hours = json.get("operatingHours");
        assertThat(hours.get("timeZone").asText()).isEqualTo("Africa/Dakar");
        assertThat(hours.get("slots").get(0).get("daysOfWeek").get(1).asText()).isEqualTo("TUESDAY");
        assertThat(hours.get("slots").get(0).get("opensAt").asText()).isEqualTo("06:00");
        assertThat(hours.get("slots").get(0).get("closesAt").asText()).isEqualTo("20:00");
        // Ni les seuils ni la taille de lot ne sont rendus par PositionBatchResult.
        assertThat(json.has("maxBatchSize")).isFalse();
    }
}
