package sn.fidju.driver;

import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonMappingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import sn.fidju.driver.PlannedShiftJournal.Author;
import sn.fidju.driver.PlannedShiftService.NewPlannedShift;
import sn.fidju.driver.PlannedShiftService.PlannedShiftChanges;
import sn.fidju.driver.PlannedShiftService.PlannedShiftFilter;
import sn.fidju.driver.PlannedShiftViews.PlannedShift;
import sn.fidju.driver.PlannedShiftViews.PlannedShiftPage;

/**
 * Routes du planning des services (tag {@code driver} du contrat, L1-DRV-04) : {@code listPlannedShifts},
 * {@code createPlannedShift}, {@code getPlannedShift}, {@code updatePlannedShift}, {@code cancelPlannedShift}
 * (rôles {@code FLEET_MANAGER} et {@code ADMIN}) et {@code listMyPlannedShifts} (rôle {@code DRIVER}). Les rôles
 * reprennent l'extension {@code x-roles} de chaque opération. Les erreurs sont rendues par {@link DriverProblemHandler}.
 *
 * <p>{@code Idempotency-Key} est facultatif sur les trois écritures (rôles du back-office) : présent, la réponse (succès
 * ou refus métier) est mémorisée par {@link ShiftIdempotency} et un renvoi de la même requête n'écrit rien de plus ; pas
 * un UUID, {@code 400 VALIDATION_ERROR}. Les corps sont contrôlés avant la clé : un corps invalide reçoit
 * {@code 400 VALIDATION_ERROR} sans rien mémoriser. Pour {@code updatePlannedShift}, un créneau qui n'est plus à venir
 * reçoit {@code 409 PLANNED_SHIFT_NOT_EDITABLE} avant tout refus du corps (contrat 3.1.0, ADR 0038).
 */
@RestController
class PlannedShiftController {

    /** {@code x-roles} des cinq opérations du back-office. */
    static final String MANAGE_ROLES = "hasAnyRole('FLEET_MANAGER', 'ADMIN')";

    private static final String PLANNED_SHIFTS = "/api/v1/planned-shifts";
    private static final String PLANNED_SHIFT = PLANNED_SHIFTS + "/{plannedShiftId}";

    /** Même texte que {@link DriverProblemHandler} pour un corps absent ou illisible. */
    private static final String UNREADABLE_BODY = "Corps de requête absent ou illisible : un objet JSON est attendu.";

    private final PlannedShiftService plannedShifts;
    private final ShiftIdempotency idempotency;
    private final ObjectMapper mapper;

    PlannedShiftController(PlannedShiftService plannedShifts, ShiftIdempotency idempotency, ObjectMapper mapper) {
        this.plannedShifts = plannedShifts;
        this.idempotency = idempotency;
        this.mapper = mapper;
    }

    /** {@code listPlannedShifts} : début de créneau croissant (schéma {@code PlannedShiftPage}). */
    @GetMapping(PLANNED_SHIFTS)
    @PreAuthorize(MANAGE_ROLES)
    public PlannedShiftPage listPlannedShifts(
            @RequestParam(name = "cursor", required = false) String cursor,
            @RequestParam(name = "limit", required = false) Integer limit,
            @RequestParam(name = "driverId", required = false) UUID driverId,
            @RequestParam(name = "vehicleId", required = false) UUID vehicleId,
            @RequestParam(name = "status", required = false) PlannedShiftStatus status,
            @RequestParam(name = "from", required = false) Instant from,
            @RequestParam(name = "to", required = false) Instant to) {
        PlannedShiftFilter filter = new PlannedShiftFilter(
                driverId, vehicleId, status, ShiftRules.truncated(from), ShiftRules.truncated(to));
        return plannedShifts.list(filter, cursor, limit);
    }

    /** {@code createPlannedShift} : 201 et le créneau (schéma {@code PlannedShift}). */
    @PostMapping(PLANNED_SHIFTS)
    @PreAuthorize(MANAGE_ROLES)
    public ResponseEntity<?> createPlannedShift(
            @RequestHeader(name = ShiftController.IDEMPOTENCY_KEY, required = false) UUID idempotencyKey,
            @RequestBody CreateRequest request,
            HttpServletRequest http) {
        Author author = author();
        NewPlannedShift newPlannedShift = request.toNewPlannedShift();
        Map<String, Object> fingerprint = new LinkedHashMap<>();
        fingerprint.put("driverId", newPlannedShift.driverId());
        fingerprint.put("vehicleId", newPlannedShift.vehicleId());
        fingerprint.put("startsAt", newPlannedShift.startsAt().toString());
        fingerprint.put("endsAt", newPlannedShift.endsAt().toString());
        fingerprint.put("note", newPlannedShift.note());
        return execute(
                idempotencyKey,
                author,
                "createPlannedShift",
                fingerprint,
                HttpStatus.CREATED,
                http,
                () -> plannedShifts.create(newPlannedShift, author));
    }

