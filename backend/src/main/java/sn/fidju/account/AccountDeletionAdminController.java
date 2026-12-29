package sn.fidju.account;

import static sn.fidju.account.StaffUserController.requiredUserId;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import sn.fidju.shared.PhoneNumber;

/**
 * Demandes de suppression reçues hors de l'app et suivi de toutes les demandes (L1-ACC-03) :
 * {@code lookUpPassengerAccount}, {@code listAccountDeletionRequests}, {@code createAccountDeletionRequest} et
 * {@code getAccountDeletionRequest},
 * rôles {@code SUPPORT} et {@code ADMIN} ({@code x-roles}), aussi vérifiés par le filtre de sécurité. Le corps est
 * contrôlé avant la clé d'idempotence, facultative.
 */
@RestController
class AccountDeletionAdminController {

    static final String PATH = "/api/v1/admin/account-deletion-requests";

    static final String LOOKUP_PATH = "/api/v1/admin/passenger-accounts/lookup";

    private static final String SUPPORT_OR_ADMIN = "hasAnyRole('SUPPORT', 'ADMIN')";
    private static final Set<String> STATUSES = Set.of("RECEIVED", "ACCOUNT_DISABLED", "DATA_ERASED", "FAILED");
    private static final Set<String> CHANNELS = Set.of("APP", "EMAIL");
    private static final Pattern UUID_FORM =
            Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");
    /** Motif {@code requestReference} du contrat : ni {@code @} ni espace. */
    private static final Pattern REFERENCE = Pattern.compile("[A-Za-z0-9._#/-]{1,64}");
    /** Année sur quatre chiffres, comme le format {@code date-time} (RFC 3339). */
    private static final Pattern FOUR_DIGIT_YEAR = Pattern.compile("[0-9]{4}-.*");

    private final AccountDeletionService deletions;
    private final AccountDeletionTracking tracking;
    private final AccountIdempotency idempotency;
    private final ObjectMapper mapper;
    private final Clock clock;

    AccountDeletionAdminController(
            AccountDeletionService deletions,
            AccountDeletionTracking tracking,
            AccountIdempotency idempotency,
            ObjectMapper mapper,
            Clock clock) {
        this.deletions = deletions;
        this.tracking = tracking;
        this.idempotency = idempotency;
        this.mapper = mapper;
        this.clock = clock;
    }

    /**
     * {@code lookUpPassengerAccount} : {@code POST} pour que le numéro reste hors de l'adresse. Lecture seule ;
     * {@code Idempotency-Key} n'est pas lu.
     */
    @PostMapping(LOOKUP_PATH)
    @PreAuthorize(SUPPORT_OR_ADMIN)
    public AccountDeletionViews.LookupResult lookUpPassengerAccount(@RequestBody LookupRequest request) {
        UUID authorId = requiredUserId();
        return deletions.lookUpPassenger(request.phone(), authorId);
    }

    @GetMapping(PATH)
    @PreAuthorize(SUPPORT_OR_ADMIN)
    public AccountDeletionViews.RequestPage listAccountDeletionRequests(
            @RequestParam(name = "cursor", required = false) String cursor,
            @RequestParam(name = "limit", required = false) Integer limit,
            @RequestParam(name = "status", required = false) String status,
            @RequestParam(name = "channel", required = false) String channel,
            @RequestParam(name = "overdue", required = false) Boolean overdue) {
        return tracking.list(
                new AccountDeletionRepository.Filter(
                        oneOf("status", status, STATUSES), oneOf("channel", channel, CHANNELS), overdue),
                cursor,
                limit);
    }

    @PostMapping(PATH)
    @PreAuthorize(SUPPORT_OR_ADMIN)
    public ResponseEntity<?> createAccountDeletionRequest(
            @RequestHeader(name = AccountIdempotency.HEADER, required = false) UUID idempotencyKey,
            @RequestBody CreateRequest request,
            HttpServletRequest http) {
        UUID authorId = requiredUserId();
        Role authorRole = staffRole();
        Command command = request.validated(clock.instant());
        if (idempotencyKey == null) {
            return ResponseEntity.status(HttpStatus.CREATED).body(create(command, authorId, authorRole));
        }
        return idempotency.execute(
                new AccountIdempotency.Call(
                        authorId,
                        idempotencyKey,
                        "createAccountDeletionRequest",
                        fingerprint(command),
                        HttpStatus.CREATED.value(),
                        http.getRequestURI()),
                () -> create(command, authorId, authorRole));
    }

