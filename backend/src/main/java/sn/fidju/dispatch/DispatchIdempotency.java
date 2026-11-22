package sn.fidju.dispatch;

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
 * Idempotence de {@code updateDispatchSettings} quand l'en-tête {@code Idempotency-Key} est envoyé (il est facultatif
 * sur cette opération : sans lui, rien n'est mémorisé), selon la section « Idempotence » du contrat. Même mécanisme
 * que celui des autres modules ({@code SafetyIdempotency}, {@code RideIdempotency}), propre au module en attendant le
 * mécanisme commun de {@code sn.fidju.shared} (issue #115), avec sa table {@code dispatch_idempotent_requests} (V32).
 *
 * <p>Sans cette mémorisation, le renvoi tardif d'une requête A (clé K), arrivé après une saisie B, réappliquerait A et
 * effacerait B : avec elle, il reçoit la réponse mémorisée de A et ne touche à rien.
 *
 * <p>La clé est rattachée à l'appelant (le {@code sub} du jeton) : la même clé envoyée par un autre administrateur est
 * une autre requête. Ordre des contrôles, comme chez le module {@code safety} : le rôle ({@code ADMIN}) est refusé au
 * filtre de sécurité puis par {@code @PreAuthorize}, avant toute lecture de la clé ou du corps ; l'en-tête qui n'est
 * pas un UUID est refusé en {@code 400} ; le corps est contrôlé ensuite ({@code 400 VALIDATION_ERROR}, jamais
 * mémorisé : rien n'est mémorisé pour une requête invalide) ; la clé n'intervient qu'après. Dans une seule
 * transaction :
 *
 * <ol>
 *   <li>verrou consultatif sur (appelant, clé), pris sans attendre : déjà tenu par une requête de même clé en cours de
 *       traitement, {@code 409 IDEMPOTENCY_REQUEST_IN_PROGRESS} (non mémorisé) ;
 *   <li>réponse déjà mémorisée pour (appelant, clé) : même empreinte (opération et trois valeurs), la réponse
 *       mémorisée est renvoyée telle quelle (même code, même corps) avec l'en-tête {@code Idempotent-Replayed: true},
 *       sans retraiter la requête, donc sans écriture ni ligne de journal ; autre empreinte,
 *       {@code 422 IDEMPOTENCY_KEY_REUSED}, rien n'est traité ni mémorisé ;
 *   <li>sinon l'opération est traitée ; sa réponse est mémorisée dans la même transaction que ses écritures (paramètres
 *       et journal). Une exception (5xx) annule tout : rien n'est mémorisé, et un renvoi avec la même clé est traité
 *       de nouveau. Sur les paramètres, aucun refus métier 4xx ne peut survenir pendant le traitement (le corps est
 *       déjà validé, le {@code sub} est déjà contrôlé). Sur les réponses à une proposition
 *       ({@code acceptDispatchOffer}, {@code declineDispatchOffer}), un refus métier ({@link DispatchException} :
 *       {@code OFFER_EXPIRED}, {@code OFFER_ALREADY_ANSWERED}, {@code DRIVER_NOT_AVAILABLE}, {@code RESOURCE_NOT_FOUND})
 *       est mémorisé comme toute réponse et rejoué à l'identique ; les écritures faites avant le refus (proposition
 *       retirée) sont validées avec lui ; les 429 n'existent pas sur ces routes.
 * </ol>
 *
 * <p>Avec la réponse mémorisée, seule l'empreinte SHA-256 de la requête est conservée. Contenu des réponses mémorisées :
 * paramètres d'attribution, sans donnée personnelle ; refus métier, un Problem Details sans donnée personnelle ;
 * {@code declineDispatchOffer}, la {@code DispatchOffer} refusée, qui porte le départ et l'arrivée de la course (positions
 * et libellés de lieux, sans nom ni numéro de client) ; {@code acceptDispatchOffer}, un corps réduit à l'identifiant de la
 * course ({@code {"id": ...}}), jamais la course complète (nom et numéro du client, lieux), que le rejeu relit. Conservation : 30 jours après la création, puis suppression (ADR 0047, point 6), par
 * {@link DispatchIdempotentResponsePurge}.
 */
@Component
class DispatchIdempotency {

    static final String REPLAYED_HEADER = "Idempotent-Replayed";

    private static final String TRY_LOCK = "SELECT pg_try_advisory_xact_lock(:lockKey)";

    private static final String FIND = "SELECT request_hash, response_status, response_body"
            + " FROM fidju.dispatch_idempotent_requests WHERE caller_id = :callerId AND idempotency_key = :key";

    private static final String INSERT = "INSERT INTO fidju.dispatch_idempotent_requests"
            + " (id, caller_id, idempotency_key, operation, request_hash, response_status, response_body, created_at)"
            + " VALUES (:id, :callerId, :key, :operation, :requestHash, :responseStatus, :responseBody, :createdAt)";

