package sn.fidju.tracking;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.DayOfWeek;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import sn.fidju.tracking.TrackingSettings.OperatingHours;
import sn.fidju.tracking.TrackingSettings.ReportingIntervals;
import sn.fidju.tracking.TrackingSettings.Slot;

/**
 * Règles de saisie des paramètres de suivi, reprises à la lettre du schéma {@code TrackingSettings} du contrat 3.18.0
 * et de la description de {@code updateTrackingSettings} :
 *
 * <ul>
 *   <li>les cinq valeurs sont obligatoires à chaque requête ({@code reportingIntervals}, {@code operatingHours},
 *       {@code offDutyMovementThresholdMeters}, {@code silentTabletThresholdSeconds}, {@code maxBatchSize}) : champ
 *       absent ou {@code null} refusé ;
 *   <li>chaque entier est un entier JSON de 1 à 2 147 483 647 (int32) ;
 *   <li>{@code operatingHours.timeZone} vaut exactement {@code Africa/Dakar} ; {@code slots} compte au moins une
 *       plage ; chaque plage a au moins un jour ({@code daysOfWeek}, noms anglais en majuscules, sans doublon) et deux
 *       heures {@code opensAt} et {@code closesAt} au format {@code HH:MM} (00:00 à 23:59).
 * </ul>
 *
 * <p>Le contrat ne fixe aucune borne haute, aucun ordre entre les cadences, aucune relation entre {@code opensAt} et
 * {@code closesAt} (une fermeture antérieure à l'ouverture passe minuit) et aucun contrôle de chevauchement entre
 * plages : le cœur n'en invente aucun. Aucune valeur n'est fixée par le code.
 *
 * <p>Tout refus est un {@code 400 VALIDATION_ERROR} dont le texte est fixe. Le champ en cause se lit dans
 * {@code errors[0].field}, en notation pointée ({@code operatingHours.slots[1].opensAt}). Les contrôles se font dans
 * l'ordre du schéma ; le premier refus est rendu.
 */
final class TrackingSettingsRules {

    static final String REPORTING_INTERVALS = "reportingIntervals";
    static final String OPERATING_HOURS = "operatingHours";
    static final String OFF_DUTY_THRESHOLD = "offDutyMovementThresholdMeters";
    static final String SILENT_TABLET_THRESHOLD = "silentTabletThresholdSeconds";
    static final String MAX_BATCH_SIZE = "maxBatchSize";

    /** Seul fuseau admis par le contrat ({@code OperatingHours.timeZone}, constante du schéma). */
    static final String TIME_ZONE = "Africa/Dakar";

    /** Minimum de chaque entier du schéma. */
    static final int MINIMUM = 1;

    /** {@code LocalTime} du contrat : {@code HH:MM}, 24 h. */
    private static final Pattern LOCAL_TIME = Pattern.compile("^([01][0-9]|2[0-3]):[0-5][0-9]$");

    private TrackingSettingsRules() {}

    /**
     * Saisie lue telle qu'elle est écrite dans le corps JSON, sans conversion ni arrondi. Les valeurs absentes sont
     * {@code null}.
     *
     * @throws PositionException {@code VALIDATION_ERROR} avec le nom du champ en cause
     */
    static TrackingSettings settings(
            JsonNode reportingIntervals,
            JsonNode operatingHours,
            JsonNode offDutyMovementThresholdMeters,
            JsonNode silentTabletThresholdSeconds,
            JsonNode maxBatchSize) {
        ReportingIntervals intervals = reportingIntervals(reportingIntervals);
        OperatingHours hours = operatingHours(operatingHours);
        int offDutyThreshold = integer(offDutyMovementThresholdMeters, OFF_DUTY_THRESHOLD);
        int silentThreshold = integer(silentTabletThresholdSeconds, SILENT_TABLET_THRESHOLD);
        int batchSize = integer(maxBatchSize, MAX_BATCH_SIZE);
        return new TrackingSettings(intervals, hours, offDutyThreshold, silentThreshold, batchSize);
    }

    /** Forme canonique de la requête pour l'empreinte d'idempotence (hachée, jamais écrite ni journalisée). */
    static String fingerprint(TrackingSettings settings) {
        StringBuilder text = new StringBuilder();
        ReportingIntervals intervals = settings.reportingIntervals();
        text.append("intervals=")
                .append(intervals.idleSeconds())
                .append(',')
                .append(intervals.onRideSeconds())
                .append(',')
                .append(intervals.offDutySeconds());
        text.append("|zone=").append(settings.operatingHours().timeZone());
        for (Slot slot : settings.operatingHours().slots()) {
            text.append("|slot=")
                    .append(String.join(",", slot.daysOfWeek().stream().map(DayOfWeek::name).toList()))
                    .append('@')
                    .append(slot.opensAt())
                    .append('-')
                    .append(slot.closesAt());
        }
        text.append("|offDutyMovementThresholdMeters=").append(settings.offDutyMovementThresholdMeters());
        text.append("|silentTabletThresholdSeconds=").append(settings.silentTabletThresholdSeconds());
        text.append("|maxBatchSize=").append(settings.maxBatchSize());
        return text.toString();
    }

