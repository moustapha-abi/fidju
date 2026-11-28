package sn.fidju.account;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import sn.fidju.account.StaffUserRules.DriverProfileInput;
import sn.fidju.account.StaffUserViews.User;
import sn.fidju.account.StaffUserViews.UserPage;

/**
 * Comptes chauffeurs et back-office (tag {@code account} du contrat, L1-ACC-02, partie 2a) : {@code listUsers},
 * {@code createUser}, {@code getUser}, {@code updateUser}, {@code deactivateUser} et {@code activateUser}, rôle
 * {@code ADMIN} seulement ({@code x-roles}). Le rôle est aussi vérifié par
 * le filtre de sécurité, avant toute lecture de la requête. Les erreurs sont rendues par {@link AccountProblemHandler}.
 *
 * <p>{@code Idempotency-Key} est facultatif sur {@code createUser}, {@code updateUser}, {@code deactivateUser} et
 * {@code activateUser} :
 * présent, la réponse (succès ou refus métier) est mémorisée par {@link AccountIdempotency} ; pas un UUID,
 * {@code 400 VALIDATION_ERROR}. Le corps est contrôlé avant la clé : un corps invalide reçoit son refus sans rien
 * mémoriser.
 */
@RestController
class StaffUserController {

    /** {@code x-roles} des opérations. */
    static final String ADMIN_ONLY = "hasRole('ADMIN')";

    static final String USERS = "/api/v1/admin/users";
    private static final String USER = USERS + "/{userId}";

    private static final Pattern UUID_FORM =
            Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

    private final StaffUserService users;
    private final StaffUserUpdateService updates;
    private final AccountIdempotency idempotency;
    private final ObjectMapper mapper;

    StaffUserController(
            StaffUserService users,
            StaffUserUpdateService updates,
            AccountIdempotency idempotency,
            ObjectMapper mapper) {
        this.users = users;
        this.updates = updates;
        this.idempotency = idempotency;
        this.mapper = mapper;
    }

    /** {@code listUsers} : date de création décroissante ; les passagers ne sont pas listés. */
    @GetMapping(USERS)
    @PreAuthorize(ADMIN_ONLY)
    public UserPage listUsers(
            @RequestParam(name = "cursor", required = false) String cursor,
            @RequestParam(name = "limit", required = false) Integer limit,
            @RequestParam(name = "role", required = false) String role,
            @RequestParam(name = "enabled", required = false) Boolean enabled) {
        return users.list(StaffUserRules.roleFilter(role).orElse(null), enabled, cursor, limit);
    }

    /** {@code createUser} : 201 et le compte (schéma {@code User}). */
    @PostMapping(USERS)
    @PreAuthorize(ADMIN_ONLY)
    public ResponseEntity<?> createUser(
            @RequestHeader(name = AccountIdempotency.HEADER, required = false) UUID idempotencyKey,
            @RequestBody CreateRequest request,
            HttpServletRequest http) {
        UUID authorId = requiredUserId();
        NewStaffUser user = request.toNewUser();
        if (idempotencyKey == null) {
            return ResponseEntity.status(HttpStatus.CREATED).body(users.create(user, authorId));
        }
        return idempotency.execute(
                new AccountIdempotency.Call(
                        authorId,
                        idempotencyKey,
                        "createUser",
                        canonical(user),
                        HttpStatus.CREATED.value(),
                        http.getRequestURI()),
                () -> users.create(user, authorId));
    }

    /**
     * {@code getUser} : chaque réponse {@code 200} est journalisée avec le {@code sub} de l'appelant, le compte consulté et
     * l'heure ({@link StaffUserService#get}).
     */
    @GetMapping(USER)
    @PreAuthorize(ADMIN_ONLY)
    public User getUser(@PathVariable("userId") UUID userId) {
        return users.get(userId, requiredUserId());
    }

    /**
     * {@code updateUser} : 200 et le compte modifié (schéma {@code User}) ; seuls les champs présents sont modifiés
     * ({@link StaffUserUpdateService#update}). Le corps est lu comme un arbre JSON pour distinguer un champ absent d'un
     * champ nul ({@code "email": null} efface le courriel) ; il est contrôlé avant la clé d'idempotence. Avec une clé,
     * l'empreinte mémorisée porte le compte visé et les champs présents avec leurs valeurs.
     */
    @PatchMapping(USER)
    @PreAuthorize(ADMIN_ONLY)
    public ResponseEntity<?> updateUser(
            @PathVariable("userId") UUID userId,
            @RequestHeader(name = AccountIdempotency.HEADER, required = false) UUID idempotencyKey,
            @RequestBody JsonNode body,
            HttpServletRequest http) {
        UUID authorId = requiredUserId();
        StaffUserUpdate update = StaffUserRules.userUpdate(body);
        if (idempotencyKey == null) {
            return ResponseEntity.ok(updates.update(userId, update, authorId));
        }
        Map<String, Object> fingerprint = new LinkedHashMap<>();
        fingerprint.put("userId", userId.toString());
        fingerprint.put("update", update.fingerprint());
        return idempotency.execute(
                new AccountIdempotency.Call(
                        authorId,
                        idempotencyKey,
                        "updateUser",
                        json(fingerprint),
                        HttpStatus.OK.value(),
                        http.getRequestURI()),
                () -> updates.update(userId, update, authorId));
    }

