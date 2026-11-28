package sn.fidju.account;

import java.sql.Types;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import sn.fidju.shared.IdGenerator;

/**
 * Journal des modifications d'un compte chauffeur ou back-office (table {@code staff_user_changes}, migration V30 ;
 * contrat, {@code updateUser} : « Action journalisée ») : une ligne par réponse {@code 200}.
 *
 * <p>Contenu limité aux identifiants et aux noms de champs : quel compte ({@code userId}), qui ({@code sub} du jeton de
 * l'administrateur), quand (heure du cœur, UTC), quels champs du schéma {@code UserUpdate} ont changé
 * ({@link StaffUserUpdate.Field}). Jamais une valeur, ni ancienne ni nouvelle : la signature de {@link #record} ne les
 * reçoit pas.
 *
 * <p>Écrit dans la transaction de la modification, par la même connexion que le dépôt des comptes : si l'écriture
 * échoue, la modification est annulée (même choix que {@link StaffUserAccessTrace}). Durée de conservation non fixée
 * (question ouverte de l'ADR 0041) : aucune purge.
 */
@Component
class StaffUserChangeTrace {

    private static final String INSERT = "INSERT INTO fidju.staff_user_changes"
            + " (id, user_id, changed_by_user_id, changed_at, changed_fields)"
            + " VALUES (:id, :userId, :authorId, :changedAt,"
            + " CAST(string_to_array(:fields, ',') AS varchar(40)[]))";

    private final NamedParameterJdbcTemplate jdbc;
    private final IdGenerator ids;

    StaffUserChangeTrace(NamedParameterJdbcTemplate jdbc, IdGenerator ids) {
        this.jdbc = jdbc;
        this.ids = ids;
    }

    /**
     * Écrit la ligne d'une modification.
     *
     * @param userId compte modifié
     * @param authorId administrateur ({@code sub} du jeton)
     * @param changedAt heure de la modification, horloge du cœur
     * @param fields champs changés, dans l'ordre du schéma ; vide si rien n'a changé
     */
    void record(UUID userId, UUID authorId, Instant changedAt, List<StaffUserUpdate.Field> fields) {
        Objects.requireNonNull(userId, "userId");
        Objects.requireNonNull(authorId, "authorId");
        Objects.requireNonNull(changedAt, "changedAt");
        String names = String.join(",", fields.stream().map(StaffUserUpdate.Field::contractName).toList());
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("id", ids.newId())
                .addValue("userId", userId)
                .addValue("authorId", authorId)
                .addValue("changedAt", changedAt.atOffset(ZoneOffset.UTC), Types.TIMESTAMP_WITH_TIMEZONE)
                .addValue("fields", names, Types.VARCHAR);
        jdbc.update(INSERT, parameters);
    }
}
