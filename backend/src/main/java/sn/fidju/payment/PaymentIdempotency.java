package sn.fidju.payment;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Types;
import java.time.Clock;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import sn.fidju.shared.IdGenerator;

/**
 * Idempotence des opérations de modification du module ({@code recordCashPayment}, clé obligatoire ;
 * {@code updatePaymentSettings}, clé facultative : sans clé, rien n'est mémorisé), selon la section
 * « Idempotence » du contrat. Même mécanisme que ceux des modules {@code driver} ({@code ShiftIdempotency}) et
 * {@code ride} ({@code RideIdempotency}), propre au module en attendant le mécanisme commun de {@code sn.fidju.shared}
 * (issue #115), qui les remplacera.
 *
 * <p>La clé est rattachée à l'appelant (le {@code sub} du jeton) : la même clé envoyée par un autre appelant est une
 * autre requête. Dans une seule transaction :
 *
 * <ol>
 *   <li>verrou consultatif sur (appelant, clé), pris sans attendre : déjà tenu par une requête de même clé en cours de
 *       traitement, {@code 409 IDEMPOTENCY_REQUEST_IN_PROGRESS} ;
 *   <li>réponse déjà mémorisée pour (appelant, clé) : même empreinte (opération et corps), la réponse mémorisée est
 *       renvoyée telle quelle (même code, même corps) avec l'en-tête {@code Idempotent-Replayed: true}, sans retraiter
 *       la requête ; c'est ce qui évite tout doublon quand la tablette renvoie un encaissement de sa file locale ;
 *       autre empreinte, {@code 422 IDEMPOTENCY_KEY_REUSED}, rien n'est traité ;
 *   <li>sinon l'opération est traitée ; sa réponse, de succès ou d'erreur métier 4xx ({@link PaymentException}), est
 *       mémorisée dans la même transaction que ses écritures. Une autre exception (5xx) annule tout : rien n'est
 *       mémorisé, et un renvoi avec la même clé est traité de nouveau. {@code 429 RATE_LIMITED} n'est jamais mémorisé non
 *       plus.
 * </ol>
 *
 * <p>Exception : le lien de paiement d'{@code initiateMobileMoneyPayment} n'est pas mémorisé, il est relu au rejeu.
 *
 * <p>Seule l'empreinte SHA-256 de la requête est conservée. La réponse mémorisée est l'objet renvoyé : pour
 * {@code recordCashPayment}, le {@code Payment}, qui contient le motif d'écart ; pour {@code updatePaymentSettings},
 * les {@code PaymentSettings} (délai et durée de séjour), sans donnée personnelle. Conservation : 30 jours après la création, puis suppression (ADR 0047, point 6), par
 * {@link PaymentIdempotentResponsePurge}.
 */
@Component
class PaymentIdempotency {

    static final String REPLAYED_HEADER = "Idempotent-Replayed";

    private static final String TRY_LOCK = "SELECT pg_try_advisory_xact_lock(:lockKey)";

    private static final String FIND = "SELECT request_hash, response_status, response_body"
            + " FROM fidju.payment_idempotent_requests WHERE caller_id = :callerId AND idempotency_key = :key";

    private static final String INSERT = "INSERT INTO fidju.payment_idempotent_requests"
            + " (id, caller_id, idempotency_key, operation, request_hash, response_status, response_body, created_at)"
            + " VALUES (:id, :callerId, :key, :operation, :requestHash, :responseStatus, :responseBody, :createdAt)";

    private final NamedParameterJdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final ObjectMapper mapper;
    private final IdGenerator ids;
    private final Clock clock;

    PaymentIdempotency(
            NamedParameterJdbcTemplate jdbc,
            PlatformTransactionManager transactionManager,
            ObjectMapper mapper,
            IdGenerator ids,
            Clock clock) {
        this.jdbc = jdbc;
        this.transaction = new TransactionTemplate(transactionManager);
        this.mapper = mapper;
        this.ids = ids;
        this.clock = clock;
    }

    /**
     * Une requête idempotente.
     *
     * @param operation identifiant de l'opération du contrat ({@code recordCashPayment})
     * @param fingerprint forme canonique de la requête ; deux requêtes de même forme sont la même
     * @param successStatus code HTTP de la réponse de succès
     * @param instance chemin de la requête, pour le champ {@code instance} d'une erreur
     * @param memorised ce qui est mémorisé d'une réponse, pour une valeur qui ne doit pas l'être
     * @param replayed ce qui est rendu d'une réponse mémorisée, pour une valeur à relire au rejeu
     */
    record Call(
            UUID callerId,
            UUID key,
            String operation,
            String fingerprint,
            int successStatus,
            String instance,
            UnaryOperator<JsonNode> memorised,
            UnaryOperator<JsonNode> replayed) {

        /** Réponse mémorisée et rejouée telle quelle. */
        Call(UUID callerId, UUID key, String operation, String fingerprint, int successStatus, String instance) {
            this(callerId, key, operation, fingerprint, successStatus, instance,
                    UnaryOperator.identity(), UnaryOperator.identity());
        }

        @Override
        public String toString() {
            // L'empreinte canonique contient le motif d'écart : jamais dans un journal.
            return "Call[callerId=" + callerId + ", key=" + key + ", operation=" + operation + "]";
        }
    }

