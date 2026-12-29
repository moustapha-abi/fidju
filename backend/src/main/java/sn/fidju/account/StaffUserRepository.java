package sn.fidju.account;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import sn.fidju.shared.Language;
import sn.fidju.shared.PhoneNumber;

/**
 * Accès aux tables {@code users} et {@code user_driver_profiles} (migration V17), par la connexion de la transaction en
 * cours.
 */
@Repository
class StaffUserRepository {

    /** Ligne d'un compte et de son profil chauffeur éventuel. */
    record StoredUser(
            UUID id,
            PhoneNumber phoneNumber,
            String email,
            String firstName,
            String lastName,
            Language language,
            Set<Role> roles,
            boolean enabled,
            Instant createdAt,
            String employeeNumber,
            String licenseNumber) {

        /** Sans donnée personnelle. */
        @Override
        public String toString() {
            return "StoredUser[id=" + id + ", roles=" + roles + ", enabled=" + enabled + "]";
        }
    }

    /** Filtres de {@code listUsers}. */
    record Filter(Role role, Boolean enabled) {}

    /**
     * Comptes listés par {@code listUsers} et lus par {@code getUser} : ceux qui ont au moins un rôle attribuable par
     * l'administrateur. Un compte passager seul n'y figure pas.
     */
    private static final String STAFF_ONLY =
            "u.roles && CAST(ARRAY['DRIVER', 'OPERATOR', 'FLEET_MANAGER', 'SUPPORT', 'ADMIN'] AS varchar(20)[])";

    private static final String SELECT = "SELECT u.id, u.phone_number, u.email, u.first_name, u.last_name, u.language,"
            + " u.roles, u.enabled, u.created_at, p.employee_number, p.license_number"
            + " FROM fidju.users u LEFT JOIN fidju.user_driver_profiles p ON p.user_id = u.id";

    /** Clé du verrou consultatif qui sérialise les créations de comptes (vérification d'unicité puis écriture). */
    static final long DIRECTORY_LOCK_KEY = lockKey("account:user-directory");

    private final NamedParameterJdbcTemplate jdbc;

    StaffUserRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Verrou consultatif de transaction ({@code pg_advisory_xact_lock}) : les créations de comptes passent l'une après
     * l'autre, si bien que la vérification d'unicité faite avant l'appel à Keycloak reste vraie jusqu'à l'écriture.
     */
    void lockDirectory() {
        jdbc.queryForObject(
                "SELECT count(*) FROM (SELECT pg_advisory_xact_lock(:key)) AS directory_lock",
                new MapSqlParameterSource("key", DIRECTORY_LOCK_KEY),
                Long.class);
    }

    /**
     * Verrou consultatif de transaction propre à un numéro : tout ce qui crée un compte pour ce numéro ou le lui attribue
     * (première connexion d'un passager, création d'un compte du personnel, changement de numéro d'un compte du
     * personnel) passe l'un après l'autre, sans empêcher les autres numéros. Rendu à la fin de la transaction.
     *
     * <p>Ordre réel des verrous du module, le même partout : (1) verrou de l'annuaire ({@link #lockDirectory}) ; (2) ligne
     * du compte du personnel ({@link #lockStaffById}, {@code FOR UPDATE}) ; (3) verrous de numéros, dans l'ordre croissant
     * de leur clé ({@link #lockPhoneNumbers}). Une transaction ne prend que certains de ces niveaux, toujours dans cet
     * ordre : création du personnel (1, 3) ; modification d'un compte (1, 2, 3) ; désactivation et réactivation (2
     * seul) ; première connexion du passager (3 seul, puis une insertion d'une nouvelle ligne) ; idempotence : verrou
     * pris sans attendre ({@code pg_try_advisory_xact_lock}), jamais une attente. Pas de cycle : une attente d'un niveau
     * ne peut dépendre que d'une transaction qui tient un niveau antérieur ou le même niveau et n'a besoin, pour finir,
     * que de niveaux postérieurs. La désactivation et la réactivation (2) n'attendent, hors la ligne du compte, que la ligne du service ouvert du chauffeur
     * ({@code DriverAccountDeactivationGuard}, module {@code driver}, {@code FOR UPDATE}) : aucune transaction qui tient
     * cette ligne n'attend une ligne de {@code users}, l'annuaire ou un verrou de numéro (seul le module {@code account}
     * écrit ou verrouille {@code users} et prend ces verrous ; les autres modules ne lisent les comptes que par
     * {@code UserDirectory}, lecture simple qui n'attend aucun verrou) ; la connexion (3) n'attend
     * jamais une ligne de compte du personnel (elle n'écrit qu'une nouvelle ligne, et l'unicité du numéro ne peut
     * l'opposer qu'à une transaction qui tient déjà le verrou de ce même numéro) ; la modification, qui attend le niveau 3
     * en tenant 1 et 2, n'est attendue par aucune transaction qui tienne 3 et réclame 1 ou 2.
     */
    void lockPhoneNumber(PhoneNumber phoneNumber) {
        lockPhoneNumbers(List.of(phoneNumber));
    }

