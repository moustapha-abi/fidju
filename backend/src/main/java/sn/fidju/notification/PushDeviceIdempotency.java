package sn.fidju.notification;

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
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import sn.fidju.shared.IdGenerator;

/**
 * Idempotence de {@code registerPushDevice} et {@code unregisterPushDevice} ({@code Idempotency-Key} obligatoire :
 * appelées depuis les apps mobiles), selon la section « Idempotence » du contrat. Même mécanisme que celui des autres
 * modules ({@code SafetyIdempotency}), propre au module en attendant le mécanisme commun de {@code sn.fidju.shared}
 * (issue #115), avec sa table {@code notification_idempotent_requests} (V35).
 *
 * <p>La clé est rattachée à l'appelant (le {@code sub} du jeton) : la même clé envoyée par un autre appelant est une
 * autre requête. Dans une seule transaction :
 *
 * <ol>
 *   <li>verrou consultatif sur (appelant, clé), pris sans attendre : déjà tenu par une requête de même clé en cours de
 *       traitement, {@code 409 IDEMPOTENCY_REQUEST_IN_PROGRESS} ;
 *   <li>réponse déjà mémorisée pour (appelant, clé) : même empreinte (opération et requête), la réponse mémorisée est
 *       renvoyée telle quelle (même code, même corps) avec l'en-tête {@code Idempotent-Replayed: true}, sans retraiter
 *       la requête ; autre empreinte, {@code 422 IDEMPOTENCY_KEY_REUSED}, rien n'est traité ;
 *   <li>sinon l'opération est traitée ; sa réponse, de succès ou d'erreur métier 4xx ({@link PushDeviceException},
 *       par exemple {@code 409 PUSH_DEVICE_OWNED_BY_ANOTHER_ACCOUNT}), est mémorisée dans la même transaction que ses
 *       écritures. Une autre exception (5xx) annule tout : rien n'est mémorisé, et un renvoi avec la même clé est traité de nouveau.
 * </ol>
 *
 * <p>Seule l'empreinte SHA-256 de la requête est conservée : le jeton push n'est lisible ni dans la table ni dans la
 * réponse mémorisée (l'installation sans son jeton, ou JSON {@code null} pour un retrait). Conservation : 30 jours
 * après la création, puis suppression (ADR 0047, point 6), par {@link PushDeviceIdempotentResponsePurge}.
 */
@Component
class PushDeviceIdempotency {

    static final String REPLAYED_HEADER = "Idempotent-Replayed";

    private static final String TRY_LOCK = "SELECT pg_try_advisory_xact_lock(:lockKey)";

    private static final String FIND = "SELECT request_hash, response_status, response_body"
            + " FROM fidju.notification_idempotent_requests WHERE caller_id = :callerId AND idempotency_key = :key";

    private static final String INSERT = "INSERT INTO fidju.notification_idempotent_requests"
            + " (id, caller_id, idempotency_key, operation, request_hash, response_status, response_body, created_at)"
            + " VALUES (:id, :callerId, :key, :operation, :requestHash, :responseStatus, :responseBody, :createdAt)";

    private final NamedParameterJdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final ObjectMapper mapper;
    private final IdGenerator ids;
    private final Clock clock;