    private final NamedParameterJdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final ObjectMapper mapper;
    private final IdGenerator ids;
    private final Clock clock;

    DispatchIdempotency(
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
     * @param operation identifiant de l'opération du contrat ({@code updateDispatchSettings})
     * @param fingerprint forme canonique de la requête ; deux requêtes de même forme sont la même
     * @param successStatus code HTTP de la réponse de succès
     * @param instance chemin de la requête, pour le champ {@code instance} d'une erreur
     * @param onReplay appliqué au corps d'une réponse de succès mémorisée avant de la rejouer, dans la transaction du
     *     rejeu ({@code acceptDispatchOffer} : la course est relue dans son état actuel, vue par le chauffeur, ce qui
     *     retire le numéro du client une fois la prise en charge faite, ADR 0019) ; une {@link DispatchException} levée
     *     ici est rendue comme refus, sans être mémorisée ; identité pour les autres opérations
     * @param onStore appliqué au corps d'une réponse de succès avant de la mémoriser : la réponse envoyée reste complète,
     *     la ligne mémorisée est réduite ({@code acceptDispatchOffer} : l'identifiant de la course seulement, le rejeu
     *     relisant la course) ; identité pour les autres opérations
     */
    record Call(
            UUID callerId,
            UUID key,
            String operation,
            String fingerprint,
            int successStatus,
            String instance,
            UnaryOperator<JsonNode> onReplay,
            UnaryOperator<JsonNode> onStore) {

        /** Requête dont la réponse mémorisée est rejouée telle quelle. */
        Call(UUID callerId, UUID key, String operation, String fingerprint, int successStatus, String instance) {
            this(callerId, key, operation, fingerprint, successStatus, instance, UnaryOperator.identity(),
                    UnaryOperator.identity());
        }

        @Override
        public String toString() {
            // L'empreinte canonique peut contenir une position ou un motif libre : jamais dans un journal.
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
                        DispatchErrorCode.IDEMPOTENCY_REQUEST_IN_PROGRESS,
                        "Une requête de même clé d'idempotence est en cours de traitement : réessayer plus tard.",
                        call.instance());
            }
            Optional<Stored> stored = find(call.callerId(), call.key());
            if (stored.isPresent()) {
                return replay(stored.get(), hash, call);
            }

            int responseStatus;
            JsonNode body;
            JsonNode storedBody;
            try {
                body = mapper.valueToTree(action.get());
                storedBody = call.onStore().apply(body);
                responseStatus = call.successStatus();
            } catch (DispatchException e) {
                // Refus métier (4xx) : mémorisé comme une réponse, rejoué à l'identique (section « Idempotence »).
                body = mapper.valueToTree(DispatchProblems.body(e.code(), e.getMessage(), e.field(), call.instance()));
                storedBody = body;
                responseStatus = e.code().httpStatus();
            }
            jdbc.update(INSERT, new MapSqlParameterSource()
                    .addValue("id", ids.newId())
                    .addValue("callerId", call.callerId())
                    .addValue("key", call.key())
                    .addValue("operation", call.operation())
                    .addValue("requestHash", hash, Types.BINARY)
                    .addValue("responseStatus", responseStatus)
                    .addValue("responseBody", storedBody.toString())
                    .addValue(
                            "createdAt",
                            clock.instant().truncatedTo(ChronoUnit.MILLIS).atOffset(ZoneOffset.UTC),
                            Types.TIMESTAMP_WITH_TIMEZONE));
            return ResponseEntity.status(responseStatus)
                    .contentType(DispatchProblems.contentType(responseStatus))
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
                    DispatchErrorCode.IDEMPOTENCY_KEY_REUSED,
                    "Cette clé d'idempotence a déjà servi pour une autre requête.",
                    call.instance());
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
            } catch (DispatchException e) {
                // Le chauffeur n'a plus accès à la course : refus actuel, rendu sans être mémorisé.
                return problem(e.code(), e.getMessage(), e.field(), call.instance());
            }
        }
        return ResponseEntity.status(stored.responseStatus())
                .contentType(DispatchProblems.contentType(stored.responseStatus()))
                .header(REPLAYED_HEADER, "true")
                .body(body);
    }

    private ResponseEntity<JsonNode> problem(DispatchErrorCode code, String detail, String instance) {
        return problem(code, detail, null, instance);
    }

    private ResponseEntity<JsonNode> problem(DispatchErrorCode code, String detail, String field, String instance) {
        JsonNode body = mapper.valueToTree(DispatchProblems.body(code, detail, field, instance));
        return ResponseEntity.status(code.httpStatus())
                .contentType(DispatchProblems.contentType(code.httpStatus()))
                .body(body);
    }

    /** Clé du verrou consultatif : les 8 premiers octets de l'empreinte SHA-256 de (module, appelant, clé). */
    static long lockKey(UUID callerId, UUID key) {
        byte[] digest = sha256("dispatch-idempotency:" + callerId + ":" + key);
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