    /**
     * Prend le verrou de chacun de ces numéros, dans l'ordre croissant de la clé de verrou et sans doublon : deux
     * transactions qui visent les mêmes numéros (changement croisé A vers B et B vers A, par exemple) les prennent dans
     * le même ordre, donc ne s'attendent jamais en cercle.
     */
    void lockPhoneNumbers(Collection<PhoneNumber> phoneNumbers) {
        phoneNumbers.stream()
                .map(StaffUserRepository::phoneLockKey)
                .distinct()
                .sorted()
                .forEach(key -> jdbc.queryForObject(
                        "SELECT count(*) FROM (SELECT pg_advisory_xact_lock(:key)) AS phone_number_lock",
                        new MapSqlParameterSource("key", key),
                        Long.class));
    }

    static long phoneLockKey(PhoneNumber phoneNumber) {
        return lockKey("account:passenger:" + phoneNumber.value());
    }

    boolean employeeNumberExists(String employeeNumber) {
        return exists("SELECT EXISTS (SELECT 1 FROM fidju.user_driver_profiles"
                + " WHERE lower(employee_number) = lower(:value))", employeeNumber);
    }

    boolean phoneNumberExists(PhoneNumber phoneNumber) {
        return exists("SELECT EXISTS (SELECT 1 FROM fidju.users WHERE phone_number = :value)", phoneNumber.value());
    }

    /**
     * Vrai si le numéro est celui d'un compte chauffeur ou back-office (au moins un rôle attribuable par
     * l'administrateur), actif ou désactivé. Un numéro de passager ou inconnu donne faux.
     */
    boolean staffPhoneNumberExists(PhoneNumber phoneNumber) {
        return exists("SELECT EXISTS (SELECT 1 FROM fidju.users u WHERE u.phone_number = :value AND " + STAFF_ONLY + ")",
                phoneNumber.value());
    }

    boolean emailExists(String email) {
        return exists("SELECT EXISTS (SELECT 1 FROM fidju.users WHERE lower(email) = lower(:value))", email);
    }

    /** Matricule déjà porté par un autre compte que {@code self} (sans tenir compte de la casse). */
    boolean employeeNumberTakenByOther(String employeeNumber, UUID self) {
        return existsForOther("SELECT EXISTS (SELECT 1 FROM fidju.user_driver_profiles"
                + " WHERE lower(employee_number) = lower(:value) AND user_id <> :self)", employeeNumber, self);
    }

    /** Numéro déjà porté par un autre compte que {@code self}. */
    boolean phoneNumberTakenByOther(PhoneNumber phoneNumber, UUID self) {
        return existsForOther("SELECT EXISTS (SELECT 1 FROM fidju.users WHERE phone_number = :value AND id <> :self)",
                phoneNumber.value(), self);
    }

    /** Courriel déjà porté par un autre compte que {@code self} (sans tenir compte de la casse). */
    boolean emailTakenByOther(String email, UUID self) {
        return existsForOther("SELECT EXISTS (SELECT 1 FROM fidju.users WHERE lower(email) = lower(:value)"
                + " AND id <> :self)", email, self);
    }

    /**
     * Écrit l'état du compte après une modification ({@code updateUser}) : numéro, courriel, prénom, nom, rôles, auteur
     * et heure ; puis le profil chauffeur, créé s'il n'existait pas, s'il a changé. La langue, l'état actif et la date
     * de création ne sont pas touchés.
     */
    void update(UUID id, StaffUserUpdate.Result user, UUID authorId, Instant now) {
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("id", id)
                .addValue("phoneNumber", user.phoneNumber().value())
                .addValue("email", user.email(), Types.VARCHAR)
                .addValue("firstName", user.firstName())
                .addValue("lastName", user.lastName())
                .addValue("roles", user.orderedRoles().stream().map(Role::name).collect(Collectors.joining(",")))
                .addValue("at", now.atOffset(ZoneOffset.UTC), Types.TIMESTAMP_WITH_TIMEZONE)
                .addValue("authorId", authorId);
        jdbc.update("UPDATE fidju.users SET phone_number = :phoneNumber, email = :email, first_name = :firstName,"
                + " last_name = :lastName, roles = CAST(string_to_array(:roles, ',') AS varchar(20)[]),"
                + " updated_at = :at, updated_by_id = :authorId WHERE id = :id", parameters);
        if (user.changes(StaffUserUpdate.Field.EMPLOYEE_NUMBER) || user.changes(StaffUserUpdate.Field.LICENSE_NUMBER)) {
            jdbc.update("INSERT INTO fidju.user_driver_profiles (user_id, employee_number, license_number)"
                            + " VALUES (:id, :employeeNumber, :licenseNumber) ON CONFLICT (user_id) DO UPDATE SET"
                            + " employee_number = EXCLUDED.employee_number, license_number = EXCLUDED.license_number",
                    new MapSqlParameterSource()
                            .addValue("id", id)
                            .addValue("employeeNumber", user.employeeNumber())
                            .addValue("licenseNumber", user.licenseNumber()));
        }
    }

