package sn.fidju.account;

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
 * Journal des consultations d'un compte chauffeur ou back-office (table {@code staff_user_access_traces}, migration V28 ;
 * contrat, {@code getUser} ; ADR 0041, point 7) : une ligne par réponse {@code 200}.
 *
 * <p>Contenu limité aux identifiants : quel compte a été consulté ({@code userId}), qui l'a consulté ({@code sub} du
 * jeton), quand (heure du cœur, UTC). Jamais un nom, un matricule, un numéro de téléphone, un courriel, un numéro de
 * permis ni aucune autre valeur consultée : la signature de {@link #record} ne les reçoit pas.
 *
 * <p>Écrit dans la transaction de la lecture, par la même connexion que le dépôt des comptes : si l'écriture échoue,
 * l'exception remonte, la lecture échoue en erreur serveur et aucun compte n'est rendu (même choix que la trace d'accès
 * aux encaissements d'une remise, ADR 0048, question 42). Durée de conservation non fixée (question ouverte de l'ADR
 * 0041) : aucune purge.
 */
@Component
class StaffUserAccessTrace {

    private static final String INSERT = "INSERT INTO fidju.staff_user_access_traces"
            + " (id, user_id, accessed_by_user_id, accessed_at)"
            + " VALUES (:id, :userId, :readerId, :accessedAt)";

    private final NamedParameterJdbcTemplate jdbc;
    private final IdGenerator ids;

    StaffUserAccessTrace(NamedParameterJdbcTemplate jdbc, IdGenerator ids) {
        this.jdbc = jdbc;
        this.ids = ids;
    }

    /**
     * Écrit la ligne d'une consultation.
     *
     * @param userId compte consulté
     * @param readerId auteur de la consultation ({@code sub} du jeton)
     * @param accessedAt heure de la consultation, horloge du cœur
     */
    void record(UUID userId, UUID readerId, Instant accessedAt) {
        Objects.requireNonNull(userId, "userId");
        Objects.requireNonNull(readerId, "readerId");
        Objects.requireNonNull(accessedAt, "accessedAt");
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("id", ids.newId())
                .addValue("userId", userId)
                .addValue("readerId", readerId)
                .addValue("accessedAt", accessedAt.atOffset(ZoneOffset.UTC), Types.TIMESTAMP_WITH_TIMEZONE);
        jdbc.update(INSERT, parameters);
    }
}
