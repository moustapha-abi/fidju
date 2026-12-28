package sn.fidju.account;

import java.sql.Types;
import java.time.Clock;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import sn.fidju.shared.PhoneNumber;

/**
 * Nom d'utilisateur Keycloak d'un passager : <b>opaque</b>, jamais son numéro (ADR 0086, « Choix techniques » :
 * Keycloak recopierait le numéro dans ses journaux). Table {@code passenger_keycloak_usernames} (migration V55).
 *
 * <p><b>Un nom aléatoire</b> ({@link UUID#randomUUID()} : 122 bits tirés d'un générateur cryptographique) <b>retenu pour le
 * numéro</b>. Ce n'est ni un hachage du numéro (les numéros sénégalais sont peu nombreux : essayer tous les numéros
 * retrouverait le numéro d'un nom lu dans un journal), ni une empreinte à clé (un secret de plus à garder, à faire
 * tourner et à ne jamais perdre). Le prix : une table, parce que ce nom est aussi la clé de reprise.
 *
 * <p><b>Pourquoi le retenir avant l'appel à Keycloak.</b> Une création interrompue (réponse perdue, échec avant
 * l'attribution des rôles ou avant l'écriture locale) laisse un compte dans Keycloak ; la connexion suivante du même
 * numéro doit le retrouver, par son nom d'utilisateur, au lieu d'en créer un second. Le nom est donc écrit et
 * <b>validé dans une transaction séparée</b> ({@link #reserve}, {@code REQUIRES_NEW}) avant tout appel qui crée le
 * compte : si la transaction de la connexion est annulée ensuite, la réservation reste. Elle est relue à la reprise
 * ({@link #reserve} rend le nom déjà retenu), et <b>supprimée dans la transaction qui écrit la ligne locale</b>
 * ({@link #release}) : un numéro qui a son compte passager n'a plus de réservation.
 *
 * <p><b>Connexions.</b> {@link #reserve} prend une seconde connexion de la base pendant que l'appelante tient la
 * sienne et le verrou consultatif du numéro. C'est déjà le cas de chaque ligne du journal d'audit Keycloak
 * ({@link KeycloakAdminJournal}, {@code REQUIRES_NEW}) : une connexion de passager en cours en tient donc au plus deux, et
 * jamais plus qu'avant. Aucune attente de verrou entre les deux : la transaction séparée ne touche que cette table, et
 * ses seules lignes sont celles du numéro, que le verrou consultatif réserve à l'appelante. Elle ne peut donc attendre
 * que la réserve de connexions (délai de {@code HikariCP}), et alors la connexion échoue avant tout appel à Keycloak :
 * rien n'a été créé, la reprise est sans effet. Contrairement à une ligne du journal d'audit, un échec ici n'est pas
 * avalé : sans nom retenu, aucun compte ne doit être créé.
 *
 * <p><b>Conservation.</b> Une réservation laissée par un échec garde le numéro tant que le compte n'est pas écrit, mais
 * 30 jours au plus après sa création ({@code reserved_at}, qu'une reprise ne renouvelle pas) : {@link
 * PassengerUsernamePurge} la supprime ensuite (décision du product owner titulaire du 16 décembre 2026, pull request
 * #673). La supprimer ne fait pas perdre de compte, mais une connexion qui reprend après la purge tire un nouveau nom : si
 * un compte Keycloak existait sous l'ancien nom, il n'est plus retrouvé et reste sans ligne locale, un second compte étant
 * créé. La purge ne touche jamais un numéro dont une connexion est en cours (verrou du numéro).
 *
 * <p>Journaux : jamais le numéro. Le nom lui-même n'est pas journalisé non plus (il identifie le compte dans Keycloak).
 */
@Component
class PassengerUsernames {

    private static final String INSERT = "INSERT INTO fidju.passenger_keycloak_usernames"
            + " (phone_number, username, reserved_at) VALUES (:phoneNumber, :username, :reservedAt)"
            + " ON CONFLICT (phone_number) DO NOTHING";

    private static final String SELECT =
            "SELECT username FROM fidju.passenger_keycloak_usernames WHERE phone_number = :phoneNumber";

    private static final String DELETE =
            "DELETE FROM fidju.passenger_keycloak_usernames WHERE phone_number = :phoneNumber";

    private final NamedParameterJdbcTemplate jdbc;
    private final TransactionTemplate newTransaction;
    private final Clock clock;

    PassengerUsernames(NamedParameterJdbcTemplate jdbc, PlatformTransactionManager transactionManager, Clock clock) {
        this.jdbc = jdbc;
        this.newTransaction = new TransactionTemplate(transactionManager);
        this.newTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.clock = clock;
    }

    /**
     * Nom d'utilisateur Keycloak retenu pour ce numéro : celui déjà réservé (reprise), sinon un nouveau nom aléatoire,
     * écrit et <b>validé dans sa propre transaction</b> avant le retour. À appeler sous le verrou consultatif du numéro
     * ({@link StaffUserRepository#lockPhoneNumber}), qui sérialise la suite (recherche, création, rôles, ligne locale).
     * La clé primaire garantit déjà un seul nom par numéro : deux appels simultanés liraient le même.
     */
    String reserve(PhoneNumber phoneNumber) {
        UUID username = newTransaction.execute(status -> {
            jdbc.update(INSERT, new MapSqlParameterSource()
                    .addValue("phoneNumber", phoneNumber.value())
                    .addValue("username", UUID.randomUUID())
                    .addValue(
                            "reservedAt",
                            clock.instant().truncatedTo(ChronoUnit.MILLIS).atOffset(ZoneOffset.UTC),
                            Types.TIMESTAMP_WITH_TIMEZONE));
            return jdbc.queryForObject(
                    SELECT, new MapSqlParameterSource("phoneNumber", phoneNumber.value()), UUID.class);
        });
        return username.toString();
    }

    /**
     * Supprime la réservation de ce numéro, <b>dans la transaction de l'appelante</b> : à appeler avec l'écriture de la
     * ligne locale du compte, pour que les deux soient validées ensemble. Sans effet s'il n'y en a pas.
     */
    void release(PhoneNumber phoneNumber) {
        jdbc.update(DELETE, new MapSqlParameterSource("phoneNumber", phoneNumber.value()));
    }
}