    private static ReportingIntervals reportingIntervals(JsonNode value) {
        requireObject(value, REPORTING_INTERVALS);
        int idle = integer(value.get("idleSeconds"), REPORTING_INTERVALS + ".idleSeconds");
        int onRide = integer(value.get("onRideSeconds"), REPORTING_INTERVALS + ".onRideSeconds");
        int offDuty = integer(value.get("offDutySeconds"), REPORTING_INTERVALS + ".offDutySeconds");
        return new ReportingIntervals(idle, onRide, offDuty);
    }

    /** Lecture des heures d'ouverture ; sert aussi à relire celles de la base (même contrôle des deux côtés). */
    static OperatingHours operatingHours(JsonNode value) {
        requireObject(value, OPERATING_HOURS);
        JsonNode zone = value.get("timeZone");
        String zonePath = OPERATING_HOURS + ".timeZone";
        if (isAbsent(zone)) {
            throw PositionException.invalid(zonePath, "Le champ " + zonePath + " est obligatoire.");
        }
        if (!zone.isTextual() || !TIME_ZONE.equals(zone.textValue())) {
            throw PositionException.invalid(zonePath, "Le champ " + zonePath + " doit valoir " + TIME_ZONE + ".");
        }
        JsonNode slots = value.get("slots");
        String slotsPath = OPERATING_HOURS + ".slots";
        if (isAbsent(slots)) {
            throw PositionException.invalid(slotsPath, "Le champ " + slotsPath + " est obligatoire.");
        }
        if (!slots.isArray() || slots.isEmpty()) {
            throw PositionException.invalid(slotsPath, "Le champ " + slotsPath + " doit porter au moins une plage.");
        }
        List<Slot> parsed = new ArrayList<>();
        for (int index = 0; index < slots.size(); index++) {
            parsed.add(slot(slots.get(index), slotsPath + "[" + index + "]"));
        }
        return new OperatingHours(TIME_ZONE, List.copyOf(parsed));
    }

    private static Slot slot(JsonNode value, String path) {
        requireObject(value, path);
        List<DayOfWeek> days = days(value.get("daysOfWeek"), path + ".daysOfWeek");
        String opensAt = localTime(value.get("opensAt"), path + ".opensAt");
        String closesAt = localTime(value.get("closesAt"), path + ".closesAt");
        return new Slot(days, opensAt, closesAt);
    }

    private static List<DayOfWeek> days(JsonNode value, String path) {
        if (isAbsent(value)) {
            throw PositionException.invalid(path, "Le champ " + path + " est obligatoire.");
        }
        if (!value.isArray() || value.isEmpty()) {
            throw PositionException.invalid(path, "Le champ " + path + " doit porter au moins un jour.");
        }
        Set<DayOfWeek> seen = EnumSet.noneOf(DayOfWeek.class);
        List<DayOfWeek> days = new ArrayList<>();
        for (int index = 0; index < value.size(); index++) {
            JsonNode element = value.get(index);
            DayOfWeek day = element.isTextual() ? dayOf(element.textValue()) : null;
            if (day == null) {
                throw PositionException.invalid(
                        path + "[" + index + "]",
                        "Chaque jour doit être l'un de MONDAY, TUESDAY, WEDNESDAY, THURSDAY, FRIDAY, SATURDAY, SUNDAY.");
            }
            if (!seen.add(day)) {
                throw PositionException.invalid(path, "Le champ " + path + " ne doit pas répéter un jour.");
            }
            days.add(day);
        }
        return List.copyOf(days);
    }

    private static DayOfWeek dayOf(String name) {
        for (DayOfWeek day : DayOfWeek.values()) {
            if (day.name().equals(name)) {
                return day;
            }
        }
        return null;
    }

    private static String localTime(JsonNode value, String path) {
        if (isAbsent(value)) {
            throw PositionException.invalid(path, "Le champ " + path + " est obligatoire.");
        }
        if (!value.isTextual() || !LOCAL_TIME.matcher(value.textValue()).matches()) {
            throw PositionException.invalid(path, "Le champ " + path + " doit être une heure au format HH:MM.");
        }
        return value.textValue();
    }

    private static int integer(JsonNode value, String path) {
        if (isAbsent(value)) {
            throw PositionException.invalid(path, "Le champ " + path + " est obligatoire.");
        }
        if (!value.isIntegralNumber() || !value.canConvertToInt() || value.intValue() < MINIMUM) {
            throw PositionException.invalid(path, "Le champ " + path + " doit être un nombre entier, au moins 1.");
        }
        return value.intValue();
    }

    private static void requireObject(JsonNode value, String path) {
        if (isAbsent(value)) {
            throw PositionException.invalid(path, "Le champ " + path + " est obligatoire.");
        }
        if (!value.isObject()) {
            throw PositionException.invalid(path, "Le champ " + path + " doit être un objet.");
        }
    }

    private static boolean isAbsent(JsonNode value) {
        return value == null || value.isNull() || value.isMissingNode();
    }
}
