package sn.fidju.account;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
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
 * {@code ApiRoutesDeclareRolesTests.PUBLIC_API_ROUTES}). {@code verifyOtp} n'est pas servie ici.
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
 * Les refus {@code 429} ({@link OtpException}) et les erreurs serveur (échec du fournisseur SMS,
 * {@link OtpSendException}) ne sont jamais mémorisés : la transaction est annulée et un renvoi est traité de nouveau.
 *
 * <p><b>Temps de réponse</b> : un numéro de chauffeur ou du back-office ne reçoit aucun SMS, ce qui rendrait sa réponse
 * plus rapide que celle d'un passager. Si {@link OtpProperties#minResponseTime()} est renseigné, une demande traitée (ou
 * refusée par le fournisseur) dure au moins ce temps, quel que soit le numéro, compté depuis le début de la requête.
 * L'attente a lieu avant que la réponse mémorisée soit visible (sous le verrou d'idempotence) : un appel concurrent de
 * même clé reçoit {@code 409 IDEMPOTENCY_REQUEST_IN_PROGRESS} pendant ce temps, passager ou non. Un rejeu servi depuis
 * la mémoire, un {@code 409} et un {@code 429} n'attendent pas. Sans valeur, aucune attente.
 *
 * <p>Jamais le code ni le numéro complet dans un journal ou un message d'erreur ; les erreurs sont rendues par
 * {@link AccountProblemHandler}.
 */
@RestController
class OtpRequestController {

    static final String REQUESTS = "/api/v1/auth/otp/requests";
    static final String OPERATION = "requestOtp";

    private static final Pattern UUID_FORM =
            Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

    private final OtpService otp;
    private final AccountIdempotency idempotency;
    private final OtpProperties properties;
    private final ObjectMapper mapper;

    OtpRequestController(
            OtpService otp, AccountIdempotency idempotency, OtpProperties properties, ObjectMapper mapper) {
        this.otp = otp;
        this.idempotency = idempotency;
        this.properties = properties;
        this.mapper = mapper;
    }

    /** {@code requestOtp} : {@code 202} et {@link OtpRequestCreated}. */
    @PostMapping(REQUESTS)
    public ResponseEntity<?> requestOtp(
            @RequestHeader(name = AccountIdempotency.HEADER, required = false) String idempotencyKey,
            @RequestBody OtpRequestBody body,
            HttpServletRequest http) {
        long startedAt = System.nanoTime();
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
        // L'attente minimale se fait dans l'opération, sous le verrou d'idempotence : la réponse mémorisée n'est visible
        // (transaction validée, verrou libéré) qu'après le délai, pour un passager comme pour un numéro du personnel.
        // Un appel concurrent de même clé reçoit donc le même 409 dans les deux cas pendant tout ce temps.
        return idempotency.execute(call, () -> {
            try {
                OtpRequestCreated created = otp.request(phone.value(), language);
                awaitMinimumDuration(startedAt);
                return created;
            } catch (OtpSendException e) {
                awaitMinimumDuration(startedAt);
                throw e;
            }
        });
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

    private void awaitMinimumDuration(long startedAtNanos) {
        Duration minimum = properties.minResponseTime();
        if (minimum == null) {
            return;
        }
        long remainingNanos = minimum.toNanos() - (System.nanoTime() - startedAtNanos);
        if (remainingNanos <= 0) {
            return;
        }
        try {
            Thread.sleep(remainingNanos / 1_000_000, (int) (remainingNanos % 1_000_000));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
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
