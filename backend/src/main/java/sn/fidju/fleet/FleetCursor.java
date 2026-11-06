package sn.fidju.fleet;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Base64;
import java.util.UUID;

/**
 * Curseurs opaques des listes paginées (paramètre {@code cursor} du contrat) : la clé du dernier élément de la page,
 * encodée en Base64 URL sans remplissage. Le client ne fait que renvoyer la valeur de {@code nextCursor}.
 *
 * <p>Forme décodée : {@code <sorte>:<identifiant>:<valeur>}, la sorte distinguant les listes ({@code v1} pour les
 * véhicules, avec l'immatriculation ; {@code t1} pour les tablettes, avec la date d'enregistrement ; {@code m1} pour les
 * plans d'entretien, avec le rang d'urgence, les kilomètres restants et la date d'échéance ; {@code r1} pour les
 * entretiens réalisés, avec la date de réalisation ; {@code o1} pour les relevés de kilométrage, avec l'heure du
 * relevé et la clé d'ordre, séparées par {@code |}). Le curseur ne contient ni la description d'un entretien, ni la note d'un relevé, ni IMEI, ni numéro de
 * SIM. Un curseur illisible, trop long ou d'une autre liste est refusé par {@code VALIDATION_ERROR} sur le champ
 * {@code cursor}.
 */
final class FleetCursor {

    /** Longueur maximale du paramètre {@code cursor} ({@code maxLength} du contrat). */
    static final int MAX_LENGTH = 512;

    /** Clé de départ de la première page des véhicules : toute immatriculation, non vide, la suit. */
    static final String FIRST_PLATE = "";
    static final UUID MIN_ID = new UUID(0L, 0L);

    /** Clé de départ de la première page des tablettes, tri décroissant : toute date d'enregistrement la précède. */
    static final Instant LAST_INSTANT = Instant.parse("9999-12-31T23:59:59.999Z");
    static final UUID MAX_ID = new UUID(-1L, -1L);

    private static final String VEHICLE_KIND = "v1";
    private static final String TABLET_KIND = "t1";
    private static final String PLAN_KIND = "m1";
    private static final String RECORD_KIND = "r1";
    private static final String ODOMETER_KIND = "o1";
    private static final int MAX_URGENCY = MaintenanceDueStatus.values().length - 1;
    private static final int UUID_LENGTH = 36;
    private static final int VALUE_START = VEHICLE_KIND.length() + 1 + UUID_LENGTH + 1;

    private FleetCursor() {}

    record VehicleKey(String plateNumber, UUID id) {}

    record TabletKey(Instant createdAt, UUID id) {}

    /**
     * Clé de tri d'un plan d'entretien ({@code listMaintenancePlans}) : rang d'urgence de l'état, kilomètres restants,
     * date d'échéance, identifiant. {@code remainingKm} et {@code dueDate} sont {@code null} quand le plan n'a pas
     * l'échéance correspondante.
     */
    record PlanKey(int urgency, Long remainingKm, LocalDate dueDate, UUID id) {}

    /** Clé de tri d'un entretien réalisé ({@code listMaintenanceRecords}) : date de réalisation, identifiant. */
    record RecordKey(Instant performedAt, UUID id) {}

    /**
     * Clé de tri d'un relevé de kilométrage ({@code listOdometerReadings}) : heure du relevé, clé d'ordre (V25),
     * identifiant.
     */
    record OdometerKey(Instant recordedAt, UUID orderKey, UUID id) {}

    static String vehicle(String plateNumber, UUID id) {
        return encode(VEHICLE_KIND, id, plateNumber);
    }

    static String tablet(Instant createdAt, UUID id) {
        return encode(TABLET_KIND, id, createdAt.toString());
    }

    /** Clé du curseur de véhicules, ou {@code null} pour la première page (curseur absent ou vide). */
    static VehicleKey readVehicle(String cursor) {
        if (cursor == null || cursor.isEmpty()) {
            return null;
        }
        String raw = decode(cursor, VEHICLE_KIND);
        String plate = raw.substring(VALUE_START);
        if (plate.isEmpty() || plate.length() > FleetRules.PLATE_NUMBER_MAX) {
            throw invalid();
        }
        return new VehicleKey(plate, idOf(raw));
    }

