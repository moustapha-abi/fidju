package sn.fidju.tracking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.DayOfWeek;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Règles de saisie des paramètres de suivi, reprises du schéma {@code TrackingSettings}, sans base ni Spring. Les
 * valeurs sont celles du test, pas des valeurs de départ du produit.
 */
class TrackingSettingsRulesTests {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static final String INTERVALS = "{\"idleSeconds\":11,\"onRideSeconds\":12,\"offDutySeconds\":13}";
    private static final String HOURS = "{\"timeZone\":\"Africa/Dakar\",\"slots\":["
            + "{\"daysOfWeek\":[\"MONDAY\",\"FRIDAY\"],\"opensAt\":\"06:00\",\"closesAt\":\"22:30\"}]}";

    private static JsonNode json(String text) {
        try {
            return MAPPER.readTree(text);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** Corps complet valide dont un champ est remplacé ({@code null} : le champ est omis). */
    private static JsonNode[] fields(String intervals, String hours, String threshold, String silent, String batch) {
        return new JsonNode[] {
            intervals == null ? null : json(intervals),
            hours == null ? null : json(hours),
            threshold == null ? null : json(threshold),
            silent == null ? null : json(silent),
            batch == null ? null : json(batch)
        };
    }

    private static TrackingSettings parse(JsonNode[] f) {
        return TrackingSettingsRules.settings(f[0], f[1], f[2], f[3], f[4]);
    }

    @Test
    void aCompleteBodyIsReadAsWritten() {
        TrackingSettings settings = parse(fields(INTERVALS, HOURS, "14", "15", "16"));

        assertThat(settings.reportingIntervals().idleSeconds()).isEqualTo(11);
        assertThat(settings.reportingIntervals().onRideSeconds()).isEqualTo(12);
        assertThat(settings.reportingIntervals().offDutySeconds()).isEqualTo(13);
        assertThat(settings.operatingHours().timeZone()).isEqualTo("Africa/Dakar");
        assertThat(settings.operatingHours().slots()).hasSize(1);
        assertThat(settings.operatingHours().slots().get(0).daysOfWeek())
                .containsExactly(DayOfWeek.MONDAY, DayOfWeek.FRIDAY);
        assertThat(settings.operatingHours().slots().get(0).opensAt()).isEqualTo("06:00");
        assertThat(settings.operatingHours().slots().get(0).closesAt()).isEqualTo("22:30");
        assertThat(settings.offDutyMovementThresholdMeters()).isEqualTo(14);
        assertThat(settings.silentTabletThresholdSeconds()).isEqualTo(15);
        assertThat(settings.maxBatchSize()).isEqualTo(16);
    }

    /** Le contrat ne fixe ni borne haute ni ordre entre cadences ; une fermeture avant l'ouverture passe minuit. */
    @Test
    void noUpperBoundNoOrderBetweenIntervalsAndOvernightSlotsAreAccepted() {
        String intervals = "{\"idleSeconds\":2147483647,\"onRideSeconds\":1,\"offDutySeconds\":2147483647}";
        String hours = "{\"timeZone\":\"Africa/Dakar\",\"slots\":["
                + "{\"daysOfWeek\":[\"SATURDAY\",\"SUNDAY\",\"MONDAY\",\"TUESDAY\",\"WEDNESDAY\",\"THURSDAY\",\"FRIDAY\"],"
                + "\"opensAt\":\"22:00\",\"closesAt\":\"04:00\"},"
                + "{\"daysOfWeek\":[\"MONDAY\"],\"opensAt\":\"00:00\",\"closesAt\":\"23:59\"},"
                + "{\"daysOfWeek\":[\"MONDAY\"],\"opensAt\":\"00:00\",\"closesAt\":\"23:59\"}]}";

        TrackingSettings settings = parse(fields(intervals, hours, "2147483647", "1", "2147483647"));

        assertThat(settings.reportingIntervals().idleSeconds()).isEqualTo(Integer.MAX_VALUE);
        assertThat(settings.reportingIntervals().onRideSeconds()).isEqualTo(1);
        assertThat(settings.operatingHours().slots()).hasSize(3);
        assertThat(settings.operatingHours().slots().get(0).daysOfWeek()).hasSize(7);
        assertThat(settings.maxBatchSize()).isEqualTo(Integer.MAX_VALUE);
    }

    static Stream<Arguments> invalidBodies() {
        String oneSlot = "{\"daysOfWeek\":[\"MONDAY\"],\"opensAt\":\"06:00\",\"closesAt\":\"22:00\"}";
        return Stream.of(
                // Champ absent ou null.
                Arguments.of(fields(null, HOURS, "14", "15", "16"), "reportingIntervals"),
                Arguments.of(fields("null", HOURS, "14", "15", "16"), "reportingIntervals"),
                Arguments.of(fields(INTERVALS, null, "14", "15", "16"), "operatingHours"),
                Arguments.of(fields(INTERVALS, "null", "14", "15", "16"), "operatingHours"),
                Arguments.of(fields(INTERVALS, HOURS, null, "15", "16"), "offDutyMovementThresholdMeters"),
                Arguments.of(fields(INTERVALS, HOURS, "null", "15", "16"), "offDutyMovementThresholdMeters"),
                Arguments.of(fields(INTERVALS, HOURS, "14", null, "16"), "silentTabletThresholdSeconds"),
                Arguments.of(fields(INTERVALS, HOURS, "14", "null", "16"), "silentTabletThresholdSeconds"),
                Arguments.of(fields(INTERVALS, HOURS, "14", "15", null), "maxBatchSize"),
                Arguments.of(fields(INTERVALS, HOURS, "14", "15", "null"), "maxBatchSize"),
                // Cadences : absente, null, inférieure à 1, pas un entier.
                Arguments.of(
                        fields("{\"onRideSeconds\":12,\"offDutySeconds\":13}", HOURS, "14", "15", "16"),
                        "reportingIntervals.idleSeconds"),
                Arguments.of(
                        fields("{\"idleSeconds\":null,\"onRideSeconds\":12,\"offDutySeconds\":13}", HOURS, "14", "15", "16"),
                        "reportingIntervals.idleSeconds"),
                Arguments.of(
                        fields("{\"idleSeconds\":11,\"offDutySeconds\":13}", HOURS, "14", "15", "16"),
                        "reportingIntervals.onRideSeconds"),
                Arguments.of(
                        fields("{\"idleSeconds\":11,\"onRideSeconds\":0,\"offDutySeconds\":13}", HOURS, "14", "15", "16"),
                        "reportingIntervals.onRideSeconds"),
                Arguments.of(
                        fields("{\"idleSeconds\":11,\"onRideSeconds\":12}", HOURS, "14", "15", "16"),
                        "reportingIntervals.offDutySeconds"),
                Arguments.of(
                        fields("{\"idleSeconds\":11,\"onRideSeconds\":12,\"offDutySeconds\":-3}", HOURS, "14", "15", "16"),
                        "reportingIntervals.offDutySeconds"),
                Arguments.of(
                        fields("{\"idleSeconds\":1.5,\"onRideSeconds\":12,\"offDutySeconds\":13}", HOURS, "14", "15", "16"),
                        "reportingIntervals.idleSeconds"),
                Arguments.of(
                        fields("{\"idleSeconds\":\"11\",\"onRideSeconds\":12,\"offDutySeconds\":13}", HOURS, "14", "15", "16"),
                        "reportingIntervals.idleSeconds"),
                Arguments.of(fields("[]", HOURS, "14", "15", "16"), "reportingIntervals"),
                // Entiers : inférieur à 1, hors int32, décimal, texte.
                Arguments.of(fields(INTERVALS, HOURS, "0", "15", "16"), "offDutyMovementThresholdMeters"),
                Arguments.of(fields(INTERVALS, HOURS, "14", "-1", "16"), "silentTabletThresholdSeconds"),
                Arguments.of(fields(INTERVALS, HOURS, "14", "15", "0"), "maxBatchSize"),
                Arguments.of(fields(INTERVALS, HOURS, "14", "15", "2147483648"), "maxBatchSize"),
                Arguments.of(fields(INTERVALS, HOURS, "14.5", "15", "16"), "offDutyMovementThresholdMeters"),
                Arguments.of(fields(INTERVALS, HOURS, "14", "\"15\"", "16"), "silentTabletThresholdSeconds"),
                // Heures d'ouverture : fuseau.
                Arguments.of(
                        fields(INTERVALS, "{\"slots\":[" + oneSlot + "]}", "14", "15", "16"), "operatingHours.timeZone"),
                Arguments.of(
                        fields(INTERVALS, "{\"timeZone\":\"UTC\",\"slots\":[" + oneSlot + "]}", "14", "15", "16"),
                        "operatingHours.timeZone"),
                Arguments.of(
                        fields(INTERVALS, "{\"timeZone\":\"africa/dakar\",\"slots\":[" + oneSlot + "]}", "14", "15", "16"),
                        "operatingHours.timeZone"),
                Arguments.of(
                        fields(INTERVALS, "{\"timeZone\":null,\"slots\":[" + oneSlot + "]}", "14", "15", "16"),
                        "operatingHours.timeZone"),
                // Plages : absentes, vides, pas une liste.
                Arguments.of(fields(INTERVALS, "{\"timeZone\":\"Africa/Dakar\"}", "14", "15", "16"), "operatingHours.slots"),
                Arguments.of(
                        fields(INTERVALS, "{\"timeZone\":\"Africa/Dakar\",\"slots\":[]}", "14", "15", "16"),
                        "operatingHours.slots"),
                Arguments.of(
                        fields(INTERVALS, "{\"timeZone\":\"Africa/Dakar\",\"slots\":null}", "14", "15", "16"),
                        "operatingHours.slots"),
                Arguments.of(
                        fields(INTERVALS, "{\"timeZone\":\"Africa/Dakar\",\"slots\":{}}", "14", "15", "16"),
                        "operatingHours.slots"),
                Arguments.of(
                        fields(INTERVALS, "{\"timeZone\":\"Africa/Dakar\",\"slots\":[1]}", "14", "15", "16"),
                        "operatingHours.slots[0]"),
                // Jours : absents, vides, doublon, inconnu, casse.
                Arguments.of(
                        fields(INTERVALS, hoursWith("{\"opensAt\":\"06:00\",\"closesAt\":\"22:00\"}"), "14", "15", "16"),
                        "operatingHours.slots[0].daysOfWeek"),
                Arguments.of(
                        fields(INTERVALS, hoursWith(slot("[]", "06:00", "22:00")), "14", "15", "16"),
                        "operatingHours.slots[0].daysOfWeek"),
                Arguments.of(
                        fields(INTERVALS, hoursWith(slot("[\"MONDAY\",\"TUESDAY\",\"MONDAY\"]", "06:00", "22:00")),
                                "14", "15", "16"),
                        "operatingHours.slots[0].daysOfWeek"),
                Arguments.of(
                        fields(INTERVALS, hoursWith(slot("[\"MONDAY\",\"FUNDAY\"]", "06:00", "22:00")), "14", "15", "16"),
                        "operatingHours.slots[0].daysOfWeek[1]"),
                Arguments.of(
                        fields(INTERVALS, hoursWith(slot("[\"monday\"]", "06:00", "22:00")), "14", "15", "16"),
                        "operatingHours.slots[0].daysOfWeek[0]"),
                Arguments.of(
                        fields(INTERVALS, hoursWith(slot("[1]", "06:00", "22:00")), "14", "15", "16"),
                        "operatingHours.slots[0].daysOfWeek[0]"),
                // Heures : absente, format, valeurs hors plage ; la deuxième plage est désignée par son rang.
                Arguments.of(
                        fields(INTERVALS, hoursWith("{\"daysOfWeek\":[\"MONDAY\"],\"closesAt\":\"22:00\"}"),
                                "14", "15", "16"),
                        "operatingHours.slots[0].opensAt"),
                Arguments.of(
                        fields(INTERVALS, hoursWith(slot("[\"MONDAY\"]", "6:00", "22:00")), "14", "15", "16"),
                        "operatingHours.slots[0].opensAt"),
                Arguments.of(
                        fields(INTERVALS, hoursWith(slot("[\"MONDAY\"]", "24:00", "22:00")), "14", "15", "16"),
                        "operatingHours.slots[0].opensAt"),
                Arguments.of(
                        fields(INTERVALS, hoursWith(slot("[\"MONDAY\"]", "06:00", "22:60")), "14", "15", "16"),
                        "operatingHours.slots[0].closesAt"),
                Arguments.of(
                        fields(INTERVALS, hoursWith(slot("[\"MONDAY\"]", "06:00", "22:00:00")), "14", "15", "16"),
                        "operatingHours.slots[0].closesAt"),
                Arguments.of(
                        fields(INTERVALS, hoursWith(slot("[\"MONDAY\"]", "06:00", "22h00")), "14", "15", "16"),
                        "operatingHours.slots[0].closesAt"),
                Arguments.of(
                        fields(INTERVALS,
                                hoursWith(slot("[\"MONDAY\"]", "06:00", "22:00"), slot("[\"TUESDAY\"]", "06:00", "25:00")),
                                "14", "15", "16"),
                        "operatingHours.slots[1].closesAt"));
    }

    private static String slot(String days, String opensAt, String closesAt) {
        return "{\"daysOfWeek\":" + days + ",\"opensAt\":\"" + opensAt + "\",\"closesAt\":\"" + closesAt + "\"}";
    }

    private static String hoursWith(String... slots) {
        return "{\"timeZone\":\"Africa/Dakar\",\"slots\":[" + String.join(",", slots) + "]}";
    }

    @ParameterizedTest(name = "{1}")
    @MethodSource("invalidBodies")
    void anInvalidBodyIsRefusedWithTheFieldInCause(JsonNode[] body, String field) {
        assertThatThrownBy(() -> parse(body)).isInstanceOfSatisfying(PositionException.class, e -> {
            assertThat(e.code()).isEqualTo(PositionErrorCode.VALIDATION_ERROR);
            assertThat(e.field()).isEqualTo(field);
        });
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"0", "-1", "2147483648", "1.0", "\"1\"", "true", "null"})
    void aNumberOutsideTheContractIsRefused(String value) {
        assertThatThrownBy(() -> parse(fields(INTERVALS, HOURS, value, "15", "16")))
                .isInstanceOf(PositionException.class);
    }

    @Test
    void theFingerprintDistinguishesEveryValue() {
        TrackingSettings base = parse(fields(INTERVALS, HOURS, "14", "15", "16"));
        List<TrackingSettings> others = List.of(
                parse(fields(INTERVALS.replace("11", "21"), HOURS, "14", "15", "16")),
                parse(fields(INTERVALS.replace("12", "22"), HOURS, "14", "15", "16")),
                parse(fields(INTERVALS.replace("13", "23"), HOURS, "14", "15", "16")),
                parse(fields(INTERVALS, HOURS.replace("06:00", "07:00"), "14", "15", "16")),
                parse(fields(INTERVALS, HOURS.replace("22:30", "22:31"), "14", "15", "16")),
                parse(fields(INTERVALS, HOURS.replace("FRIDAY", "SUNDAY"), "14", "15", "16")),
                parse(fields(INTERVALS, HOURS, "24", "15", "16")),
                parse(fields(INTERVALS, HOURS, "14", "25", "16")),
                parse(fields(INTERVALS, HOURS, "14", "15", "26")));

        assertThat(TrackingSettingsRules.fingerprint(base))
                .isEqualTo(TrackingSettingsRules.fingerprint(parse(fields(INTERVALS, HOURS, "14", "15", "16"))));
        for (TrackingSettings other : others) {
            assertThat(TrackingSettingsRules.fingerprint(other)).isNotEqualTo(TrackingSettingsRules.fingerprint(base));
        }
    }
}