    /** Écrit le compte et, pour un chauffeur, son profil. */
    void insert(UUID id, NewStaffUser user, UUID authorId, Instant now) {
        OffsetDateTime at = now.atOffset(ZoneOffset.UTC);
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("id", id)
                .addValue("phoneNumber", user.phoneNumber().value())
                .addValue("email", user.email(), Types.VARCHAR)
                .addValue("firstName", user.firstName())
                .addValue("lastName", user.lastName())
                .addValue("language", user.language() == null ? null : user.language().code(), Types.VARCHAR)
                .addValue("roles", user.orderedRoles().stream().map(Role::name).collect(Collectors.joining(",")))
                .addValue("enabled", true)
                .addValue("at", at, Types.TIMESTAMP_WITH_TIMEZONE)
                .addValue("authorId", authorId);
        jdbc.update("INSERT INTO fidju.users (id, phone_number, email, first_name, last_name, language, roles, enabled,"
                + " created_at, created_by_id, updated_at, updated_by_id) VALUES (:id, :phoneNumber, :email,"
                + " :firstName, :lastName, :language, CAST(string_to_array(:roles, ',') AS varchar(20)[]), :enabled,"
                + " :at, :authorId, :at, :authorId)", parameters);
        if (user.driver()) {
            jdbc.update("INSERT INTO fidju.user_driver_profiles (user_id, employee_number, license_number)"
                    + " VALUES (:id, :employeeNumber, :licenseNumber)",
                    new MapSqlParameterSource()
                            .addValue("id", id)
                            .addValue("employeeNumber", user.employeeNumber())
                            .addValue("licenseNumber", user.licenseNumber()));
        }
    }

    /** Compte de ce numéro, quels que soient ses rôles et son état (le numéro est unique : V17). */
    Optional<StoredUser> findByPhoneNumber(PhoneNumber phoneNumber) {
        return jdbc.query(SELECT + " WHERE u.phone_number = :phoneNumber",
                        new MapSqlParameterSource("phoneNumber", phoneNumber.value()), ROW_MAPPER)
                .stream()
                .findFirst();
    }

    /**
     * Écrit un compte passager : rôles exactement {@code PASSENGER}, actif, sans nom, sans courriel ni langue (le
     * passager les renseigne ensuite ; migration V54). Le compte est son propre auteur. Sans effet si le numéro ou
     * l'identifiant est déjà pris : l'appelant relit alors le compte.
     *
     * @return vrai si la ligne a été écrite
     */
    boolean insertPassenger(UUID id, PhoneNumber phoneNumber, Instant now) {
        return jdbc.update("INSERT INTO fidju.users (id, phone_number, roles, enabled, created_at, created_by_id,"
                        + " updated_at, updated_by_id) VALUES (:id, :phoneNumber,"
                        + " CAST(ARRAY['PASSENGER'] AS varchar(20)[]), true, :at, :id, :at, :id)"
                        + " ON CONFLICT DO NOTHING",
                new MapSqlParameterSource()
                        .addValue("id", id)
                        .addValue("phoneNumber", phoneNumber.value())
                        .addValue("at", now.atOffset(ZoneOffset.UTC), Types.TIMESTAMP_WITH_TIMEZONE)) == 1;
    }

    /** Compte de cet identifiant, quels que soient ses rôles. */
    Optional<StoredUser> findById(UUID id) {
        return jdbc.query(SELECT + " WHERE u.id = :id", new MapSqlParameterSource("id", id), ROW_MAPPER)
                .stream()
                .findFirst();
    }

    /** Comptes de ces identifiants, quels que soient leurs rôles, en une seule requête ; les inconnus sont absents. */
    List<StoredUser> findAllById(Set<UUID> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        return jdbc.query(
                SELECT + " WHERE u.id IN (:ids)", new MapSqlParameterSource("ids", List.copyOf(ids)), ROW_MAPPER);
    }

