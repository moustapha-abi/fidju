package sn.fidju.tracking;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.NullNode;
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
import sn.fidju.tracking.TrackingIdempotentRequestRepository.StoredResponse;

/**
 * Idempotence de {@code submitPositions}, selon la section « Idempotence » du contrat, sur le modèle du module
 * {@code driver} ({@code ShiftIdempotency}) en attendant le mécanisme commun de {@code sn.fidju.shared} (issue #115).
 *
 * <p>La clé est rattachée à l'appelant (le {@code sub} du jeton). Dans une seule transaction :
 *
 * <ol>
 *   <li>verrou consultatif sur (appelant, clé), pris sans attendre : déjà tenu par une requête de même clé en cours de
 *       traitement, {@code 409 IDEMPOTENCY_REQUEST_IN_PROGRESS} ;
 *   <li>réponse déjà mémorisée pour (appelant, clé) : même empreinte (opération et corps), la réponse mémorisée est
 *       renvoyée telle quelle avec l'en-tête {@code Idempotent-Replayed: true}, sans retraiter le lot ; autre empreinte,
 *       {@code 422 IDEMPOTENCY_KEY_REUSED}, rien n'est traité ;
 *   <li>sinon le lot est traité ; sa réponse, de succès ou d'erreur métier 4xx ({@link PositionException}), est
 *       mémorisée dans la même transaction que les positions. Une autre exception (5xx) annule tout : rien n'est
 *       mémorisé, aucune position n'est gardée, et un renvoi avec la même clé est traité de nouveau.
 * </ol>
 *
 * <p>Les refus {@code IDEMPOTENCY_REQUEST_IN_PROGRESS} et {@code IDEMPOTENCY_KEY_REUSED} ne sont pas mémorisés. La
 * réponse mémorisée ne contient aucune coordonnée (seulement des compteurs, des rangs et des motifs) et aucun secret ;
 * l'empreinte du corps est un SHA-256, pas le corps. Conservation : 30 jours après la création, puis
 * suppression (ADR 0047, point 6), par {@link TrackingIdempotentResponsePurge}.
 */
@Component
class PositionIdempotency {

    static final String REPLAYED_HEADER = "Idempotent-Replayed";

    private final TrackingIdempotentRequestRepository requests;
    private final TransactionTemplate transaction;
    private final ObjectMapper mapper;
    private final IdGenerator ids;
    private final Clock clock;

    PositionIdempotency(
            TrackingIdempotentRequestRepository requests,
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
     * @param operation identifiant de l'opération du contrat ({@code submitPositions})
     * @param fingerprint forme canonique de la requête ; deux requêtes de même forme sont la même
     * @param successStatus code HTTP de la réponse de succès
     * @param instance chemin de la requête, pour le champ {@code instance} d'une erreur
     */
    record Call(UUID callerId, UUID key, String operation, String fingerprint, int successStatus, String instance) {

        /** Ni l'empreinte ni le corps dans un journal. */
        @Override
        public String toString() {
            return "Call[operation=" + operation + ", callerId=" + callerId + "]";
        }
    }

    ResponseEntity<JsonNode> execute(Call call, Supplier<?> action) {
        byte[] hash = sha256(call.operation() + "\n" + call.fingerprint());
        return transaction.execute(status -> {
            if (!requests.tryTransactionLock(lockKey(call.callerId(), call.key()))) {
                return problem(
                        new PositionException(
                                PositionErrorCode.IDEMPOTENCY_REQUEST_IN_PROGRESS,
                                "Une requête de même clé d'idempotence est en cours de traitement : réessayer plus tard."),
                        call.instance());
            }
            Optional<StoredResponse> stored = requests.find(call.callerId(), call.key());
            if (stored.isPresent()) {
                return replay(stored.get(), hash, call.instance());
            }

            int responseStatus;
            JsonNode body;
            try {
                Object result = action.get();
                // Réponse sans corps (204) : rien à restituer, le code seul est mémorisé.
                body = result == null ? NullNode.getInstance() : mapper.valueToTree(result);
                responseStatus = call.successStatus();
            } catch (PositionException e) {
                body = mapper.valueToTree(PositionProblems.body(e, call.instance()));
                responseStatus = e.code().httpStatus();
            }
            requests.insert(
                    ids.newId(),
                    call.callerId(),
                    call.key(),
                    call.operation(),
                    hash,
                    responseStatus,
                    body.toString(),
                    clock.instant().truncatedTo(ChronoUnit.MILLIS));
            if (responseStatus == HttpStatus.NO_CONTENT.value()) {
                return ResponseEntity.noContent().<JsonNode>build();
            }
            return ResponseEntity.status(responseStatus)
                    .contentType(PositionProblems.contentType(responseStatus))
                    .body(body);
        });
    }

    private ResponseEntity<JsonNode> replay(StoredResponse stored, byte[] hash, String instance) {
        if (!MessageDigest.isEqual(stored.requestHash(), hash)) {
            return problem(
                    new PositionException(
                            PositionErrorCode.IDEMPOTENCY_KEY_REUSED,
                            "Cette clé d'idempotence a déjà servi pour une autre requête."),
                    instance);
        }
        if (stored.status() == HttpStatus.NO_CONTENT.value()) {
            return ResponseEntity.noContent().header(REPLAYED_HEADER, "true").<JsonNode>build();
        }
        JsonNode body;
        try {
            body = mapper.readTree(stored.body());
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Réponse mémorisée illisible.", e);
        }
        return ResponseEntity.status(stored.status())
                .contentType(PositionProblems.contentType(stored.status()))
                .header(REPLAYED_HEADER, "true")
                .body(body);
    }

    private ResponseEntity<JsonNode> problem(PositionException e, String instance) {
        JsonNode body = mapper.valueToTree(PositionProblems.body(e, instance));
        return ResponseEntity.status(e.code().httpStatus())
                .contentType(PositionProblems.contentType(e.code().httpStatus()))
                .body(body);
    }

    /** Clé du verrou consultatif : les 8 premiers octets de l'empreinte SHA-256 de (module, appelant, clé). */
    static long lockKey(UUID callerId, UUID key) {
        byte[] digest = sha256("tracking-idempotency:" + callerId + ":" + key);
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
