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
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.function.Supplier;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.request.async.DeferredResult;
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
 * <p><b>Attente minimale hors transaction</b> ({@link Hold}, {@code requestOtp}) : l'attente se fait après la
 * validation de la transaction, connexion rendue au pool et verrou consultatif libéré, et <b>aucun fil du serveur
 * n'est tenu</b> (réserve R5, issue #516) : la réponse est asynchrone ({@link DeferredResult}), achevée à l'échéance
 * par {@link OtpResponseTimer}. Pour que rien ne distingue la demande attendue d'une demande en cours de traitement, un
 * marqueur en mémoire (appelant, clé) est posé avant la transaction et retiré à l'échéance, ou plus tôt si la réponse
 * se termine autrement (délai du conteneur, client parti, erreur) ; tant qu'il existe, tout autre appel de même clé
 * reçoit {@code 409 IDEMPOTENCY_REQUEST_IN_PROGRESS}, avant la lecture de la réponse mémorisée. Le marqueur est propre à l'instance : le
 * pilote n'en compte qu'une (à revoir avant d'en exploiter plusieurs).
 *
 * <p>Les réponses du module ne contiennent aucun secret (ni mot de passe ni jeton). Conservation : 30 jours après la
 * création, puis suppression (ADR 0047, point 6), par {@link AccountIdempotentResponsePurge}.
 */
@Component
class AccountIdempotency {

    static final String HEADER = "Idempotency-Key";
    static final String REPLAYED_HEADER = "Idempotent-Replayed";

    /** Marge du délai asynchrone du conteneur au-delà de l'échéance de l'attente minimale. */
    static final Duration ASYNC_TIMEOUT_MARGIN = Duration.ofSeconds(30);

    private final NamedParameterJdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final ObjectMapper mapper;
    private final IdGenerator ids;
    private final Clock clock;
    private final ConcurrentMap<String, Marker> inFlight = new ConcurrentHashMap<>();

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

    /**
     * Attente minimale d'une demande, comptée depuis {@code startedAtNanos} ({@link System#nanoTime()}), faite après la
     * transaction, sans fil tenu. Elle n'a lieu que si l'opération a été traitée jusqu'au bout : {@link #due()} est appelée par
     * l'opération pour une réponse servie ou un refus propre au numéro ; pas pour un rejeu, la
     * limite par adresse ou un {@code 409}.
     */
    static final class Hold {
        private final Duration minimum;
        private final long startedAtNanos;
        private volatile boolean due;

        Hold(Duration minimum, long startedAtNanos) {
            this.minimum = minimum;
            this.startedAtNanos = startedAtNanos;
        }

        void due() {
            due = true;
        }

        private long deadline() {
            return startedAtNanos + minimum.toNanos();
        }
    }

    /** Marqueur d'une requête en cours ; sans échéance tant que la transaction n'est pas terminée. */
    private static final class Marker {
        private volatile Long deadlineNanos;

        boolean expired() {
            Long deadline = deadlineNanos;
            return deadline != null && System.nanoTime() - deadline >= 0;
        }
    }

    private record Stored(byte[] requestHash, int responseStatus, String responseBody) {}

    ResponseEntity<JsonNode> execute(Call call, Supplier<?> action) {
        return transactional(call, action);
    }

    /**
     * Comme {@link #execute(Call, Supplier)}, avec l'attente minimale de {@code hold} faite après la transaction, sous
     * un marqueur en mémoire (voir la description de la classe), <b>sans tenir de fil du serveur</b> : l'attente n'est
     * pas un sommeil, elle est achevée par {@code timer} à l'échéance.
     *
     * @param whenFinished exécuté une fois, à la vraie fin de la réponse attendue (écrite, délai du conteneur ou client
     *     parti) ; jamais appelé quand aucune attente ne reste (la méthode rend alors la réponse ou lance l'exception)
     * @return la réponse ({@link ResponseEntity}) quand aucune attente ne reste (rejeu, {@code 409}, échéance déjà
     *     passée, opération non traitée jusqu'au bout) ; sinon un {@link DeferredResult} que le planificateur achève à
     *     l'échéance, avec la même réponse, ou avec la même exception qu'aurait lancée un appel immédiat (rendue alors
     *     par {@link AccountProblemHandler}). Une exception lancée sans attente due remonte aussitôt.
     */
    Object execute(Call call, Supplier<?> action, Hold hold, OtpResponseTimer timer, Runnable whenFinished) {
        String markerKey = call.callerId() + ":" + call.key();
        Marker mine = new Marker();
        Marker current = inFlight.compute(markerKey, (k, existing) -> existing != null && !existing.expired() ? existing : mine);
        if (current != mine) {
            return problem(inProgress(), call.instance());
        }
        ResponseEntity<JsonNode> response = null;
        RuntimeException failure = null;
        try {
            response = transactional(call, action);
        } catch (RuntimeException e) {
            failure = e;
        } catch (Error e) {
            inFlight.remove(markerKey, mine);
            throw e;
        }
        // Transaction terminée (validée ou annulée), connexion rendue : l'attente ne tient plus rien.
        long remaining = hold.due ? hold.deadline() - System.nanoTime() : 0;
        if (remaining <= 0) {
            inFlight.remove(markerKey, mine);
            if (failure != null) {
                throw failure;
            }
            return response;
        }
        mine.deadlineNanos = hold.deadline();
        // Délai du conteneur : toujours nettement au-delà de l'échéance, quelle que soit min-response-time, pour qu'il ne
        // se déclenche jamais en fonctionnement normal (il reste un filet : 503 si l'achèvement n'a jamais lieu).
        DeferredResult<ResponseEntity<JsonNode>> deferred =
                new DeferredResult<>(Duration.ofNanos(remaining).plus(ASYNC_TIMEOUT_MARGIN).toMillis());
        ResponseEntity<JsonNode> served = response;
        RuntimeException refused = failure;
        OtpResponseTimer.Waiting waiting = timer.schedule(remaining, () -> {
            inFlight.remove(markerKey, mine);
            if (refused != null) {
                deferred.setErrorResult(refused);
            } else {
                deferred.setResult(served);
            }
        });
        // Quelle que soit la fin (réponse écrite, délai du conteneur, client parti, erreur d'écriture) : marqueur retiré
        // (sans effet s'il l'est déjà, et sans toucher celui d'une demande ultérieure) et échéance abandonnée.
        Runnable release = () -> {
            inFlight.remove(markerKey, mine);
            waiting.cancel();
        };
        deferred.onTimeout(release);
        deferred.onError(error -> release.run());
        deferred.onCompletion(() -> {
            release.run();
            whenFinished.run();
        });
        return deferred;
    }

    private static AccountException inProgress() {
        return new AccountException(
                AccountException.Code.IDEMPOTENCY_REQUEST_IN_PROGRESS,
                "Une requête de même clé d'idempotence est en cours de traitement : réessayer plus tard.");
    }

    private ResponseEntity<JsonNode> transactional(Call call, Supplier<?> action) {
        byte[] hash = sha256(call.operation() + "\n" + call.fingerprint());
        IncompleteOperationException[] incomplete = new IncompleteOperationException[1];
        ResponseEntity<JsonNode> response = transaction.execute(status -> {
            if (!tryLock(call.callerId(), call.key())) {
                return problem(inProgress(), call.instance());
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
