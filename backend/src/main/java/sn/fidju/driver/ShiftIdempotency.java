package sn.fidju.driver;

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
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import sn.fidju.shared.IdGenerator;

/**
 * Idempotence des opérations du module ({@code openShift}, {@code closeShift} et écritures du back-office), selon la
 * section « Idempotence » du contrat. Aucun mécanisme commun n'existe encore dans {@code sn.fidju.shared}
 * ({@code evenements-modules.md}, règle 9) : celui-ci est propre au module et a vocation à être remplacé par le
 * mécanisme commun.
 *
 * <p>La clé est rattachée à l'appelant (le {@code sub} du jeton). Dans une seule transaction :
 *
 * <ol>
 *   <li>verrou consultatif sur (appelant, clé), pris sans attendre : déjà tenu par une requête de même clé en cours de
 *       traitement, {@code 409 IDEMPOTENCY_REQUEST_IN_PROGRESS} ;
 *   <li>réponse déjà mémorisée pour (appelant, clé) : même empreinte (opération et corps), la réponse mémorisée est
 *       renvoyée telle quelle (même code, même corps) avec l'en-tête {@code Idempotent-Replayed: true}, sans retraiter
 *       la requête ; autre empreinte, {@code 422 IDEMPOTENCY_KEY_REUSED}, rien n'est traité ;
 *   <li>sinon l'opération est traitée ; sa réponse, de succès ou d'erreur métier 4xx ({@link DriverException}), est
 *       mémorisée dans la même transaction que ses écritures. Une autre exception (5xx) annule tout : rien n'est
 *       mémorisé, et un renvoi avec la même clé est traité de nouveau.
 * </ol>
 *
 * <p>Les refus {@code IDEMPOTENCY_REQUEST_IN_PROGRESS} et {@code IDEMPOTENCY_KEY_REUSED} ne sont pas mémorisés. Les
 * réponses du module ne contiennent aucun secret ; celles du planning portent la note libre et les noms du chauffeur
 * et de l'auteur. Conservation : 30 jours après la création, puis suppression (ADR 0047, point 6 ; issue #238), par
 * {@link DriverIdempotentResponsePurge}.
 */
@Component
class ShiftIdempotency {

    static final String REPLAYED_HEADER = "Idempotent-Replayed";

    private final IdempotentRequestRepository requests;
    private final TransactionTemplate transaction;
    private final ObjectMapper mapper;
    private final IdGenerator ids;
    private final Clock clock;

    ShiftIdempotency(
            IdempotentRequestRepository requests,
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
     * @param operation identifiant de l'opération du contrat ({@code openShift}, {@code closeShift})
     * @param fingerprint forme canonique de la requête (chemin et corps) ; deux requêtes de même forme sont la même
     * @param successStatus code HTTP de la réponse de succès
     * @param instance chemin de la requête, pour le champ {@code instance} d'une erreur
     */
    record Call(
            UUID callerId, UUID key, String operation, String fingerprint, int successStatus, String instance) {}

    /**
     * Protection du corps mémorisé, pour une réponse qui porte une donnée chiffrée au repos (numéro d'une pièce du
     * dossier chauffeur) : {@code seal} avant l'écriture, {@code open} au rejeu.
     */
    interface BodyProtection {

        String seal(String body);

        String open(String stored);
    }

    private static final BodyProtection CLEAR = new BodyProtection() {
        @Override
        public String seal(String body) {
            return body;
        }

        @Override
        public String open(String stored) {
            return stored;
        }
    };

    /** @param action opération ; sa valeur est le corps du succès, {@code null} pour une réponse {@code 204}. */
    ResponseEntity<JsonNode> execute(Call call, Supplier<?> action) {
        return execute(call, action, CLEAR);
    }

    ResponseEntity<JsonNode> execute(Call call, Supplier<?> action, BodyProtection protection) {
        byte[] hash = sha256(call.operation() + "\n" + call.fingerprint());
        return transaction.execute(status -> {
            if (!requests.tryTransactionLock(lockKey(call.callerId(), call.key()))) {
                return problem(
                        new DriverException(
                                DriverErrorCode.IDEMPOTENCY_REQUEST_IN_PROGRESS,
                                "Une requête de même clé d'idempotence est en cours de traitement : réessayer plus tard."),
                        call.instance());
            }
            Optional<IdempotentRequestEntity> stored = requests.findByCallerAndKey(call.callerId(), call.key());
            if (stored.isPresent()) {
                return replay(stored.get(), hash, call.instance(), protection);
            }

            int responseStatus;
            JsonNode body;
            try {
                body = mapper.valueToTree(action.get());
                responseStatus = call.successStatus();
            } catch (DriverException e) {
                body = mapper.valueToTree(DriverProblems.body(e, call.instance()));
                responseStatus = e.code().httpStatus();
            }
            requests.save(IdempotentRequestEntity.create(
                    ids.newId(),
                    call.callerId(),
                    call.key(),
                    call.operation(),
                    hash,
                    responseStatus,
                    protection.seal(body == null ? "null" : body.toString()),
                    clock.instant().truncatedTo(ChronoUnit.MILLIS)));
            return response(ResponseEntity.status(responseStatus), responseStatus, body);
        });
    }

    private ResponseEntity<JsonNode> replay(
            IdempotentRequestEntity stored, byte[] hash, String instance, BodyProtection protection) {
        if (!MessageDigest.isEqual(stored.requestHash(), hash)) {
            return problem(
                    new DriverException(
                            DriverErrorCode.IDEMPOTENCY_KEY_REUSED,
                            "Cette clé d'idempotence a déjà servi pour une autre requête."),
                    instance);
        }
        JsonNode body;
        try {
            body = mapper.readTree(protection.open(stored.responseBody()));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Réponse mémorisée illisible.", e);
        }
        return response(
                ResponseEntity.status(stored.responseStatus()).header(REPLAYED_HEADER, "true"),
                stored.responseStatus(),
                body);
    }

    /** Une réponse {@code 204} n'a ni corps ni type de contenu. */
    private static ResponseEntity<JsonNode> response(ResponseEntity.BodyBuilder response, int status, JsonNode body) {
        if (status == HttpStatus.NO_CONTENT.value()) {
            return response.build();
        }
        return response.contentType(DriverProblems.contentType(status)).body(body);
    }

    private ResponseEntity<JsonNode> problem(DriverException e, String instance) {
        JsonNode body = mapper.valueToTree(DriverProblems.body(e, instance));
        return ResponseEntity.status(e.code().httpStatus())
                .contentType(DriverProblems.contentType(e.code().httpStatus()))
                .body(body);
    }

    /** Clé du verrou consultatif : les 8 premiers octets de l'empreinte SHA-256 de (module, appelant, clé). */
    static long lockKey(UUID callerId, UUID key) {
        byte[] digest = sha256("driver-idempotency:" + callerId + ":" + key);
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