    /** Réponse mémorisée. */
    private record Stored(byte[] requestHash, int responseStatus, String responseBody) {}

    ResponseEntity<JsonNode> execute(Call call, Supplier<?> action) {
        byte[] hash = sha256(call.operation() + "\n" + call.fingerprint());
        return transaction.execute(status -> {
            if (!tryLock(lockKey(call.callerId(), call.key()))) {
                return problem(
                        new PaymentException(
                                PaymentErrorCode.IDEMPOTENCY_REQUEST_IN_PROGRESS,
                                "Une requête de même clé d'idempotence est en cours de traitement : réessayer plus tard."),
                        call.instance());
            }
            Optional<Stored> stored = find(call.callerId(), call.key());
            if (stored.isPresent()) {
                return replay(stored.get(), hash, call);
            }

            int responseStatus;
            JsonNode body;
            try {
                body = mapper.valueToTree(action.get());
                responseStatus = call.successStatus();
            } catch (PaymentException e) {
                // 429 : jamais mémorisé (contrat, section « Idempotence »), la transaction est annulée.
                if (e.code() == PaymentErrorCode.RATE_LIMITED) {
                    throw e;
                }
                body = mapper.valueToTree(PaymentProblems.body(e, call.instance()));
                responseStatus = e.code().httpStatus();
            }
            jdbc.update(INSERT, new MapSqlParameterSource()
                    .addValue("id", ids.newId())
                    .addValue("callerId", call.callerId())
                    .addValue("key", call.key())
                    .addValue("operation", call.operation())
                    .addValue("requestHash", hash, Types.BINARY)
                    .addValue("responseStatus", responseStatus)
                    .addValue("responseBody", call.memorised().apply(body.deepCopy()).toString())
                    .addValue(
                            "createdAt",
                            clock.instant().truncatedTo(ChronoUnit.MILLIS).atOffset(ZoneOffset.UTC),
                            Types.TIMESTAMP_WITH_TIMEZONE));
            return ResponseEntity.status(responseStatus)
                    .contentType(PaymentProblems.contentType(responseStatus))
                    .body(body);
        });
    }

    private boolean tryLock(long lockKey) {
        Boolean locked = jdbc.queryForObject(TRY_LOCK, new MapSqlParameterSource("lockKey", lockKey), Boolean.class);
        return Boolean.TRUE.equals(locked);
    }

    private Optional<Stored> find(UUID callerId, UUID key) {
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("callerId", callerId)
                .addValue("key", key);
        return jdbc.query(FIND, parameters, (rs, row) -> new Stored(
                        rs.getBytes("request_hash"), rs.getInt("response_status"), rs.getString("response_body")))
                .stream()
                .findFirst();
    }

    private ResponseEntity<JsonNode> replay(Stored stored, byte[] hash, Call call) {
        if (!MessageDigest.isEqual(stored.requestHash(), hash)) {
            return problem(
                    new PaymentException(
                            PaymentErrorCode.IDEMPOTENCY_KEY_REUSED,
                            "Cette clé d'idempotence a déjà servi pour une autre requête."),
                    call.instance());
        }
        JsonNode body;
        try {
            body = mapper.readTree(stored.responseBody());
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Réponse mémorisée illisible.", e);
        }
        return ResponseEntity.status(stored.responseStatus())
                .contentType(PaymentProblems.contentType(stored.responseStatus()))
                .header(REPLAYED_HEADER, "true")
                .body(call.replayed().apply(body));
    }

    private ResponseEntity<JsonNode> problem(PaymentException e, String instance) {
        JsonNode body = mapper.valueToTree(PaymentProblems.body(e, instance));
        return ResponseEntity.status(e.code().httpStatus())
                .contentType(PaymentProblems.contentType(e.code().httpStatus()))
                .body(body);
    }

    /** Clé du verrou consultatif : les 8 premiers octets de l'empreinte SHA-256 de (module, appelant, clé). */
    static long lockKey(UUID callerId, UUID key) {
        byte[] digest = sha256("payment-idempotency:" + callerId + ":" + key);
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
