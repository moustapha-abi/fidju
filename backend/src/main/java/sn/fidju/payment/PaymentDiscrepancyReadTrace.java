package sn.fidju.payment;

import java.sql.Types;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import sn.fidju.shared.IdGenerator;

/**
 * Trace des lectures du motif d'écart ({@code Payment.discrepancyReason}) hors de la vue de caisse (table
 * {@code payment_discrepancy_read_traces}, migration V36 ; contrat 3.12.0 ; ADR 0063, décision 18 ; ADR 0046 et 0048) :
 * une ligne par réponse {@code 200} de {@code getPayment}, {@code listRidePayments} ou {@code listUnpaidRides} qui rend
 * au moins un motif non nul à un gestionnaire de flotte ou à un administrateur, page suivante comprise.
 *
 * <p>Contenu limité aux identifiants : qui a lu ({@code sub} du jeton), quand (heure du cœur, UTC), l'opération et les
 * identifiants des paiements dont un motif non nul est rendu. Seul l'identifiant des paiements est extrait ; le motif n'est jamais écrit.
 *
 * <p>Écrite dans la transaction de la lecture (les services appelants sont {@code @Transactional}, en écriture), par la
 * même connexion que JPA : si l'écriture échoue, l'exception remonte, la lecture échoue en erreur serveur et rien n'est
 * rendu (question 42). Le chauffeur auteur n'est pas tracé (sa propre donnée) ; les autres rôles ne reçoivent pas le
 * motif. Les lignes sont conservées 3 mois ({@link PaymentDiscrepancyReadTracePurge}).
 */
@Component
class PaymentDiscrepancyReadTrace {

    /** Opérations du contrat qui rendent un {@code Payment} hors de la vue de caisse ; la valeur est l'{@code operationId}. */
    enum Operation {
        GET_PAYMENT("getPayment"),
        LIST_RIDE_PAYMENTS("listRidePayments"),
        LIST_UNPAID_RIDES("listUnpaidRides");

        private final String operationId;

        Operation(String operationId) {
            this.operationId = operationId;
        }

        String operationId() {
            return operationId;
        }
    }

    private static final String INSERT = "INSERT INTO fidju.payment_discrepancy_read_traces"
            + " (id, accessed_by_user_id, accessed_at, operation, payment_ids)"
            + " VALUES (:id, :readerId, :accessedAt, :operation, CAST(string_to_array(:paymentIds, ',') AS uuid[]))";

    private final NamedParameterJdbcTemplate jdbc;
    private final IdGenerator ids;
    private final Clock clock;

    PaymentDiscrepancyReadTrace(NamedParameterJdbcTemplate jdbc, IdGenerator ids, Clock clock) {
        this.jdbc = jdbc;
        this.ids = ids;
        this.clock = clock;
    }

    /**
     * Écrit la ligne d'une réponse, si elle rend un motif non nul à un lecteur tracé ; sinon ne fait rien.
     *
     * @param reader lecteur de la réponse
     * @param operation opération lue
     * @param rendered paiements rendus par la réponse (stockés, avant masquage) ; seuls ceux dont le motif est non nul et
     *     rendu à un lecteur tracé entrent dans la ligne
     */
    void recordIfRendered(PaymentReader reader, Operation operation, Collection<StoredPayment> rendered) {
        Objects.requireNonNull(reader, "reader");
        Objects.requireNonNull(operation, "operation");
        List<UUID> paymentIds = rendered.stream()
                .filter(reader::discrepancyReasonIsTraced)
                .map(StoredPayment::id)
                .toList();
        if (paymentIds.isEmpty()) {
            return;
        }
        Instant accessedAt = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("id", ids.newId())
                .addValue("readerId", reader.userId())
                .addValue("accessedAt", accessedAt.atOffset(ZoneOffset.UTC), Types.TIMESTAMP_WITH_TIMEZONE)
                .addValue("operation", operation.operationId())
                .addValue("paymentIds", paymentIds.stream().map(UUID::toString).collect(Collectors.joining(",")));
        jdbc.update(INSERT, parameters);
    }
}