    @GetMapping(PATH + "/{deletionRequestId}")
    @PreAuthorize(SUPPORT_OR_ADMIN)
    public AccountDeletionViews.Request getAccountDeletionRequest(
            @PathVariable("deletionRequestId") UUID deletionRequestId) {
        return tracking.get(deletionRequestId);
    }

    private AccountDeletionViews.Request create(Command command, UUID authorId, Role authorRole) {
        return tracking.get(deletions.requestByEmail(
                command.userId(), command.requestReference(), command.receivedAt(), authorId, authorRole));
    }

    private String fingerprint(Command command) {
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("userId", command.userId().toString());
        fields.put("requestReference", command.requestReference());
        fields.put("receivedAt", command.receivedAt().toString());
        try {
            return mapper.writeValueAsString(fields);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Empreinte de la requête non calculable.", e);
        }
    }

    /** Rôle enregistré comme auteur : {@code ADMIN} si l'appelant l'a, sinon {@code SUPPORT}. */
    private static Role staffRole() {
        boolean admin = SecurityContextHolder.getContext().getAuthentication().getAuthorities().stream()
                .anyMatch(authority -> "ROLE_ADMIN".equals(authority.getAuthority()));
        return admin ? Role.ADMIN : Role.SUPPORT;
    }

    private static String oneOf(String name, String value, Set<String> allowed) {
        if (value != null && !allowed.contains(value)) {
            throw AccountException.invalid(name, "Le paramètre " + name + " est invalide.");
        }
        return value;
    }

    /** Corps {@code PassengerAccountLookup}. Les champs hors du schéma sont ignorés. */
    record LookupRequest(String phoneNumber) {

        private PhoneNumber phone() {
            if (!PhoneNumber.isValid(phoneNumber)) {
                throw AccountException.invalid("phoneNumber", "Numéro attendu au format +221 suivi de 9 chiffres.");
            }
            return PhoneNumber.of(phoneNumber);
        }

        /** Sans le numéro. */
        @Override
        public String toString() {
            return "LookupRequest[]";
        }
    }

    /** Corps contrôlé. */
    private record Command(UUID userId, String requestReference, Instant receivedAt) {}

    /** Corps {@code AccountDeletionRequestCreate}. Les champs hors du schéma sont ignorés. */
    record CreateRequest(String userId, String channel, String requestReference, String receivedAt) {

        private Command validated(Instant now) {
            if (userId == null || !UUID_FORM.matcher(userId).matches()) {
                throw AccountException.invalid("userId", "L'identifiant du compte est obligatoire (UUID).");
            }
            if (!"EMAIL".equals(channel)) {
                throw AccountException.invalid("channel", "Le canal doit être EMAIL.");
            }
            if (requestReference == null || !REFERENCE.matcher(requestReference).matches()) {
                throw AccountException.invalid("requestReference",
                        "La référence est obligatoire : 64 caractères au plus, lettres non accentuées, chiffres et"
                                + " . _ # / - seulement.");
            }
            Instant received = instant(receivedAt);
            if (received.isAfter(now)) {
                throw AccountException.invalid("receivedAt", "La date de réception ne peut pas être dans le futur.");
            }
            return new Command(UUID.fromString(userId), requestReference, received);
        }

        private static Instant instant(String value) {
            if (value != null && FOUR_DIGIT_YEAR.matcher(value).matches()) {
                try {
                    return OffsetDateTime.parse(value).toInstant().truncatedTo(ChronoUnit.MILLIS);
                } catch (DateTimeParseException e) {
                    // Refus commun ci-dessous, sans recopier la valeur reçue.
                }
            }
            throw AccountException.invalid("receivedAt", "La date de réception est obligatoire (date et heure UTC).");
        }

        /** Sans la référence ni la valeur reçue. */
        @Override
        public String toString() {
            return "CreateRequest[channel=" + channel + "]";
        }
    }
}