    /** {@code getPlannedShift}. */
    @GetMapping(PLANNED_SHIFT)
    @PreAuthorize(MANAGE_ROLES)
    public PlannedShift getPlannedShift(@PathVariable("plannedShiftId") UUID plannedShiftId) {
        return plannedShifts.get(plannedShiftId);
    }

    /** {@code updatePlannedShift} : 200 et le créneau ; seuls les champs présents sont modifiés. */
    @PatchMapping(PLANNED_SHIFT)
    @PreAuthorize(MANAGE_ROLES)
    public ResponseEntity<?> updatePlannedShift(
            @PathVariable("plannedShiftId") UUID plannedShiftId,
            @RequestHeader(name = ShiftController.IDEMPOTENCY_KEY, required = false) UUID idempotencyKey,
            @RequestBody(required = false) JsonNode body,
            HttpServletRequest http) {
        Author author = author();
        PlannedShiftChanges changes = changes(plannedShiftId, body);
        Map<String, Object> fingerprint = new LinkedHashMap<>();
        fingerprint.put("plannedShiftId", plannedShiftId);
        if (changes.driverId() != null) {
            fingerprint.put("driverId", changes.driverId());
        }
        if (changes.vehicleId() != null) {
            fingerprint.put("vehicleId", changes.vehicleId());
        }
        if (changes.startsAt() != null) {
            fingerprint.put("startsAt", changes.startsAt().toString());
        }
        if (changes.endsAt() != null) {
            fingerprint.put("endsAt", changes.endsAt().toString());
        }
        if (changes.noteSent()) {
            fingerprint.put("note", changes.note());
        }
        return execute(
                idempotencyKey,
                author,
                "updatePlannedShift",
                fingerprint,
                HttpStatus.OK,
                http,
                () -> plannedShifts.update(plannedShiftId, changes, author));
    }

    /** {@code cancelPlannedShift} : 200 et le créneau annulé. */
    @PostMapping(PLANNED_SHIFT + "/cancel")
    @PreAuthorize(MANAGE_ROLES)
    public ResponseEntity<?> cancelPlannedShift(
            @PathVariable("plannedShiftId") UUID plannedShiftId,
            @RequestHeader(name = ShiftController.IDEMPOTENCY_KEY, required = false) UUID idempotencyKey,
            HttpServletRequest http) {
        Author author = author();
        Map<String, Object> fingerprint = new LinkedHashMap<>();
        fingerprint.put("plannedShiftId", plannedShiftId);
        return execute(
                idempotencyKey,
                author,
                "cancelPlannedShift",
                fingerprint,
                HttpStatus.OK,
                http,
                () -> plannedShifts.cancel(plannedShiftId, author));
    }

    /** {@code listMyPlannedShifts} : créneaux du chauffeur connecté, sans les annulés, début croissant. */
    @GetMapping("/api/v1/driver/planned-shifts")
    @PreAuthorize(ShiftController.DRIVER_ROLE)
    public PlannedShiftPage listMyPlannedShifts(
            @RequestParam(name = "cursor", required = false) String cursor,
            @RequestParam(name = "limit", required = false) Integer limit,
            @RequestParam(name = "from", required = false) Instant from,
            @RequestParam(name = "to", required = false) Instant to) {
        UUID driverId = DriverActor.requiredUserId();
        return plannedShifts.listForDriver(
                driverId, ShiftRules.truncated(from), ShiftRules.truncated(to), cursor, limit);
    }

    /**
     * Corps {@code PlannedShiftUpdate} lu et contrôlé. Le contrat fait passer {@code 409 PLANNED_SHIFT_NOT_EDITABLE}
     * avant le corps : un corps absent, d'un type invalide ou refusé n'est rendu en {@code 400 VALIDATION_ERROR}
     * qu'après ce contrôle ({@link PlannedShiftService#requireUpcoming(UUID)}). Un corps valide est contrôlé par le
     * service, sous verrou, si bien que le renvoi d'une requête déjà traitée reçoit toujours sa réponse mémorisée.
     */
    private PlannedShiftChanges changes(UUID plannedShiftId, JsonNode body) {
        try {
            return read(body).toChanges();
        } catch (DriverException e) {
            plannedShifts.requireUpcoming(plannedShiftId);
            throw e;
        }
    }