    /** Clé du curseur de tablettes, ou {@code null} pour la première page (curseur absent ou vide). */
    static TabletKey readTablet(String cursor) {
        if (cursor == null || cursor.isEmpty()) {
            return null;
        }
        String raw = decode(cursor, TABLET_KIND);
        try {
            return new TabletKey(Instant.parse(raw.substring(VALUE_START)), idOf(raw));
        } catch (DateTimeParseException e) {
            throw invalid();
        }
    }

    static String plan(PlanKey key) {
        String value = key.urgency() + "|" + (key.remainingKm() == null ? "" : key.remainingKm()) + "|"
                + (key.dueDate() == null ? "" : key.dueDate());
        return encode(PLAN_KIND, key.id(), value);
    }

    /** Clé du curseur de plans d'entretien, ou {@code null} pour la première page (curseur absent ou vide). */
    static PlanKey readPlan(String cursor) {
        if (cursor == null || cursor.isEmpty()) {
            return null;
        }
        String raw = decode(cursor, PLAN_KIND);
        String[] parts = raw.substring(VALUE_START).split("\\|", -1);
        if (parts.length != 3) {
            throw invalid();
        }
        try {
            int urgency = Integer.parseInt(parts[0]);
            if (urgency < 0 || urgency > MAX_URGENCY) {
                throw invalid();
            }
            Long remainingKm = parts[1].isEmpty() ? null : Long.valueOf(parts[1]);
            LocalDate dueDate = parts[2].isEmpty() ? null : LocalDate.parse(parts[2]);
            return new PlanKey(urgency, remainingKm, dueDate, idOf(raw));
        } catch (NumberFormatException | DateTimeParseException e) {
            throw invalid();
        }
    }

    static String maintenanceRecord(Instant performedAt, UUID id) {
        return encode(RECORD_KIND, id, performedAt.toString());
    }

    /** Clé du curseur d'entretiens réalisés, ou {@code null} pour la première page (curseur absent ou vide). */
    static RecordKey readMaintenanceRecord(String cursor) {
        if (cursor == null || cursor.isEmpty()) {
            return null;
        }
        String raw = decode(cursor, RECORD_KIND);
        try {
            return new RecordKey(Instant.parse(raw.substring(VALUE_START)), idOf(raw));
        } catch (DateTimeParseException e) {
            throw invalid();
        }
    }

    static String odometerReading(Instant recordedAt, UUID orderKey, UUID id) {
        return encode(ODOMETER_KIND, id, recordedAt + "|" + orderKey);
    }

    /** Clé du curseur de relevés de kilométrage, ou {@code null} pour la première page (curseur absent ou vide). */
    static OdometerKey readOdometerReading(String cursor) {
        if (cursor == null || cursor.isEmpty()) {
            return null;
        }
        String raw = decode(cursor, ODOMETER_KIND);
        String[] parts = raw.substring(VALUE_START).split("\\|", -1);
        if (parts.length != 2) {
            throw invalid();
        }
        try {
            return new OdometerKey(Instant.parse(parts[0]), canonicalUuid(parts[1]), idOf(raw));
        } catch (DateTimeParseException e) {
            throw invalid();
        }
    }

    private static String encode(String kind, UUID id, String value) {
        String raw = kind + ":" + id + ":" + value;
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    private static String decode(String cursor, String kind) {
        if (cursor.length() > MAX_LENGTH) {
            throw invalid();
        }
        String raw;
        try {
            raw = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            throw invalid();
        }
        if (raw.length() < VALUE_START
                || !raw.startsWith(kind + ":")
                || raw.charAt(VALUE_START - 1) != ':') {
            throw invalid();
        }
        return raw;
    }

    private static UUID idOf(String raw) {
        return canonicalUuid(raw.substring(VEHICLE_KIND.length() + 1, VALUE_START - 1));
    }

    private static UUID canonicalUuid(String text) {
        try {
            UUID id = UUID.fromString(text);
            if (!id.toString().equals(text)) {
                throw invalid();
            }
            return id;
        } catch (IllegalArgumentException e) {
            throw invalid();
        }
    }

    private static FleetException invalid() {
        return FleetException.invalid("cursor", "Curseur de pagination invalide : reprendre la liste au début.");
    }
}
