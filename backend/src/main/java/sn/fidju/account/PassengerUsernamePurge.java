package sn.fidju.account;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import sn.fidju.shared.PhoneNumber;

/**
 * Conservation des noms d'utilisateur Keycloak retenus pour un numéro ({@link PassengerUsernames}, table {@code
 * passenger_keycloak_usernames}, migration V55) : une ligne laissée par une première connexion échouée est conservée 30
 * jours après sa réservation ({@link PassengerUsernameRetentionProperties} ; décision du product owner titulaire du 16
 * décembre 2026, pull request #673, choix A), puis supprimée. Même mécanisme que les autres purges du cœur
 * ({@code CashHandoverAccessTracePurge}, {@code AccountIdempotentResponsePurge}) : une tâche planifiée une fois par
 * heure, la première une heure après le démarrage, une limite calculée avec l'heure du cœur ({@link Clock}), une ligne
 * réservée exactement à la limite gardée, un journal qui ne donne qu'un nombre de lignes.
 *
 * <p><b>Une connexion en cours n'est jamais cassée.</b> Une première connexion tient le verrou consultatif du numéro
 * ({@link StaffUserRepository#lockPhoneNumber}) pendant tous ses appels à Keycloak, de la lecture du nom retenu à
 * l'écriture de la ligne locale. La purge prend ce même verrou, <b>sans attendre</b> ({@code pg_try_advisory_xact_lock}),
 * pour chaque numéro à supprimer, dans une transaction par numéro :
 *
 * <ul>
 *   <li>verrou obtenu : aucune connexion de ce numéro n'est en cours ; la ligne est supprimée (la condition d'âge est
 *       relue sous le verrou) et le verrou est libéré à la validation. Une connexion qui arrive ensuite attend la fin de
 *       cette suppression, ne trouve plus de nom retenu et en tire un nouveau ;
 *   <li>verrou refusé : une connexion de ce numéro est en cours (ou une opération du personnel sur ce numéro) ; la ligne est
 *       laissée, et reprise à la purge suivante. La purge n'attend jamais : elle ne retient donc pas de connexion de la
 *       base pendant les appels à Keycloak, et ne peut pas fermer de cycle d'attente avec les verrous décrits dans
 *       {@link StaffUserRepository#lockPhoneNumber}.
 * </ul>
 *
 * <p><b>Plusieurs instances du cœur.</b> Comme les autres purges, aucune élection : chaque instance lance la sienne. La
 * suppression est idempotente (une ligne déjà supprimée n'est plus trouvée), et le verrou du numéro, pris sans attendre,
 * fait qu'une seule instance supprime une ligne donnée ; l'autre passe son tour.
 *
 * <p><b>Ce que la suppression laisse.</b> Un compte Keycloak créé sous le nom supprimé, sans ligne locale (création
 * interrompue, voir {@link PassengerAccounts}), n'est plus retrouvé : la connexion suivante du même numéro tire un
 * nouveau nom et crée un second compte. Le premier reste dans Keycloak, sans lien avec un numéro (son nom est opaque).
 *
 * <p>Journaux : seulement des nombres de lignes et la limite. Jamais un numéro ni un nom d'utilisateur.
 *
 * <p>{@code fidju_app} garde {@code SELECT} et {@code DELETE} sur la table ({@code afterMigrate.sql} ne retire que
 * {@code UPDATE} et {@code TRUNCATE}). Aucun index sur {@code reserved_at} : la table ne contient que des échecs ou des
 * connexions en cours, quelques lignes au volume du pilote ; un parcours horaire coûte moins qu'un index tenu à chaque
 * réservation.
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@EnableConfigurationProperties(PassengerUsernameRetentionProperties.class)
class PassengerUsernamePurge {

    private static final Logger log = LoggerFactory.getLogger(PassengerUsernamePurge.class);

    private static final String SELECT_EXPIRED =
            "SELECT phone_number FROM fidju.passenger_keycloak_usernames WHERE reserved_at < :cutoff";

    private static final String TRY_LOCK = "SELECT pg_try_advisory_xact_lock(:key)";

    /** La condition d'âge est relue sous le verrou : la ligne a pu être remplacée entre la lecture et le verrou. */
    private static final String DELETE =
            "DELETE FROM fidju.passenger_keycloak_usernames WHERE phone_number = :phoneNumber AND reserved_at < :cutoff";

    /**
     * Résultat d'un passage.
     *
     * @param deleted lignes supprimées
     * @param skipped lignes à supprimer laissées pour la fois suivante, parce que le numéro est verrouillé par une
     *     connexion en cours
     */
    record Result(int deleted, int skipped) {}

    private final NamedParameterJdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final PassengerUsernameRetentionProperties properties;
    private final Clock clock;

    PassengerUsernamePurge(
            NamedParameterJdbcTemplate jdbc,
            PlatformTransactionManager transactionManager,
            PassengerUsernameRetentionProperties properties,
            Clock clock) {
        this.jdbc = jdbc;
        this.transaction = new TransactionTemplate(transactionManager);
        this.properties = properties;
        this.clock = clock;
    }

    @Scheduled(initialDelay = 1, fixedDelay = 1, timeUnit = TimeUnit.HOURS)
    public void purgeOnSchedule() {
        purge();
    }

    /**
     * Supprime les noms retenus depuis plus longtemps que la durée de conservation, sauf ceux dont le numéro est
     * verrouillé par une connexion en cours.
     *
     * @return nombre de lignes supprimées et laissées pour plus tard
     */
    Result purge() {
        Instant cutoff = cutoff(clock.instant());
        var cutoffParameter = cutoff.atOffset(ZoneOffset.UTC);
        List<String> expired =
                jdbc.queryForList(SELECT_EXPIRED, new MapSqlParameterSource("cutoff", cutoffParameter), String.class);
        int deleted = 0;
        int skipped = 0;
        for (String phoneNumber : expired) {
            Boolean removed = transaction.execute(status -> deleteIfIdle(phoneNumber, cutoffParameter));
            if (removed == null) {
                skipped++;
            } else if (removed) {
                deleted++;
            }
        }
        if (deleted > 0 || skipped > 0) {
            log.info(
                    "{} nom(s) d'utilisateur retenu(s) supprimé(s), {} laissé(s) (connexion en cours) : réservation"
                            + " antérieure à {} (conservation {}).",
                    deleted,
                    skipped,
                    cutoff,
                    properties.retention());
        }
        return new Result(deleted, skipped);
    }

    /** Vrai si la ligne est supprimée, faux si elle n'existe plus ou est trop récente, {@code null} si le numéro est verrouillé. */
    private Boolean deleteIfIdle(String phoneNumber, Object cutoff) {
        long key = StaffUserRepository.phoneLockKey(PhoneNumber.of(phoneNumber));
        Boolean locked = jdbc.queryForObject(TRY_LOCK, new MapSqlParameterSource("key", key), Boolean.class);
        if (!Boolean.TRUE.equals(locked)) {
            return null;
        }
        return jdbc.update(
                        DELETE,
                        new MapSqlParameterSource()
                                .addValue("phoneNumber", phoneNumber)
                                .addValue("cutoff", cutoff))
                > 0;
    }

    /** Limite de conservation : une ligne réservée avant cet instant est supprimée ; à l'instant exact, elle est gardée. */
    Instant cutoff(Instant now) {
        return now.minus(properties.retention());
    }
}