    /**
     * {@code deactivateUser} : 200 et le compte désactivé (schéma {@code User}) ; {@code 409 RIDE_IN_PROGRESS} pour un
     * chauffeur en course ({@link StaffUserService#deactivate}). Un échec de Keycloak donne une erreur serveur non
     * mémorisée, le compte restant inactif dans le cœur ; le renvoi achève la désactivation.
     */
    @PostMapping(USER + "/deactivate")
    @PreAuthorize(ADMIN_ONLY)
    public ResponseEntity<?> deactivateUser(
            @PathVariable("userId") UUID userId,
            @RequestHeader(name = AccountIdempotency.HEADER, required = false) UUID idempotencyKey,
            HttpServletRequest http) {
        UUID authorId = requiredUserId();
        return enabledChange("deactivateUser", userId, idempotencyKey, http, () -> users.deactivate(userId, authorId));
    }

    /** {@code activateUser} : 200 et le compte réactivé (schéma {@code User}). */
    @PostMapping(USER + "/activate")
    @PreAuthorize(ADMIN_ONLY)
    public ResponseEntity<?> activateUser(
            @PathVariable("userId") UUID userId,
            @RequestHeader(name = AccountIdempotency.HEADER, required = false) UUID idempotencyKey,
            HttpServletRequest http) {
        UUID authorId = requiredUserId();
        return enabledChange("activateUser", userId, idempotencyKey, http, () -> users.activate(userId, authorId));
    }

    /**
     * Désactivation ou réactivation, sans corps : avec une clé {@code Idempotency-Key}, l'empreinte mémorisée est le
     * compte visé ; la même clé rejouée pour un autre compte reçoit {@code 422 IDEMPOTENCY_KEY_REUSED}.
     */
    private ResponseEntity<?> enabledChange(
            String operation, UUID userId, UUID idempotencyKey, HttpServletRequest http, Supplier<User> action) {
        if (idempotencyKey == null) {
            return ResponseEntity.ok(action.get());
        }
        return idempotency.execute(
                new AccountIdempotency.Call(
                        requiredUserId(),
                        idempotencyKey,
                        operation,
                        userId.toString(),
                        HttpStatus.OK.value(),
                        http.getRequestURI()),
                action);
    }

    private String canonical(NewStaffUser user) {
        return json(user.fingerprint());
    }

    private String json(Object fingerprint) {
        try {
            return mapper.writeValueAsString(fingerprint);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Empreinte de la requête non calculable.", e);
        }
    }

    /**
     * {@code sub} du jeton de l'administrateur, qui doit être un UUID ; sinon refus rendu {@code 403 FORBIDDEN} par la
     * sécurité du cœur, sans recopier le {@code sub} reçu (même règle que les autres modules, C79).
     */
    static UUID requiredUserId() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof Jwt jwt) {
            String subject = jwt.getSubject();
            if (subject != null && UUID_FORM.matcher(subject).matches()) {
                return UUID.fromString(subject);
            }
        }
        throw new AccessDeniedException("Appelant non identifié.");
    }

    /** Corps {@code UserCreate}. Les champs hors du schéma sont ignorés. */
    record CreateRequest(
            String phoneNumber,
            String email,
            String firstName,
            String lastName,
            String language,
            List<String> roles,
            DriverProfileRequest driverProfile) {

        NewStaffUser toNewUser() {
            return StaffUserRules.newUser(
                    phoneNumber,
                    email,
                    firstName,
                    lastName,
                    language,
                    roles,
                    driverProfile == null
                            ? null
                            : new DriverProfileInput(driverProfile.employeeNumber(), driverProfile.licenseNumber()));
        }

        /** Sans donnée personnelle. */
        @Override
        public String toString() {
            return "CreateRequest[roles=" + roles + "]";
        }
    }

    /** Corps {@code DriverProfile}. */
    record DriverProfileRequest(String employeeNumber, String licenseNumber) {

        @Override
        public String toString() {
            return "DriverProfileRequest[***]";
        }
    }
}