    /** Compte chauffeur ou back-office de cet identifiant. */
    Optional<StoredUser> findStaffById(UUID id) {
        return jdbc.query(SELECT + " WHERE u.id = :id AND " + STAFF_ONLY, new MapSqlParameterSource("id", id),
                        ROW_MAPPER)
                .stream()
                .findFirst();
    }

    /**
     * Compte chauffeur ou back-office de cet identifiant, verrouillé jusqu'à la fin de la transaction
     * ({@code SELECT ... FOR UPDATE} de la ligne du compte) : modifications, désactivations et réactivations d'un même
     * compte en série.
     */
    Optional<StoredUser> lockStaffById(UUID id) {
        return jdbc.query(SELECT + " WHERE u.id = :id AND " + STAFF_ONLY + " FOR UPDATE OF u",
                        new MapSqlParameterSource("id", id), ROW_MAPPER)
                .stream()
                .findFirst();
    }

    /** Compte de cet identifiant, verrouillé jusqu'à la fin de la transaction (suppression du compte passager). */
    Optional<StoredUser> lockById(UUID id) {
        return jdbc.query(SELECT + " WHERE u.id = :id FOR UPDATE OF u", new MapSqlParameterSource("id", id), ROW_MAPPER)
                .stream()
                .findFirst();
    }

    /** Supprime la ligne d'un compte sans profil chauffeur (effacement d'un compte passager, L1-ACC-03). */
    void delete(UUID id) {
        jdbc.update("DELETE FROM fidju.users WHERE id = :id", new MapSqlParameterSource("id", id));
    }

    /** État actif du compte, sa ligne verrouillée en partage jusqu'à la fin de la transaction ; vide s'il est inconnu. */
    Optional<Boolean> lockEnabledShared(UUID id) {
        return jdbc.queryForList("SELECT enabled FROM fidju.users WHERE id = :id FOR SHARE",
                        new MapSqlParameterSource("id", id), Boolean.class)
                .stream()
                .findFirst();
    }

    /** Change l'état actif du compte, avec l'auteur et l'heure de la modification. */
    void updateEnabled(UUID id, boolean enabled, UUID authorId, Instant now) {
        jdbc.update("UPDATE fidju.users SET enabled = :enabled, updated_at = :at, updated_by_id = :authorId"
                        + " WHERE id = :id",
                new MapSqlParameterSource()
                        .addValue("id", id)
                        .addValue("enabled", enabled)
                        .addValue("at", now.atOffset(ZoneOffset.UTC), Types.TIMESTAMP_WITH_TIMEZONE)
                        .addValue("authorId", authorId));
    }

    /**
     * Comptes chauffeurs et back-office, du plus récent au plus ancien (date de création, puis identifiant, tous deux
     * décroissants), après {@code after} s'il est donné.
     */
    List<StoredUser> list(Filter filter, UserCursor.Key after, int limit) {
        StringBuilder sql = new StringBuilder(SELECT).append(" WHERE ").append(STAFF_ONLY);
        MapSqlParameterSource parameters = new MapSqlParameterSource("limit", limit);
        if (filter.role() != null) {
            sql.append(" AND CAST(:role AS varchar(20)) = ANY (u.roles)");
            parameters.addValue("role", filter.role().name());
        }
        if (filter.enabled() != null) {
            sql.append(" AND u.enabled = :enabled");
            parameters.addValue("enabled", filter.enabled());
        }
        if (after != null) {
            sql.append(" AND (u.created_at, u.id) < (:afterCreatedAt, :afterId)");
            parameters.addValue(
                    "afterCreatedAt", after.createdAt().atOffset(ZoneOffset.UTC), Types.TIMESTAMP_WITH_TIMEZONE);
            parameters.addValue("afterId", after.id());
        }
        sql.append(" ORDER BY u.created_at DESC, u.id DESC LIMIT :limit");
        return jdbc.query(sql.toString(), parameters, ROW_MAPPER);
    }

    /**
     * Comptes chauffeurs de {@link UserDirectory#findDriversByName} : rôle {@code DRIVER} et profil chauffeur (jointure
     * interne : le matricule est obligatoire dans le schéma {@code Driver} du contrat). Le numéro de permis n'est pas lu.
     */
    private static final String SELECT_DRIVERS = "SELECT u.id, u.phone_number, u.first_name, u.last_name, u.language,"
            + " u.roles, u.enabled, p.employee_number"
            + " FROM fidju.users u JOIN fidju.user_driver_profiles p ON p.user_id = u.id"
            + " WHERE CAST('DRIVER' AS varchar(20)) = ANY (u.roles)";