    private UpdateRequest read(JsonNode body) {
        if (body == null || !body.isObject()) {
            throw DriverException.invalid(null, UNREADABLE_BODY);
        }
        try {
            return mapper.treeToValue(body, UpdateRequest.class);
        } catch (JsonMappingException e) {
            String field = DriverProblemHandler.path(e);
            throw field == null
                    ? DriverException.invalid(null, UNREADABLE_BODY)
                    : DriverException.invalid(field, "Le champ " + field + " n'a pas le type attendu.");
        } catch (JsonProcessingException e) {
            throw DriverException.invalid(null, UNREADABLE_BODY);
        }
    }

    /**
     * Écriture avec ou sans clé d'idempotence. Sans clé, l'opération est traitée dans sa propre transaction et ses
     * refus sont rendus par {@link DriverProblemHandler}.
     */
    private ResponseEntity<?> execute(
            UUID idempotencyKey,
            Author author,
            String operation,
            Map<String, Object> fingerprint,
            HttpStatus successStatus,
            HttpServletRequest http,
            Supplier<PlannedShift> action) {
        if (idempotencyKey == null) {
            return ResponseEntity.status(successStatus).body(action.get());
        }
        return idempotency.execute(
                new ShiftIdempotency.Call(
                        author.userId(),
                        idempotencyKey,
                        operation,
                        canonical(fingerprint),
                        successStatus.value(),
                        http.getRequestURI()),
                action);
    }

    private String canonical(Map<String, Object> fingerprint) {
        try {
            return mapper.writeValueAsString(fingerprint);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Empreinte de la requête non calculable.", e);
        }
    }

    /** Auteur de l'écriture : {@code sub} du jeton (un UUID, sinon {@code 403}) et rôle du back-office. */
    private static Author author() {
        UUID userId = DriverActor.requiredUserId();
        return new Author(userId, PlannedShiftAuthorRole.of(DriverActor.currentAuthorities()));
    }

    /** Corps {@code PlannedShiftCreate}. Un identifiant de créneau imposé dans le corps est ignoré. */
    record CreateRequest(UUID driverId, UUID vehicleId, Instant startsAt, Instant endsAt, String note) {

        NewPlannedShift toNewPlannedShift() {
            UUID driver = PlannedShiftRules.required("driverId", driverId);
            UUID vehicle = PlannedShiftRules.required("vehicleId", vehicleId);
            Instant start = ShiftRules.truncated(PlannedShiftRules.required("startsAt", startsAt));
            Instant end = ShiftRules.truncated(PlannedShiftRules.required("endsAt", endsAt));
            PlannedShiftRules.requirePeriod(start, end, "endsAt");
            return new NewPlannedShift(driver, vehicle, start, end, PlannedShiftRules.note(note));
        }
    }

    /**
     * Corps {@code PlannedShiftUpdate} ({@code minProperties: 1}). Chaque champ retient s'il était présent, pour
     * distinguer un champ absent (inchangé) d'une note à {@code null} (effacée) ; les autres champs n'admettent pas
     * {@code null}. Les champs hors du schéma sont ignorés.
     */
    static final class UpdateRequest {

        private boolean hasDriverId;
        private boolean hasVehicleId;
        private boolean hasStartsAt;
        private boolean hasEndsAt;
        private boolean hasNote;
        private UUID driverId;
        private UUID vehicleId;
        private Instant startsAt;
        private Instant endsAt;
        private String note;

        @JsonSetter("driverId")
        void driverId(UUID value) {
            hasDriverId = true;
            driverId = value;
        }

        @JsonSetter("vehicleId")
        void vehicleId(UUID value) {
            hasVehicleId = true;
            vehicleId = value;
        }

        @JsonSetter("startsAt")
        void startsAt(Instant value) {
            hasStartsAt = true;
            startsAt = value;
        }

        @JsonSetter("endsAt")
        void endsAt(Instant value) {
            hasEndsAt = true;
            endsAt = value;
        }

        @JsonSetter("note")
        void note(String value) {
            hasNote = true;
            note = value;
        }

        PlannedShiftChanges toChanges() {
            if (!(hasDriverId || hasVehicleId || hasStartsAt || hasEndsAt || hasNote)) {
                throw DriverException.invalid(null, "Aucun champ à modifier.");
            }
            UUID driver = hasDriverId ? PlannedShiftRules.required("driverId", driverId) : null;
            UUID vehicle = hasVehicleId ? PlannedShiftRules.required("vehicleId", vehicleId) : null;
            Instant start = hasStartsAt ? ShiftRules.truncated(PlannedShiftRules.required("startsAt", startsAt)) : null;
            Instant end = hasEndsAt ? ShiftRules.truncated(PlannedShiftRules.required("endsAt", endsAt)) : null;
            if (start != null && end != null) {
                PlannedShiftRules.requirePeriod(start, end, "endsAt");
            }
            return new PlannedShiftChanges(driver, vehicle, start, end, hasNote, PlannedShiftRules.note(note));
        }
    }
}
