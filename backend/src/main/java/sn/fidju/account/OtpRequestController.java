package sn.fidju.account;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import sn.fidju.shared.Language;
import sn.fidju.shared.PhoneNumber;

/**
 * {@code requestOtp} du contrat ({@code POST /api/v1/auth/otp/requests}, tag {@code account}, L1-ACC-01) : route
 * publique ({@code security: []}, {@code x-roles: []}), sans {@code @PreAuthorize} (voir
 * {@code ApiRoutesDeclareRolesTests.PUBLIC_API_ROUTES}). {@code verifyOtp} est servie par {@link VerifyOtpController}.
 *
 * <p>Ordre : limite par adresse IP (filtre de sécurité, avant tout) ; corps (numéro, langue) ; en-tête
 * {@code Idempotency-Key} ({@code 400 IDEMPOTENCY_KEY_MISSING} si absent, {@code 400 VALIDATION_ERROR} si ce n'est pas un
 * UUID) ; puis, dans {@link AccountIdempotency}, le service ({@link OtpService#request}). Un corps invalide reçoit son
 * refus sans rien mémoriser.
 *
 * <p><b>Idempotence</b> : la clé est rattachée au numéro de téléphone (pas de jeton, donc pas de {@code sub}) : l'appelant
 * mémorisé est un UUID dérivé du numéro ({@link #callerOf}). La réponse {@code 202} ({@link OtpRequestCreated}, sans
 * secret) est mémorisée ; un rejeu avec la même clé et la même demande la renvoie avec {@code Idempotent-Replayed:
 * true}, sans passer par le service : ni code, ni SMS, rien dans la limite par numéro ni dans la limite globale de SMS.
 * Les refus {@code 429} ({@link OtpException}) et les erreurs serveur ne sont jamais mémorisés : la transaction est
 * annulée et un renvoi est traité de nouveau.
 *
 * <p><b>Envoi asynchrone</b> (ADR 0076, décision 1) : la route ne parle jamais au fournisseur SMS. {@code 202} signifie
 * « envoi demandé » : le service enregistre la demande, calcule la réponse (horodatages, avant tout envoi) et publie
 * l'envoi, que {@link OtpSendDispatcher} exécute après la validation de la transaction, hors du fil de la requête. Échec
 * du fournisseur, refus de la politique d'envoi et file pleine ne changent donc pas la réponse : aucune réponse
 * {@code 5xx} liée au fournisseur.
 *
 * <p><b>Temps de réponse</b> : un numéro de chauffeur ou du back-office ne reçoit aucun SMS ; son traitement en base
 * diffère de peu de celui d'un passager. Si {@link OtpProperties#minResponseTime()} est renseigné (2 s, ADR 0078), une
 * demande traitée ou refusée pour une raison propre au numéro ({@link OtpException} : {@code OTP_RESEND_TOO_SOON},
 * {@code OTP_LOCKED}, {@code RATE_LIMITED} par numéro ou global) dure au moins ce temps, quel que soit le numéro, compté
 * depuis le début de la requête. Les refus ne sont pas mémorisés. L'attente a lieu après la validation de la
 * transaction (aucune connexion PostgreSQL tenue), sous un marqueur en mémoire ({@link AccountIdempotency.Hold})
 * consulté avant la réponse mémorisée : un appel concurrent de même clé reçoit {@code 409
 * IDEMPOTENCY_REQUEST_IN_PROGRESS} pendant ce temps, passager ou non. Un rejeu servi depuis la mémoire, un {@code 409}
 * et le {@code 429 RATE_LIMITED} par adresse (filtre, indépendant du rôle) n'attendent pas. Sans valeur, aucune attente.
 * Le fil de la requête reste tenu pendant cette attente (réserve R5, issue #516) : 2 s au lieu de 9 s.
 *
 * <p><b>Métriques</b> : {@code fidju.account.otp.request.duration} (durée de chaque réponse) et {@code
 * fidju.account.otp.request.overrun} (réponses ayant dépassé {@code min-response-time} de plus de {@link
 * #OVERRUN_MARGIN} : la durée trahirait alors le chemin suivi).
 *
 * <p>Jamais le code ni le numéro complet dans un journal ou un message d'erreur ; les erreurs sont rendues par
 * {@link AccountProblemHandler}.
 */
@RestController
class OtpRequestController {

    private static final Logger log = LoggerFactory.getLogger(OtpRequestController.class);

    static final String REQUESTS = "/api/v1/auth/otp/requests";
    static final String OPERATION = "requestOtp";
    static final String METER_DURATION = "fidju.account.otp.request.duration";
    static final String METER_OVERRUN = "fidju.account.otp.request.overrun";

    /** Marge de tolérance (ordonnanceur, GC) au-delà de {@code min-response-time} avant de compter un dépassement. */
    static final Duration OVERRUN_MARGIN = Duration.ofMillis(250);

    private static final Pattern UUID_FORM =
            Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

    private final OtpService otp;
    private final AccountIdempotency idempotency;
    private final OtpProperties properties;
    private final ObjectMapper mapper;
    private final Timer duration;
    private final Counter overrun;

