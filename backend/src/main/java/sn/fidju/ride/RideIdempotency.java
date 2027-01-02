package sn.fidju.ride;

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
 * Idempotence des opérations de modification du module ({@code createHailedRide}, {@code createPassengerRide},
 * {@code cancelRide},
 * {@code markRideArrived}, {@code startRide} et {@code completeRide}, clé obligatoire ; {@code createOperatorRide}, clé
 * facultative : voir {@link #executeWithoutKey}), selon la section « Idempotence » du contrat. Même mécanisme que celui du module {@code driver} ({@code ShiftIdempotency}), propre au
 * module en attendant le mécanisme commun de {@code sn.fidju.shared} (issue #115), qui remplacera les deux.
 *
 * <p>La clé est rattachée à l'appelant (le {@code sub} du jeton) : la même clé envoyée par un autre appelant est une
 * autre requête. Dans une seule transaction :
 *
 * <ol>
 *   <li>verrou consultatif sur (appelant, clé), pris sans attendre : déjà tenu par une requête de même clé en cours de
 *       traitement, {@code 409 IDEMPOTENCY_REQUEST_IN_PROGRESS} ;
 *   <li>réponse déjà mémorisée pour (appelant, clé) : même empreinte (opération et corps), la réponse mémorisée est
 *       renvoyée telle quelle (même code, même corps) avec l'en-tête {@code Idempotent-Replayed: true}, sans retraiter
 *       la requête ; autre empreinte, {@code 422 IDEMPOTENCY_KEY_REUSED}, rien n'est traité ;
 *   <li>sinon l'opération est traitée ; sa réponse, de succès ou d'erreur métier 4xx ({@link RideException}), est
 *       mémorisée dans la même transaction que ses écritures. Une autre exception (5xx) annule tout : rien n'est
 *       mémorisé, et un renvoi avec la même clé est traité de nouveau.
 * </ol>
 *
 * <p>Le rejeu d'une réponse de succès peut être adapté à l'état actuel ({@link Call#onReplay}) : le rejeu de
 * {@code markRideArrived}, {@code startRide}, {@code setRideDropoff} ou {@code completeRide} ne redonne jamais le numéro du client au chauffeur
 * si la course n'est plus {@code ACCEPTEE} ou {@code SUR_PLACE} (ADR 0019).
 *
 * <p>Seule l'empreinte SHA-256 de la requête est conservée. La réponse mémorisée est l'objet {@code Ride} renvoyé, qui
 * contient le départ et l'arrivée de la course, et pour une course saisie par l'opérateur le numéro et le nom du
 * client, et pour une annulation le motif. Pour {@code createRideShareLink}, c'est l'objet {@code RideShareLink}, dont le
 * jeton et l'{@code url} sont retirés après l'échéance du lien ({@link RideShareLinkResponseErasure}).
 * Conservation : 30 jours après la création, puis suppression (ADR 0047, point 6), par {@link RideIdempotentResponsePurge}.
 */
@Component
class RideIdempotency {

    static final String REPLAYED_HEADER = "Idempotent-Replayed";

    private static final String TRY_LOCK = "SELECT pg_try_advisory_xact_lock(:lockKey)";

    private static final String FIND = "SELECT request_hash, response_status, response_body"
            + " FROM fidju.ride_idempotent_requests WHERE caller_id = :callerId AND idempotency_key = :key";

    private static final String INSERT = "INSERT INTO fidju.ride_idempotent_requests"
            + " (id, caller_id, idempotency_key, operation, request_hash, response_status, response_body, created_at)"
            + " VALUES (:id, :callerId, :key, :operation, :requestHash, :responseStatus, :responseBody, :createdAt)";

    private final NamedParameterJdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final ObjectMapper mapper;
    private final IdGenerator ids;
    private final Clock clock;

    RideIdempotency(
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
     * @param operation identifiant de l'opération du contrat ({@code createHailedRide}, {@code cancelRide}…)
     * @param fingerprint forme canonique de la requête ; deux requêtes de même forme sont la même
     * @param successStatus code HTTP de la réponse de succès
     * @param instance chemin de la requête, pour le champ {@code instance} d'une erreur
     * @param onReplay appliqué au corps d'une réponse de succès mémorisée avant de la rejouer, dans la transaction du
     *     rejeu ({@code markRideArrived}, {@code startRide}, {@code setRideDropoff}, {@code completeRide} : périmètre actuel de l'appelant
     *     revérifié, puis retrait du numéro du client selon le statut actuel de la course, ADR 0019) ; une
     *     {@link RideException} levée ici est rendue comme refus, sans être mémorisée ; identité pour les autres opérations
     */
    record Call(
            UUID callerId,
            UUID key,
            String operation,
            String fingerprint,
            int successStatus,
            String instance,
            UnaryOperator<JsonNode> onReplay) {

        /** Requête dont la réponse mémorisée est rejouée telle quelle. */
        Call(UUID callerId, UUID key, String operation, String fingerprint, int successStatus, String instance) {
            this(callerId, key, operation, fingerprint, successStatus, instance, UnaryOperator.identity());
        }

        @Override
        public String toString() {
            // L'empreinte canonique contient des coordonnées : jamais dans un journal.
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
                        new RideException(
                                RideErrorCode.IDEMPOTENCY_REQUEST_IN_PROGRESS,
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
            } catch (RideRateLimitedException e) {
                // 429 : jamais mémorisé ; la transaction est annulée et le même renvoi sera traité de nouveau.
                throw e;
            } catch (RideException e) {
                body = mapper.valueToTree(RideProblems.body(e, call.instance()));
                responseStatus = e.code().httpStatus();
            }
            jdbc.update(INSERT, new MapSqlParameterSource()
                    .addValue("id", ids.newId())
                    .addValue("callerId", call.callerId())
                    .addValue("key", call.key())
                    .addValue("operation", call.operation())
                    .addValue("requestHash", hash, Types.BINARY)
                    .addValue("responseStatus", responseStatus)
                    .addValue("responseBody", body.toString())
                    .addValue(
                            "createdAt",
                            clock.instant().truncatedTo(ChronoUnit.MILLIS).atOffset(ZoneOffset.UTC),
                            Types.TIMESTAMP_WITH_TIMEZONE));
            return ResponseEntity.status(responseStatus)
                    .contentType(RideProblems.contentType(responseStatus))
                    .body(body);
        });
    }

    /**
     * Requête sans clé {@code Idempotency-Key}, sur une opération où elle est facultative ({@code createOperatorRide}) :
     * traitée dans une transaction, sans rien mémoriser. Comme pour une requête avec clé, un refus métier
     * ({@link RideException}) est rendu dans la même transaction, qui n'a rien écrit avant ses contrôles.
     */
    ResponseEntity<JsonNode> executeWithoutKey(int successStatus, String instance, Supplier<?> action) {
        return transaction.execute(status -> {
            try {
                JsonNode body = mapper.valueToTree(action.get());
                return ResponseEntity.status(successStatus)
                        .contentType(RideProblems.contentType(successStatus))
                        .body(body);
            } catch (RideException e) {
                return problem(e, instance);
            }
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
        String instance = call.instance();
        if (!MessageDigest.isEqual(stored.requestHash(), hash)) {
            return problem(
                    new RideException(
                            RideErrorCode.IDEMPOTENCY_KEY_REUSED,
                            "Cette clé d'idempotence a déjà servi pour une autre requête."),
                    instance);
        }
        JsonNode body;
        try {
            body = mapper.readTree(stored.responseBody());
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Réponse mémorisée illisible.", e);
        }
        if (stored.responseStatus() < 400) {
            try {
                body = call.onReplay().apply(body);
            } catch (RideException e) {
                // Appelant qui n'a plus accès à la course : refus actuel, rendu sans être mémorisé.
                return problem(e, instance);
            }
        }
        return ResponseEntity.status(stored.responseStatus())
                .contentType(RideProblems.contentType(stored.responseStatus()))
                .header(REPLAYED_HEADER, "true")
                .body(body);
    }

    private ResponseEntity<JsonNode> problem(RideException e, String instance) {
        JsonNode body = mapper.valueToTree(RideProblems.body(e, instance));
        return ResponseEntity.status(e.code().httpStatus())
                .contentType(RideProblems.contentType(e.code().httpStatus()))
                .body(body);
    }

    /** Clé du verrou consultatif : les 8 premiers octets de l'empreinte SHA-256 de (module, appelant, clé). */
    static long lockKey(UUID callerId, UUID key) {
        byte[] digest = sha256("ride-idempotency:" + callerId + ":" + key);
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
