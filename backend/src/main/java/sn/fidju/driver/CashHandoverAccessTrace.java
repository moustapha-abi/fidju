package sn.fidju.driver;

import java.sql.Types;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import sn.fidju.shared.IdGenerator;

/**
 * Trace d'accès aux encaissements d'une remise de caisse (table {@code cash_handover_access_traces}, migration V27 ;
 * contrat 3.5.1, {@code listCashHandoverPayments} ; ADR 0046, points 5 et 6) : une ligne par réponse {@code 200}, page
 * suivante comprise.
 *
 * <p>Contenu limité aux identifiants : qui a consulté ({@code sub} du jeton), quelle remise, quand (heure du cœur, UTC).
 * Jamais un nom, un numéro de téléphone, un motif d'écart, un montant, un identifiant de paiement ou de course, ni le
 * curseur : la signature de {@link #record} ne les reçoit pas.
 *
 * <p>Écrite dans la transaction de la lecture, par la même connexion que JPA : si l'écriture échoue, l'exception remonte,
 * la lecture échoue en erreur serveur et aucun encaissement n'est rendu (question 42 du contrat). Les lignes sont
 * conservées 3 mois ({@link CashHandoverAccessTracePurge}).
 */
@Component
class CashHandoverAccessTrace {

    private static final String INSERT = "INSERT INTO fidju.cash_handover_access_traces"
            + " (id, cash_handover_id, accessed_by_user_id, accessed_at)"
            + " VALUES (:id, :cashHandoverId, :readerId, :accessedAt)";

    private final NamedParameterJdbcTemplate jdbc;
    private final IdGenerator ids;

    CashHandoverAccessTrace(NamedParameterJdbcTemplate jdbc, IdGenerator ids) {
        this.jdbc = jdbc;
        this.ids = ids;
    }

    /**
     * Écrit la ligne d'une consultation.
     *
     * @param cashHandoverId remise consultée
     * @param readerId appelant ({@code sub} du jeton)
     * @param accessedAt heure de la consultation, horloge du cœur
     */
    void record(UUID cashHandoverId, UUID readerId, Instant accessedAt) {
        Objects.requireNonNull(cashHandoverId, "cashHandoverId");
        Objects.requireNonNull(readerId, "readerId");
        Objects.requireNonNull(accessedAt, "accessedAt");
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("id", ids.newId())
                .addValue("cashHandoverId", cashHandoverId)
                .addValue("readerId", readerId)
                .addValue("accessedAt", accessedAt.atOffset(ZoneOffset.UTC), Types.TIMESTAMP_WITH_TIMEZONE);
        jdbc.update(INSERT, parameters);
    }
}