    OtpRequestController(
            OtpService otp,
            AccountIdempotency idempotency,
            OtpProperties properties,
            ObjectMapper mapper,
            MeterRegistry meters) {
        this.otp = otp;
        this.idempotency = idempotency;
        this.properties = properties;
        this.mapper = mapper;
        this.duration = Timer.builder(METER_DURATION)
                .description("Durée des réponses de requestOtp.")
                .publishPercentileHistogram()
                .register(meters);
        this.overrun = Counter.builder(METER_OVERRUN)
                .description("Réponses de requestOtp plus longues que min-response-time (plus la marge).")
                .register(meters);
    }

    /** {@code requestOtp} : {@code 202} et {@link OtpRequestCreated}. */
    @PostMapping(REQUESTS)
    public ResponseEntity<?> requestOtp(
            @RequestHeader(name = AccountIdempotency.HEADER, required = false) String idempotencyKey,
            @RequestBody OtpRequestBody body,
            HttpServletRequest http) {
        long startedAt = System.nanoTime();
        try {
            return serve(idempotencyKey, body, http, startedAt);
        } finally {
            recordDuration(startedAt);
        }
    }

    private void recordDuration(long startedAt) {
        long elapsed = System.nanoTime() - startedAt;
        duration.record(Duration.ofNanos(elapsed));
        Duration minimum = properties.minResponseTime();
        if (minimum != null && elapsed > minimum.plus(OVERRUN_MARGIN).toNanos()) {
            overrun.increment();
            log.warn("Réponse de requestOtp plus longue que min-response-time ({} ms).", Duration.ofNanos(elapsed).toMillis());
        }
    }

    private ResponseEntity<?> serve(String idempotencyKey, OtpRequestBody body, HttpServletRequest http, long startedAt) {
        PhoneNumber phone = body.phone();
        Language language = body.parsedLanguage();
        UUID key = requiredKey(idempotencyKey);

        AccountIdempotency.Call call = new AccountIdempotency.Call(
                callerOf(phone),
                key,
                OPERATION,
                fingerprint(phone, language),
                HttpStatus.ACCEPTED.value(),
                http.getRequestURI());
        // L'attente minimale se fait APRÈS la transaction (connexion rendue au pool, verrou libéré), sous un marqueur en
        // mémoire de AccountIdempotency : un appel concurrent de même clé reçoit le même 409 pendant tout ce temps, pour
        // un passager comme pour un numéro du personnel, sans que l'attente tienne une connexion PostgreSQL.
        Duration minimum = properties.minResponseTime();
        AccountIdempotency.Hold hold = minimum == null ? null : new AccountIdempotency.Hold(minimum, startedAt);
        Supplier<OtpRequestCreated> action = () -> {
            try {
                OtpRequestCreated created = otp.request(phone.value(), language);
                if (hold != null) {
                    hold.due();
                }
                return created;
            } catch (OtpException e) {
                // Refus propre au numéro (délai de renvoi, blocage, limites par numéro et globale) : même attente
                // qu'une réponse servie, mais rien n'est mémorisé.
                if (hold != null) {
                    hold.due();
                }
                throw e;
            }
        };
        return hold == null ? idempotency.execute(call, action) : idempotency.execute(call, action, hold);
    }

    private static UUID requiredKey(String header) {
        if (header == null || header.isBlank()) {
            throw new AccountException(
                    AccountException.Code.IDEMPOTENCY_KEY_MISSING,
                    "L'en-tête " + AccountIdempotency.HEADER + " est obligatoire.");
        }
        if (!UUID_FORM.matcher(header).matches()) {
            throw AccountException.invalid(
                    AccountIdempotency.HEADER, "L'en-tête " + AccountIdempotency.HEADER + " doit être un UUID.");
        }
        return UUID.fromString(header);
    }

    /**
     * Appelant de la clé d'idempotence : un UUID déterminé par le numéro, qui rattache la clé au numéro. Même numéro,
     * même appelant ; deux numéros ne partagent jamais une clé.
     */
    static UUID callerOf(PhoneNumber phone) {
        return UUID.nameUUIDFromBytes((OPERATION + ":" + phone.value()).getBytes(StandardCharsets.UTF_8));
    }

    private String fingerprint(PhoneNumber phone, Language language) {
        Map<String, Object> canonical = new LinkedHashMap<>();
        canonical.put("phoneNumber", phone.value());
        canonical.put("language", language == null ? null : language.code());
        try {
            return mapper.writeValueAsString(canonical);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Empreinte de la requête non calculable.", e);
        }
    }

    /** Corps {@code OtpRequestCreate}. Les champs hors du schéma sont ignorés. */
    record OtpRequestBody(String phoneNumber, String language) {

        PhoneNumber phone() {
            if (!PhoneNumber.isValid(phoneNumber)) {
                throw OtpException.invalidField("phoneNumber", "Numéro attendu au format +221 suivi de 9 chiffres.");
            }
            return PhoneNumber.of(phoneNumber);
        }

        /** Langue du SMS, {@code null} si elle n'est pas précisée. */
        Language parsedLanguage() {
            if (language == null) {
                return null;
            }
            try {
                return Language.fromCode(language);
            } catch (IllegalArgumentException e) {
                throw OtpException.invalidField("language", "Langue attendue : fr ou wo.");
            }
        }

        /** Sans donnée personnelle. */
        @Override
        public String toString() {
            return "OtpRequestBody[***]";
        }
    }
}
