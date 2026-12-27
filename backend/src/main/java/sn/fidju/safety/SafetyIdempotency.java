package sn.fidju.safety;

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
 * Idempotence de {@code triggerSafetyAlert} ({@code Idempotency-Key} obligatoire : appelée depuis les apps mobiles et la
 * tablette), selon la section « Idempotence » du contrat. Même mécanisme que celui des autres modules
 * ({@code RideIdempotency}), propre au module en attendant le mécanisme commun de {@code sn.fidju.shared} (issue
 * #115), avec sa table {@code safety_idempotent_requests} (V31).
 *
 * <p>La clé est rattachée à l'appelant (le {@code sub} du jeton) : la même clé envoyée par un autre appelant est une
 * autre requête. Dans une seule transaction :
 *
 * <ol>
 *   <li>verrou consultatif sur (appelant, clé), pris sans attendre : déjà tenu par une requête de même clé en cours de
 *       traitement, {@code 409 IDEMPOTENCY_REQUEST_IN_PROGRESS} ;
 *   <li>réponse déjà mémorisée pour (appelant, clé) : même empreinte (opération et corps), la réponse mémorisée est
 *       renvoyée telle quelle (même code, même corps) avec l'en-tête {@code Idempotent-Replayed: true}, sans retraiter
 *       la requête, donc sans seconde alerte ni second message ; autre empreinte, {@code 422 IDEMPOTENCY_KEY_REUSED},
 *       rien n'est traité ;
 *   <li>sinon l'opération est traitée ; sa réponse, de succès ou d'erreur métier 4xx ({@link SafetyException}), est
 *       mémorisée dans la même transaction que ses écritures (alerte comprise). Une autre exception (5xx) annule tout :
 *       rien n'est mémorisé, et un renvoi avec la même clé est traité de nouveau.
 * </ol>
 *
 * <p>Seule l'empreinte SHA-256 de la requête est conservée : ni la course, ni la position ne sont lisibles dans la
 * table. La réponse mémorisée est l'alerte rendue à son auteur, qui contient la position du déclenchement, le prénom du
 * chauffeur et celui du passager. La réponse mémorisée de {@code reportRideIssue} contient la description du signalement
 * (texte libre sur une personne) EN CLAIR pendant la même durée de 30 jours, comme celle de {@code rateRide} pour le
 * commentaire. La réponse mémorisée de {@code updateSafetySettings} contient les numéros d'astreinte
 * (destinataires du SMS d'escalade) EN CLAIR pendant toute la durée de conservation. Conservation : 30 jours après la création, puis suppression (ADR 0047, point 6), par
 * {@link SafetyIdempotentResponsePurge}.
 */
@Component
class SafetyIdempotency {

    static final String REPLAYED_HEADER = "Idempotent-Replayed";

    private static final String TRY_LOCK = "SELECT pg_try_advisory_xact_lock(:lockKey)";

    private static final String FIND = "SELECT request_hash, response_status, response_body"
            + " FROM fidju.safety_idempotent_requests WHERE caller_id = :callerId AND idempotency_key = :key";

    private static final String INSERT = "INSERT INTO fidju.safety_idempotent_requests"
            + " (id, caller_id, idempotency_key, operation, request_hash, response_status, response_body, created_at)"
            + " VALUES (:id, :callerId, :key, :operation, :requestHash, :responseStatus, :responseBody, :createdAt)";

    private final NamedParameterJdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final ObjectMapper mapper;
    private final IdGenerator ids;
    private final Clock clock;

    SafetyIdempotency(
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
     * @param operation identifiant de l'opération du contrat ({@code triggerSafetyAlert})
     * @param fingerprint forme canonique de la requête ; deux requêtes de même forme sont la même
     * @param successStatus code HTTP de la réponse de succès
     * @param instance chemin de la requête, pour le champ {@code instance} d'une erreur
     * @param onReplay appliqué au corps d'une réponse de succès mémorisée avant de la rejouer (vue du chauffeur : identifiant
     *     du compte passager retiré à la restitution, ADR 0069) ; identité par défaut. Appelé dans la transaction du rejeu :
     *     ses écritures sont validées avant l'envoi de la réponse rejouée (ADR 0093, alerte de sécurité gardée)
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
                        new SafetyException(
                                SafetyErrorCode.IDEMPOTENCY_REQUEST_IN_PROGRESS,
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
            } catch (SafetyException e) {
                body = mapper.valueToTree(SafetyProblems.body(e, call.instance()));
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
                    .contentType(SafetyProblems.contentType(responseStatus))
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
                    new SafetyException(
                            SafetyErrorCode.IDEMPOTENCY_KEY_REUSED,
                            "Cette clé d'idempotence a déjà servi pour une autre requête."),
                    call.instance());
        }
        JsonNode body;
        try {
            body = mapper.readTree(stored.responseBody());
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Réponse mémorisée illisible.", e);
        }
        if (stored.responseStatus() < 400) {
            body = call.onReplay().apply(body);
        }
        return ResponseEntity.status(stored.responseStatus())
                .contentType(SafetyProblems.contentType(stored.responseStatus()))
                .header(REPLAYED_HEADER, "true")
                .body(body);
    }

    private ResponseEntity<JsonNode> problem(SafetyException e, String instance) {
        JsonNode body = mapper.valueToTree(SafetyProblems.body(e, instance));
        return ResponseEntity.status(e.code().httpStatus())
                .contentType(SafetyProblems.contentType(e.code().httpStatus()))
                .body(body);
    }

    /** Clé du verrou consultatif : les 8 premiers octets de l'empreinte SHA-256 de (module, appelant, clé). */
    static long lockKey(UUID callerId, UUID key) {
        byte[] digest = sha256("safety-idempotency:" + callerId + ":" + key);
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