    PushDeviceIdempotency(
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
     * @param operation identifiant de l'opération du contrat ({@code registerPushDevice})
     * @param fingerprint forme canonique de la requête ; deux requêtes de même forme sont la même
     * @param successStatus code HTTP de la réponse de succès
     * @param instance chemin de la requête, pour le champ {@code instance} d'une erreur
     */
    record Call(UUID callerId, UUID key, String operation, String fingerprint, int successStatus, String instance) {

        @Override
        public String toString() {
            // L'empreinte canonique contient le jeton push : jamais dans un journal.
            return "Call[callerId=" + callerId + ", key=" + key + ", operation=" + operation + "]";
        }
    }

    /** Réponse mémorisée. */
    private record Stored(byte[] requestHash, int responseStatus, String responseBody) {}

    /**
     * Traite la requête une seule fois par (appelant, clé).
     *
     * @param action opération ; sa valeur est le corps de la réponse de succès, ou {@code null} (réponse {@code 204} sans
     *     corps)
     */
    ResponseEntity<JsonNode> execute(Call call, Supplier<?> action) {
        byte[] hash = sha256(call.operation() + "\n" + call.fingerprint());
        return transaction.execute(status -> {
            if (!tryLock(lockKey(call.callerId(), call.key()))) {
                return problem(
                        new PushDeviceException(
                                PushDeviceErrorCode.IDEMPOTENCY_REQUEST_IN_PROGRESS,
                                "Une requête de même clé d'idempotence est en cours de traitement : réessayer plus tard."),
                        call.instance());
            }
            Optional<Stored> stored = find(call.callerId(), call.key());
            if (stored.isPresent()) {
                return replay(stored.get(), hash, call);
            }

            JsonNode body;
            int responseStatus;
            try {
                body = mapper.valueToTree(action.get());
                responseStatus = call.successStatus();
            } catch (PushDeviceException e) {
                // Refus métier 4xx : mémorisé avec la clé, comme dans les autres modules (SafetyIdempotency).
                body = mapper.valueToTree(PushDeviceProblems.body(e, call.instance()));
                responseStatus = e.code().httpStatus();
            }
            jdbc.update(INSERT, new MapSqlParameterSource()
                    .addValue("id", ids.newId())
                    .addValue("callerId", call.callerId())
                    .addValue("key", call.key())
                    .addValue("operation", call.operation())
                    .addValue("requestHash", hash, Types.BINARY)
                    .addValue("responseStatus", responseStatus)
                    .addValue("responseBody", body == null ? "null" : body.toString())
                    .addValue(
                            "createdAt",
                            clock.instant().truncatedTo(ChronoUnit.MILLIS).atOffset(ZoneOffset.UTC),
                            Types.TIMESTAMP_WITH_TIMEZONE));
            return responseStatus >= 400
                    ? ResponseEntity.status(responseStatus)
                            .contentType(PushDeviceProblems.contentType(responseStatus))
                            .body(body)
                    : success(responseStatus, body);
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
                    new PushDeviceException(
                            PushDeviceErrorCode.IDEMPOTENCY_KEY_REUSED,
                            "Cette clé d'idempotence a déjà servi pour une autre requête."),
                    call.instance());
        }
        JsonNode body;
        try {
            body = mapper.readTree(stored.responseBody());
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Réponse mémorisée illisible.", e);
        }
        ResponseEntity.BodyBuilder response = ResponseEntity.status(stored.responseStatus())
                .header(REPLAYED_HEADER, "true");
        return withBody(response, stored.responseStatus(), body);
    }

    private static ResponseEntity<JsonNode> success(int status, JsonNode body) {
        return withBody(ResponseEntity.status(status), status, body);
    }

    /** Une réponse {@code 204} ou au corps {@code null} n'a pas de corps ni de type de contenu. */
    private static ResponseEntity<JsonNode> withBody(ResponseEntity.BodyBuilder response, int status, JsonNode body) {
        if (body == null || body.isNull() || status == 204) {
            return response.build();
        }
        return response.contentType(PushDeviceProblems.contentType(status)).body(body);
    }

    private ResponseEntity<JsonNode> problem(PushDeviceException e, String instance) {
        JsonNode body = mapper.valueToTree(PushDeviceProblems.body(e, instance));
        return ResponseEntity.status(e.code().httpStatus())
                .contentType(PushDeviceProblems.contentType(e.code().httpStatus()))
                .body(body);
    }

    /** Clé du verrou consultatif : les 8 premiers octets de l'empreinte SHA-256 de (module, appelant, clé). */
    static long lockKey(UUID callerId, UUID key) {
        byte[] digest = sha256("notification-idempotency:" + callerId + ":" + key);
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
