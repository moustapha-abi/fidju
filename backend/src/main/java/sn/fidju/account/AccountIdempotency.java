package sn.fidju.account;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Types;
import java.time.Clock;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import sn.fidju.shared.IdGenerator;

/**
 * Idempotence des écritures du module portant un en-tête {@code Idempotency-Key} (facultatif pour {@code createUser},
 * {@code updateUser}, {@code deactivateUser} et {@code activateUser}), selon la section « Idempotence » du contrat. Même mécanisme que
 * {@code sn.fidju.driver.ShiftIdempotency}, propre au module en attendant le mécanisme commun (#115) ; réponses
 * mémorisées dans {@code account_idempotent_requests} (V17).
 *
 * <p>La clé est rattachée à l'appelant (le {@code sub} du jeton). Dans une seule transaction :
 *
 * <ol>
 *   <li>verrou consultatif sur (appelant, clé), pris sans attendre : déjà tenu par une requête de même clé en cours de
 *       traitement, {@code 409 IDEMPOTENCY_REQUEST_IN_PROGRESS} ;
 *   <li>réponse déjà mémorisée : même empreinte, elle est renvoyée telle quelle (même code, même corps) avec l'en-tête
 *       {@code Idempotent-Replayed: true}, sans retraiter la requête ; autre empreinte,
 *       {@code 422 IDEMPOTENCY_KEY_REUSED}, rien n'est traité ;
 *   <li>sinon l'opération est traitée ; sa réponse, de succès ou de refus métier ({@link AccountException}), est
 *       mémorisée dans la même transaction que ses écritures. Une {@link IncompleteOperationException} (désactivation
 *       inachevée dans Keycloak) valide les écritures de l'opération sans rien mémoriser, puis remonte (5xx). Toute
 *       autre exception (échec de Keycloak, 5xx) annule tout : rien n'est mémorisé, le compte Keycloak éventuellement
 *       créé est supprimé. Dans les deux cas, un renvoi avec la même clé est traité de nouveau.
 * </ol>
 *
 * <p>Les réponses du module ne contiennent aucun secret (ni mot de passe ni jeton). Conservation : 30 jours après la
 * création, puis suppression (ADR 0047, point 6), par {@link AccountIdempotentResponsePurge}.
 */
@Component
class AccountIdempotency {

    static final String HEADER = "Idempotency-Key";
    static final String REPLAYED_HEADER = "Idempotent-Replayed";

    private final NamedParameterJdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final ObjectMapper mapper;
    private final IdGenerator ids;
    private final Clock clock;

    AccountIdempotency(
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
     * @param operation identifiant de l'opération du contrat ({@code createUser})
     * @param fingerprint forme canonique de la requête ; deux requêtes de même forme sont la même
     * @param successStatus code HTTP de la réponse de succès
     * @param instance chemin de la requête, pour le champ {@code instance} d'une erreur
     */
    record Call(UUID callerId, UUID key, String operation, String fingerprint, int successStatus, String instance) {}

    private record Stored(byte[] requestHash, int responseStatus, String responseBody) {}

    ResponseEntity<JsonNode> execute(Call call, Supplier<?> action) {
        byte[] hash = sha256(call.operation() + "\n" + call.fingerprint());
        IncompleteOperationException[] incomplete = new IncompleteOperationException[1];
        ResponseEntity<JsonNode> response = transaction.execute(status -> {
            if (!tryLock(call.callerId(), call.key())) {
                return problem(new AccountException(
                        AccountException.Code.IDEMPOTENCY_REQUEST_IN_PROGRESS,
                        "Une requête de même clé d'idempotence est en cours de traitement : réessayer plus tard."),
                        call.instance());
            }
            List<Stored> stored = jdbc.query(
                    "SELECT request_hash, response_status, response_body FROM fidju.account_idempotent_requests"
                            + " WHERE caller_id = :callerId AND idempotency_key = :key",
                    new MapSqlParameterSource().addValue("callerId", call.callerId()).addValue("key", call.key()),
                    (rs, row) -> new Stored(
                            rs.getBytes("request_hash"), rs.getInt("response_status"), rs.getString("response_body")));
            if (!stored.isEmpty()) {
                return replay(stored.get(0), hash, call.instance());
            }

            int responseStatus;
            JsonNode body;
            try {
                body = mapper.valueToTree(action.get());
                responseStatus = call.successStatus();
            } catch (AccountException e) {
                body = mapper.valueToTree(e.problem(call.instance()));
                responseStatus = e.code().httpStatus();
            } catch (IncompleteOperationException e) {
                // Écritures de l'opération validées, réponse non mémorisée ; l'exception remonte après la validation.
                incomplete[0] = e;
                return null;
            }
            jdbc.update(
                    "INSERT INTO fidju.account_idempotent_requests (id, caller_id, idempotency_key, operation,"
                            + " request_hash, response_status, response_body, created_at) VALUES (:id, :callerId,"
                            + " :key, :operation, :hash, :status, :body, :createdAt)",
                    new MapSqlParameterSource()
                            .addValue("id", ids.newId())
                            .addValue("callerId", call.callerId())
                            .addValue("key", call.key())
                            .addValue("operation", call.operation())
                            .addValue("hash", hash)
                            .addValue("status", responseStatus)
                            .addValue("body", body.toString())
                            .addValue(
                                    "createdAt",
                                    clock.instant().truncatedTo(ChronoUnit.MILLIS).atOffset(ZoneOffset.UTC),
                                    Types.TIMESTAMP_WITH_TIMEZONE));
            return ResponseEntity.status(responseStatus).contentType(contentType(responseStatus)).body(body);
        });
        if (incomplete[0] != null) {
            throw incomplete[0];
        }
        return response;
    }

    private ResponseEntity<JsonNode> replay(Stored stored, byte[] hash, String instance) {
        if (!MessageDigest.isEqual(stored.requestHash(), hash)) {
            return problem(new AccountException(
                    AccountException.Code.IDEMPOTENCY_KEY_REUSED,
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
                .contentType(contentType(stored.responseStatus()))
                .header(REPLAYED_HEADER, "true")
                .body(body);
    }

    private ResponseEntity<JsonNode> problem(AccountException e, String instance) {
        return ResponseEntity.status(e.code().httpStatus())
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(mapper.valueToTree(e.problem(instance)));
    }

    /** Verrou consultatif de transaction sur (module, appelant, clé), pris sans attendre. */
    private boolean tryLock(UUID callerId, UUID key) {
        long lockKey = StaffUserRepository.lockKey("account-idempotency:" + callerId + ":" + key);
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT pg_try_advisory_xact_lock(:lockKey)",
                new MapSqlParameterSource("lockKey", lockKey),
                Boolean.class));
    }

    private static MediaType contentType(int status) {
        return status >= 400 ? MediaType.APPLICATION_PROBLEM_JSON : MediaType.APPLICATION_JSON;
    }

    static byte[] sha256(String text) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