    /** Clé de tri des chauffeurs : nom, prénom (sans tenir compte de la casse), identifiant. */
    private static final String DRIVER_ORDER_KEY = "(lower(u.last_name), lower(u.first_name), u.id)";

    /**
     * Comptes chauffeurs triés par nom, prénom puis identifiant, après le compte {@code after} s'il est donné (sa clé de
     * tri est relue dans la table : aucun nom ne voyage dans le curseur).
     */
    List<DirectoryUser> listDriversByName(DriverSelection selection, UUID after, int limit) {
        StringBuilder sql = new StringBuilder(SELECT_DRIVERS);
        MapSqlParameterSource parameters = new MapSqlParameterSource("limit", limit);
        if (selection.mode() == DriverSelection.Mode.ONLY) {
            sql.append(" AND u.id IN (:ids)");
            parameters.addValue("ids", List.copyOf(selection.ids()));
        } else if (selection.mode() == DriverSelection.Mode.EXCEPT && !selection.ids().isEmpty()) {
            sql.append(" AND u.id NOT IN (:ids)");
            parameters.addValue("ids", List.copyOf(selection.ids()));
        }
        if (after != null) {
            // Clé de tri relue pour un compte chauffeur seulement : un autre compte donne une page vide, sans que son
            // nom serve de borne.
            sql.append(" AND ").append(DRIVER_ORDER_KEY).append(" > (SELECT lower(a.last_name), lower(a.first_name),"
                    + " a.id FROM fidju.users a JOIN fidju.user_driver_profiles ap ON ap.user_id = a.id"
                    + " WHERE a.id = :after AND CAST('DRIVER' AS varchar(20)) = ANY (a.roles))");
            parameters.addValue("after", after);
        }
        sql.append(" ORDER BY lower(u.last_name), lower(u.first_name), u.id LIMIT :limit");
        return jdbc.query(sql.toString(), parameters, StaffUserRepository::mapDriver);
    }

    /** Vrai si le compte a le rôle {@code DRIVER} et un profil chauffeur (comptes de {@link #listDriversByName}). */
    boolean isDriverAccount(UUID id) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM fidju.users u JOIN fidju.user_driver_profiles p ON p.user_id = u.id"
                        + " WHERE u.id = :id AND CAST('DRIVER' AS varchar(20)) = ANY (u.roles))",
                new MapSqlParameterSource("id", id),
                Boolean.class));
    }

    private static DirectoryUser mapDriver(ResultSet rs, int row) throws SQLException {
        String language = rs.getString("language");
        return new DirectoryUser(
                rs.getObject("id", UUID.class),
                PhoneNumber.of(rs.getString("phone_number")),
                rs.getString("first_name"),
                rs.getString("last_name"),
                language == null ? null : Language.fromCode(language),
                roles(rs.getArray("roles")),
                rs.getBoolean("enabled"),
                rs.getString("employee_number"));
    }

    private boolean existsForOther(String sql, String value, UUID self) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                sql, new MapSqlParameterSource().addValue("value", value).addValue("self", self), Boolean.class));
    }

    private boolean exists(String sql, String value) {
        return Boolean.TRUE.equals(jdbc.queryForObject(sql, new MapSqlParameterSource("value", value), Boolean.class));
    }

    private static final RowMapper<StoredUser> ROW_MAPPER = StaffUserRepository::map;

    private static StoredUser map(ResultSet rs, int row) throws SQLException {
        String language = rs.getString("language");
        return new StoredUser(
                rs.getObject("id", UUID.class),
                PhoneNumber.of(rs.getString("phone_number")),
                rs.getString("email"),
                rs.getString("first_name"),
                rs.getString("last_name"),
                language == null ? null : Language.fromCode(language),
                roles(rs.getArray("roles")),
                rs.getBoolean("enabled"),
                rs.getObject("created_at", OffsetDateTime.class).toInstant(),
                rs.getString("employee_number"),
                rs.getString("license_number"));
    }

    /** Rôles du contrat de la colonne {@code roles} ; un nom inconnu (impossible par {@code users_roles_ck}) est ignoré. */
    private static Set<Role> roles(Array array) throws SQLException {
        Set<Role> roles = EnumSet.noneOf(Role.class);
        for (Object name : (Object[]) array.getArray()) {
            Role.fromName((String) name).ifPresent(roles::add);
        }
        return roles;
    }

    static long lockKey(String text) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            return ByteBuffer.wrap(digest, 0, Long.BYTES).getLong();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
