package sn.fidju.tracking;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Dépôt interne des réponses mémorisées par clé d'idempotence (table {@code tracking_idempotent_requests}, migration V9),
 * en SQL direct comme le reste du module. Une ligne est écrite une fois, jamais modifiée.
 */
@Repository
class TrackingIdempotentRequestRepository {

    private final JdbcTemplate jdbc;

    TrackingIdempotentRequestRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Réponse mémorisée : empreinte de la requête, statut et corps de la réponse. */
    record StoredResponse(byte[] requestHash, int status, String body) {}

    /**
     * Verrou consultatif de transaction de PostgreSQL ({@code pg_try_advisory_xact_lock}), libéré à la fin de la
     * transaction ; ne bloque jamais.
     *
     * @return vrai si le verrou est pris, faux s'il est tenu par une autre transaction
     */
    boolean tryTransactionLock(long lockKey) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT pg_try_advisory_xact_lock(?)", Boolean.class, lockKey));
    }

    /**
     * Retire le passager des réponses mémorisées de {@code acknowledgeAlert} d'une alerte {@code SAFETY} détachée de son
     * compte (L1-ACC-03) : {@code passenger}, et {@code raisedBy.userId} s'il était l'auteur.
     */
    void redactPassenger(UUID alertId) {
        jdbc.update(
                "UPDATE tracking_idempotent_requests SET response_body = (CASE"
                        + " WHEN response_body::jsonb #>> '{raisedBy,role}' = 'PASSENGER'"
                        + " THEN (response_body::jsonb - 'passenger') #- '{raisedBy,userId}'"
                        + " ELSE response_body::jsonb - 'passenger' END)::text"
                        + " WHERE operation = 'acknowledgeAlert' AND response_body::jsonb ->> 'id' = ?",
                alertId.toString());
    }

    Optional<StoredResponse> find(UUID callerId, UUID key) {
        return jdbc.query(
                        "SELECT request_hash, response_status, response_body FROM tracking_idempotent_requests"
                                + " WHERE caller_id = ? AND idempotency_key = ?",
                        (rs, row) -> new StoredResponse(
                                rs.getBytes("request_hash"), rs.getInt("response_status"), rs.getString("response_body")),
                        callerId,
                        key)
                .stream()
                .findFirst();
    }

    void insert(
            UUID id,
            UUID callerId,
            UUID key,
            String operation,
            byte[] requestHash,
            int responseStatus,
            String responseBody,
            Instant createdAt) {
        jdbc.update(
                "INSERT INTO tracking_idempotent_requests (id, caller_id, idempotency_key, operation, request_hash,"
                        + " response_status, response_body, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                id,
                callerId,
                key,
                operation,
                requestHash,
                responseStatus,
                responseBody,
                createdAt.atOffset(ZoneOffset.UTC));
    }
}
