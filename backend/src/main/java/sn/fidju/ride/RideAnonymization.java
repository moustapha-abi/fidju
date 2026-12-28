package sn.fidju.ride;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.Period;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.EnumerablePropertySource;
import org.springframework.core.env.Environment;
import org.springframework.core.env.PropertySource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Anonymisation des courses à 12 mois (L1-RID-05 parties 2 et 3, issue #322 ; modèle {@code
 * docs/conception/anonymisation-courses.md}, sections 3, 5 et 7 ; ADR 0063, décisions 11 à 17, 19 et 20).
 *
 * <p>Une course dont la création ({@code created_at}) est antérieure à l'heure du cœur ({@link Clock}) moins la durée
 * de conservation perd, <strong>dans une seule instruction {@code UPDATE}</strong>, le nom, le numéro, la langue du
 * client, l'indication au chauffeur, les repères, les points et libellés du départ et de l'arrivée et le motif
 * d'annulation ; son marqueur {@code anonymized_at} est posé et sa {@code revision} avance de 1. Aucune course n'est
 * donc jamais marquée anonymisée en gardant un lieu précis (contrainte {@code rides_anonymized_ck} et garde V38). Tous
 * les statuts sont concernés, y compris les statuts non terminaux. {@code version}, {@code ride_events}, les montants,
 * {@code payments} et {@code cash_handovers} ne sont pas touchés ; aucun événement ni message STOMP n'est publié.
 *
 * <p><strong>Planification</strong> : une passe par heure, la première une heure après le démarrage, comme les autres
 * purges du cœur ({@link #anonymizeOnSchedule()}).
 *
 * <p>Traitement par lots, chacun dans sa transaction, jusqu'à un lot vide : sélection {@code FOR UPDATE SKIP LOCKED}
 * (une course verrouillée par une autre transaction est reprise à la passe suivante), puis mise à jour avec la même
 * condition {@code anonymized_at IS NULL}. Le journal applicatif ne donne que le nombre et la limite : jamais
 * d'identifiant, de numéro, de nom ni de coordonnée.
 *
 * <p><strong>Mesures</strong> (Micrometer), que la supervision lira pour voir un échec répété :
 *
 * <ul>
 *   <li>{@code fidju.ride.anonymization.failures} : compteur des passes en échec, étiquette {@code constraint} (nom de la
 *       contrainte, ou {@code inconnue}) ;
 *   <li>{@code fidju.ride.anonymization.rides} : compteur des courses anonymisées, lot par lot (les lots validés avant
 *       un échec comptent) ;
 *   <li>{@code fidju.ride.anonymization.failures.consecutive} : jauge des passes en échec d'affilée, remise à 0 par une
 *       passe réussie ;
 *   <li>{@code fidju.ride.anonymization.last.success} : jauge de la fin de la dernière passe réussie, en secondes depuis
 *       l'époque ; {@code NaN} tant qu'aucune passe n'a réussi.
 * </ul>
 *
 * <p>Les jauges vivent en mémoire : un redémarrage les remet à 0 et {@code NaN}. Les mesures ne touchent ni la santé ni
 * la disponibilité du cœur. Aucune étiquette ne porte de donnée d'une course.
 *
 * <p>Contrôles au démarrage (sections 5.2 et 5.6) : la durée ne dépasse pas 12 mois, dépasse 364 jours (maximum de
 * {@code unpaidRideListingDays}), et reste strictement au-dessus de toute durée {@code
 * fidju.<module>.idempotent-responses.retention} du cœur. Ces durées sont lues dans l'environnement, sans importer les
 * classes des autres modules.
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@EnableConfigurationProperties(RideAnonymizationProperties.class)
class RideAnonymization {

    private static final Logger log = LoggerFactory.getLogger(RideAnonymization.class);

    static final String METER_FAILURES = "fidju.ride.anonymization.failures";
    static final String METER_RIDES = "fidju.ride.anonymization.rides";
    static final String METER_CONSECUTIVE_FAILURES = "fidju.ride.anonymization.failures.consecutive";
    static final String METER_LAST_SUCCESS = "fidju.ride.anonymization.last.success";

    /** Modules du cœur qui mémorisent des réponses ; les autres sont découverts dans l'environnement. */
    static final List<String> KNOWN_IDEMPOTENT_MODULES = List.of(
            "account", "dispatch", "driver", "notification", "payment", "pricing", "ride", "safety", "tracking");

    private static final Pattern IDEMPOTENT_RETENTION =
            Pattern.compile("^fidju\\.([a-z0-9-]+)\\.idempotent-responses\\.retention$");
    /** Le nom capturé a la forme d'un identifiant PostgreSQL non cité (63 caractères au plus) : un nombre est rejeté. */
    private static final Pattern CONSTRAINT = Pattern.compile(
            "(?:constraint|contrainte)[^\"\u00ab\u00bb\\n]{0,40}[\"\u00ab\u00bb]\\s*([A-Za-z_][A-Za-z0-9_]{0,62})\\s*[\"\u00ab\u00bb]");

    /** Plus long séjour d'une course impayée dans la liste : 364 jours (contrat 3.8.0, ADR 0061, décision 9). */
    private static final Duration UNPAID_LISTING_MAX = Duration.ofDays(364);

    private static final String SELECT_DUE = "SELECT id FROM fidju.rides"
            + " WHERE anonymized_at IS NULL AND created_at < :cutoff"
            + " ORDER BY created_at, id LIMIT :batch FOR UPDATE SKIP LOCKED";

    private static final String ANONYMIZE = "UPDATE fidju.rides SET customer_phone = NULL, customer_name = NULL,"
            + " customer_language = NULL, driver_note = NULL, pickup_landmark_id = NULL, dropoff_landmark_id = NULL,"
            + " pickup_point = NULL, pickup_label = NULL, dropoff_point = NULL, dropoff_label = NULL,"
            + " cancellation_reason = NULL, anonymized_at = :now, revision = revision + 1"
            + " WHERE id IN (:ids) AND anonymized_at IS NULL";

    private final NamedParameterJdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final RideAnonymizationProperties properties;
    private final Clock clock;
    private final MeterRegistry meters;
    private final Counter anonymizedRides;
    private final AtomicInteger consecutiveFailures = new AtomicInteger();
    private final AtomicReference<Instant> lastSuccess = new AtomicReference<>();

    RideAnonymization(
            NamedParameterJdbcTemplate jdbc,
            PlatformTransactionManager transactionManager,
            RideAnonymizationProperties properties,
            Clock clock,
            Environment environment,
            MeterRegistry meters) {
        this.jdbc = jdbc;
        this.transaction = new TransactionTemplate(transactionManager);
        this.properties = properties;
        this.clock = clock;
        checkStartup(properties, clock.instant(), idempotentRetentions(environment));
        this.meters = meters;
        this.anonymizedRides = Counter.builder(METER_RIDES)
                .description("Courses anonymisées")
                .register(meters);
        Gauge.builder(METER_CONSECUTIVE_FAILURES, consecutiveFailures, AtomicInteger::get)
                .description("Passes d'anonymisation en échec d'affilée")
                .register(meters);
        Gauge.builder(METER_LAST_SUCCESS, lastSuccess, RideAnonymization::epochSeconds)
                .description("Fin de la dernière passe d'anonymisation réussie, en secondes depuis l'époque")
                .baseUnit("seconds")
                .register(meters);
    }

    /**
     * Résultat d'une passe.
     *
     * @param rides nombre de courses anonymisées
     * @param batches nombre de lots non vides, donc de transactions qui ont écrit
     * @param cutoff limite appliquée : une course créée avant cet instant est due
     */
    record Outcome(int rides, int batches, Instant cutoff) {}

    /** Passe horaire, la première une heure après le démarrage (comme {@code PlannedShiftJournalPurge}). */
    @Scheduled(initialDelay = 1, fixedDelay = 1, timeUnit = TimeUnit.HOURS)
    public void anonymizeOnSchedule() {
        anonymize();
    }

    /**
     * Anonymise toutes les courses échues (client, lieux et motif ensemble), par lots successifs.
     *
     * @return le nombre de courses traitées, de lots et la limite appliquée
     */
    Outcome anonymize() {
        Instant now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        Instant cutoff = cutoff(now);
        int rides = 0;
        int batches = 0;
        try {
            while (true) {
                Integer done = transaction.execute(status -> anonymizeBatch(cutoff, now));
                if (done == null || done == 0) {
                    break;
                }
                anonymizedRides.increment(done);
                rides += done;
                batches++;
            }
        } catch (DataAccessException e) {
            // Le message de PostgreSQL peut citer la ligne : seul le nom de la contrainte est journalisé.
            String constraint = constraintOf(e);
            recordFailure(constraint);
            log.error("Anonymisation des courses interrompue après {} course(s) : contrainte {}.", rides, constraint);
            throw new IllegalStateException("Anonymisation des courses interrompue : contrainte " + constraint);
        } catch (RuntimeException e) {
            // Par exemple, transaction impossible à ouvrir : la passe échoue aussi, l'erreur suit son cours.
            recordFailure(constraintOf(e));
            throw e;
        }
        consecutiveFailures.set(0);
        lastSuccess.set(clock.instant());
        if (rides > 0) {
            log.info(
                    "{} course(s) anonymisée(s) : création antérieure à {} (conservation {}).",
                    rides,
                    cutoff,
                    properties.retention());
        }
        return new Outcome(rides, batches, cutoff);
    }

    private void recordFailure(String constraint) {
        Counter.builder(METER_FAILURES)
                .description("Passes d'anonymisation en échec")
                .tag("constraint", constraint)
                .register(meters)
                .increment();
        consecutiveFailures.incrementAndGet();
    }

    private static double epochSeconds(AtomicReference<Instant> instant) {
        Instant value = instant.get();
        return value == null ? Double.NaN : value.getEpochSecond();
    }

    private int anonymizeBatch(Instant cutoff, Instant now) {
        List<UUID> ids = jdbc.queryForList(
                SELECT_DUE,
                new MapSqlParameterSource("cutoff", cutoff.atOffset(ZoneOffset.UTC)).addValue("batch", properties.batchSize()),
                UUID.class);
        if (ids.isEmpty()) {
            return 0;
        }
        return jdbc.update(ANONYMIZE, new MapSqlParameterSource("ids", ids).addValue("now", now.atOffset(ZoneOffset.UTC)));
    }

    /** Limite d'anonymisation : une course créée avant cet instant est due (heure du cœur, UTC, moins la durée). */
    Instant cutoff(Instant now) {
        return cutoff(now, properties.retention());
    }

    private static Instant cutoff(Instant now, Period retention) {
        return now.atOffset(ZoneOffset.UTC).minus(retention).toInstant();
    }

    // ---------------------------------------------------------------- contrôles au démarrage

    /** Refuse de démarrer si la durée sort des bornes de la politique ; ne cite aucune donnée personnelle. */
    static void checkStartup(
            RideAnonymizationProperties properties, Instant now, Map<String, Duration> idempotentRetentions) {
        Duration span = Duration.between(cutoff(now, properties.retention()), now);
        Duration twelveMonths = Duration.between(cutoff(now, Period.ofMonths(12)), now);
        if (span.compareTo(twelveMonths) > 0) {
            throw new IllegalStateException("fidju.ride.anonymization.retention ne peut pas dépasser 12 mois (politique de"
                    + " confidentialité), reçu : " + properties.retention());
        }
        if (span.compareTo(UNPAID_LISTING_MAX) <= 0) {
            throw new IllegalStateException("fidju.ride.anonymization.retention doit dépasser 364 jours, maximum du séjour"
                    + " d'une course dans la liste des courses non payées (unpaidRideListingDays), reçu : "
                    + properties.retention());
        }
        idempotentRetentions.forEach((property, retention) -> {
            if (retention.compareTo(span) >= 0) {
                throw new IllegalStateException(property + " (" + retention + ") doit rester inférieure à"
                        + " fidju.ride.anonymization.retention (" + properties.retention() + ") : une réponse mémorisée"
                        + " garderait une copie non anonymisée d'une course.");
            }
        });
    }

    /**
     * Durées {@code fidju.<module>.idempotent-responses.retention} réglées dans l'environnement : les modules connus,
     * plus tout module dont la propriété apparaît dans une source. Une durée non réglée prend la valeur par défaut du
     * module (30 jours, 24 heures pour {@code pricing}), toujours inférieure à 12 mois.
     */
    static Map<String, Duration> idempotentRetentions(Environment environment) {
        Set<String> names = new LinkedHashSet<>();
        KNOWN_IDEMPOTENT_MODULES.forEach(module -> names.add("fidju." + module + ".idempotent-responses.retention"));
        if (environment instanceof ConfigurableEnvironment configurable) {
            for (PropertySource<?> source : configurable.getPropertySources()) {
                if (source instanceof EnumerablePropertySource<?> enumerable) {
                    for (String name : enumerable.getPropertyNames()) {
                        if (IDEMPOTENT_RETENTION.matcher(name).matches()) {
                            names.add(name);
                        }
                    }
                }
            }
        }
        Binder binder = Binder.get(environment);
        Map<String, Duration> result = new LinkedHashMap<>();
        for (String name : names) {
            binder.bind(name, Duration.class).ifBound(duration -> result.put(name, duration));
        }
        return result;
    }

    /** Nom de la contrainte violée, lu dans le message de la base (anglais ou français), ou {@code inconnue}. */
    static String constraintOf(Throwable error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            String message = cause.getMessage();
            if (message == null) {
                continue;
            }
            Matcher matcher = CONSTRAINT.matcher(message);
            if (matcher.find()) {
                return matcher.group(1);
            }
            if (message.contains("rides_anonymized_guard")) {
                return "rides_anonymized_guard";
            }
        }
        return "inconnue";
    }
}
