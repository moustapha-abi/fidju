package sn.fidju.pricing;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import sn.fidju.shared.IdGenerator;

/**
 * Idempotence de {@code createPriceEstimate} ({@code Idempotency-Key} obligatoire), selon la section « Idempotence » du
 * contrat. Même mécanisme que celui du module {@code driver} ({@code ShiftIdempotency}), propre au module en attendant
 * le mécanisme commun de {@code sn.fidju.shared} (issue #115), qui remplacera les deux.
 *
 * <p>La clé est rattachée à l'appelant (le {@code sub} du jeton). Dans une seule transaction :
 *
 * <ol>
 *   <li>verrou consultatif sur (appelant, clé), pris sans attendre : déjà tenu par une requête de même clé en cours de
 *       traitement, {@code 409 IDEMPOTENCY_REQUEST_IN_PROGRESS} ;
 *   <li>réponse déjà mémorisée pour (appelant, clé) : même empreinte (opération et corps), la réponse mémorisée est
 *       renvoyée telle quelle (même code, même corps) avec l'en-tête {@code Idempotent-Replayed: true}, sans retraiter
 *       la requête ; autre empreinte, {@code 422 IDEMPOTENCY_KEY_REUSED}, rien n'est traité ;
 *   <li>sinon l'opération est traitée ; sa réponse, de succès ou d'erreur métier 4xx ({@link PricingException}), est
 *       mémorisée dans la même transaction que ses écritures. Une autre exception (5xx) annule tout : rien n'est
 *       mémorisé, et un renvoi avec la même clé est traité de nouveau.
 * </ol>
 *
 * <p>Les refus {@code IDEMPOTENCY_REQUEST_IN_PROGRESS} et {@code IDEMPOTENCY_KEY_REUSED} ne sont pas mémorisés. Les
 * réponses du module ne contiennent aucun secret. Conservation : 24 heures après la création, puis suppression
 * (ADR 0035, point 3, maintenu par l'ADR 0048, point 6), par {@link PricingIdempotentResponsePurge}.
 *
 * <p>Sert aussi à {@code createPromoCode} et {@code updatePromoCode}, où la clé est facultative : sans clé, rien n'est
 * mémorisé.
 */
@Component
class EstimateIdempotency {

    static final String REPLAYED_HEADER = "Idempotent-Replayed";

    private final PricingIdempotentRequestRepository requests;
    private final TransactionTemplate transaction;
    private final ObjectMapper mapper;
    private final IdGenerator ids;
    private final Clock clock;

    EstimateIdempotency(
            PricingIdempotentRequestRepository requests,
            PlatformTransactionManager transactionManager,
            ObjectMapper mapper,
            IdGenerator ids,
            Clock clock) {
        this.requests = requests;
        this.transaction = new TransactionTemplate(transactionManager);
        this.mapper = mapper;
        this.ids = ids;
        this.clock = clock;
    }

    /**
     * Une requête idempotente.
     *
     * @param operation identifiant de l'opération du contrat ({@code createPriceEstimate})
     * @param fingerprint forme canonique de la requête (corps) ; deux requêtes de même forme sont la même
     * @param successStatus code HTTP de la réponse de succès
     * @param instance chemin de la requête, pour le champ {@code instance} d'une erreur
     */
    record Call(
            UUID callerId, UUID key, String operation, String fingerprint, int successStatus, String instance) {}

    ResponseEntity<JsonNode> execute(Call call, Supplier<?> action) {
        byte[] hash = sha256(call.operation() + "\n" + call.fingerprint());
        return transaction.execute(status -> {
            if (!requests.tryTransactionLock(lockKey(call.callerId(), call.key()))) {
                return problem(
                        PricingException.rejected(
                                PricingErrorCode.IDEMPOTENCY_REQUEST_IN_PROGRESS,
                                "Une requête de même clé d'idempotence est en cours de traitement : réessayer plus tard."),
                        call.instance());
            }
            Optional<PricingIdempotentRequestEntity> stored = requests.findByCallerAndKey(call.callerId(), call.key());
            if (stored.isPresent()) {
                return replay(stored.get(), hash, call.instance());
            }

            int responseStatus;
            JsonNode body;
            try {
                body = mapper.valueToTree(action.get());
                responseStatus = call.successStatus();
            } catch (PricingException e) {
                body = mapper.valueToTree(PricingProblems.body(e, call.instance()));
                responseStatus = e.code().httpStatus();
            }
            requests.save(PricingIdempotentRequestEntity.create(
                    ids.newId(),
                    call.callerId(),
                    call.key(),
                    call.operation(),
                    hash,
                    responseStatus,
                    body.toString(),
                    clock.instant().truncatedTo(ChronoUnit.MILLIS)));
            return ResponseEntity.status(responseStatus)
                    .contentType(PricingProblems.contentType(responseStatus))
                    .body(body);
        });
    }

    private ResponseEntity<JsonNode> replay(PricingIdempotentRequestEntity stored, byte[] hash, String instance) {
        if (!MessageDigest.isEqual(stored.requestHash(), hash)) {
            return problem(
                    PricingException.rejected(
                            PricingErrorCode.IDEMPOTENCY_KEY_REUSED,
                            "Cette clé d'idempotence a déjà servi pour une autre requête."),
                    instance);
        }
        JsonNode body;
        try {
            body = mapper.readTree(stored.responseBody());
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Réponse mémorisée illisible.", e);
        }
        return ResponseEntity.status(stored.responseStatus())
                .contentType(PricingProblems.contentType(stored.responseStatus()))
                .header(REPLAYED_HEADER, "true")
                .body(body);
    }

    private ResponseEntity<JsonNode> problem(PricingException e, String instance) {
        JsonNode body = mapper.valueToTree(PricingProblems.body(e, instance));
        return ResponseEntity.status(e.code().httpStatus())
                .contentType(PricingProblems.contentType(e.code().httpStatus()))
                .body(body);
    }

    /** Clé du verrou consultatif : les 8 premiers octets de l'empreinte SHA-256 de (module, appelant, clé). */
    static long lockKey(UUID callerId, UUID key) {
        byte[] digest = sha256("pricing-idempotency:" + callerId + ":" + key);
        return ByteBuffer.wrap(digest, 0, Long.BYTES).getLong();
    }

    static byte[] sha256(String text) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
