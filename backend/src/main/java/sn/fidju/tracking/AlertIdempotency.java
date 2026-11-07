package sn.fidju.tracking;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.security.MessageDigest;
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
import sn.fidju.tracking.TrackingIdempotentRequestRepository.StoredResponse;

/**
 * Idempotence des écritures des alertes ({@code acknowledgeAlert}, {@code Idempotency-Key} facultatif), selon la section
 * « Idempotence » du contrat. Même mécanisme que {@link PositionIdempotency}, même table
 * ({@code tracking_idempotent_requests}, V9) et même clé de verrou, en attendant le mécanisme commun de
 * {@code sn.fidju.shared} (issue #115) ; seules les erreurs rendues diffèrent ({@link AlertException}, au format de
 * {@link AlertProblemHandler}).
 *
 * <p>La clé est rattachée à l'appelant (le {@code sub} du jeton). Dans une seule transaction :
 *
 * <ol>
 *   <li>verrou consultatif sur (appelant, clé), pris sans attendre : déjà tenu par une requête de même clé en cours de
 *       traitement, {@code 409 IDEMPOTENCY_REQUEST_IN_PROGRESS} ;
 *   <li>réponse déjà mémorisée pour (appelant, clé) : même empreinte (opération et corps), la réponse mémorisée est
 *       renvoyée telle quelle avec l'en-tête {@code Idempotent-Replayed: true}, sans retraiter la requête ; autre
 *       empreinte (y compris la même clé déjà servie pour une autre opération du module), {@code 422
 *       IDEMPOTENCY_KEY_REUSED}, rien n'est traité ;
 *   <li>sinon la requête est traitée ; sa réponse, de succès ou d'erreur métier 4xx ({@link AlertException}), est
 *       mémorisée dans la même transaction que l'accusé de réception. Une autre exception (5xx) annule tout : rien n'est
 *       mémorisé, et un renvoi avec la même clé est traité de nouveau.
 * </ol>
 *
 * <p>Les refus {@code IDEMPOTENCY_REQUEST_IN_PROGRESS} et {@code IDEMPOTENCY_KEY_REUSED} ne sont pas mémorisés.
 * L'empreinte de la requête est un SHA-256, pas le corps : le commentaire n'est pas gardé en clair dans la table des
 * clés. La réponse mémorisée est l'{@code Alert} rendue, avec les mêmes données que l'alerte elle-même (aucun secret)
 * : le commentaire de l'accusé, le prénom et le nom du chauffeur, et la position de l'alerte avec son heure de mesure.
 * Conservation : 30 jours puis suppression (ADR 0047, point 6) ; la purge n'est pas encore codée (#115) et doit couvrir
 * cette table avant toute donnée réelle.
 */
@Component
class AlertIdempotency {

    private final TrackingIdempotentRequestRepository requests;
    private final TransactionTemplate transaction;
    private final ObjectMapper mapper;
    private final IdGenerator ids;
    private final Clock clock;

    AlertIdempotency(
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
     * @param operation identifiant de l'opération du contrat ({@code acknowledgeAlert})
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
        byte[] hash = PositionIdempotency.sha256(call.operation() + "\n" + call.fingerprint());
        return transaction.execute(status -> {
            if (!requests.tryTransactionLock(PositionIdempotency.lockKey(call.callerId(), call.key()))) {
                return problem(AlertException.requestInProgress(), call.instance());
            }
            Optional<StoredResponse> stored = requests.find(call.callerId(), call.key());
            if (stored.isPresent()) {
                return replay(stored.get(), hash, call.instance());
            }

            int responseStatus;
            JsonNode body;
            try {
                body = mapper.valueToTree(action.get());
                responseStatus = call.successStatus();
            } catch (AlertException e) {
                body = mapper.valueToTree(AlertProblemHandler.body(e, call.instance()));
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
            return ResponseEntity.status(responseStatus)
                    .contentType(PositionProblems.contentType(responseStatus))
                    .body(body);
        });
    }

    private ResponseEntity<JsonNode> replay(StoredResponse stored, byte[] hash, String instance) {
        if (!MessageDigest.isEqual(stored.requestHash(), hash)) {
            return problem(AlertException.keyReused(), instance);
        }
        JsonNode body;
        try {
            body = mapper.readTree(stored.body());
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Réponse mémorisée illisible.", e);
        }
        return ResponseEntity.status(stored.status())
                .contentType(PositionProblems.contentType(stored.status()))
                .header(PositionIdempotency.REPLAYED_HEADER, "true")
                .body(body);
    }

    private ResponseEntity<JsonNode> problem(AlertException e, String instance) {
        JsonNode body = mapper.valueToTree(AlertProblemHandler.body(e, instance));
        return ResponseEntity.status(e.code().httpStatus())
                .contentType(PositionProblems.contentType(e.code().httpStatus()))
                .body(body);
    }
}
