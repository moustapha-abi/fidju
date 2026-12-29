package sn.fidju.pricing;

import java.nio.ByteBuffer;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import sn.fidju.shared.IdGenerator;

/**
 * Limite des refus de code promotionnel par compte ({@code createPriceEstimate.promoCode}), contre les codes devinés par
 * essais répétés : {@link PromoCodeProperties#maxAttempts} refus par période glissante de
 * {@link PromoCodeProperties#attemptWindow}. Un code accepté ne compte pas (décision du product owner titulaire du
 * 29 décembre 2026, issue #818). Interne au module.
 *
 * <p>Comme la limite de demandes de code SMS par numéro (module {@code account}) : essais en base
 * ({@code promo_code_attempts}, V75, une ligne par refus), donc communs à toutes les instances. Les vérifications d'un
 * même compte passent l'une après l'autre : {@link #requireWithinLimit} prend un verrou consultatif tenu jusqu'à la fin
 * de la transaction, et le refus éventuel est écrit par {@link #recordRefusal} avant qu'il soit rendu. Un appel refusé
 * par la limite n'est pas écrit : il ne prolonge pas l'attente.
 *
 * <p>Journaux : le compte seul, jamais le code saisi ni un numéro.
 */
@Component
class PromoCodeAttempts {

    private static final Logger log = LoggerFactory.getLogger(PromoCodeAttempts.class);

    private static final String LOCK = "SELECT pg_advisory_xact_lock(:key)";
    private static final String DELETE_OWN =
            "DELETE FROM fidju.promo_code_attempts WHERE user_id = :userId AND attempted_at <= :cutoff";
    private static final String RECENT = "SELECT attempted_at FROM fidju.promo_code_attempts"
            + " WHERE user_id = :userId AND attempted_at > :cutoff ORDER BY attempted_at";
    private static final String INSERT = "INSERT INTO fidju.promo_code_attempts (id, user_id, attempted_at)"
            + " VALUES (:id, :userId, :now)";
    private static final String PURGE = "DELETE FROM fidju.promo_code_attempts WHERE attempted_at <= :cutoff";

    private final NamedParameterJdbcTemplate jdbc;
    private final PromoCodeProperties properties;
    private final IdGenerator ids;
    private final Clock clock;

    PromoCodeAttempts(
            NamedParameterJdbcTemplate jdbc, PromoCodeProperties properties, IdGenerator ids, Clock clock) {
        this.jdbc = jdbc;
        this.properties = properties;
        this.ids = ids;
        this.clock = clock;
    }

    /**
     * Contrôle, avant de lire le code, que le compte n'a pas atteint la limite, et garde son verrou jusqu'à la fin de la
     * transaction de l'estimation. N'écrit aucun refus.
     *
     * @throws PromoCodeAttemptsExceededException limite atteinte sur la période : le code n'est pas vérifié
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void requireWithinLimit(UUID userId) {
        jdbc.query(LOCK, new MapSqlParameterSource("key", lockKey(userId)), (RowCallbackHandler) row -> {});
        // Heure relevée une fois le verrou acquis : l'attente d'un essai concurrent n'antidate rien.
        Instant now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        MapSqlParameterSource parameters = new MapSqlParameterSource("userId", userId)
                .addValue("cutoff", utc(now.minus(properties.attemptWindow())));
        jdbc.update(DELETE_OWN, parameters);
        List<Instant> recent = jdbc.query(
                RECENT,
                parameters,
                (row, number) -> row.getObject("attempted_at", OffsetDateTime.class).toInstant());
        int max = properties.maxAttempts();
        if (recent.size() >= max) {
            // Un essai redevient possible quand assez de refus sont sortis de la période.
            Instant leavesWindow = recent.get(recent.size() - max).plus(properties.attemptWindow());
            log.warn("Limite d'essais de code promotionnel atteinte par le compte {}.", userId);
            throw new PromoCodeAttemptsExceededException(Duration.between(now, leavesWindow));
        }
    }

    /** Écrit un refus de code du compte, après {@link #requireWithinLimit} et dans la même transaction. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordRefusal(UUID userId) {
        Instant now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        jdbc.update(INSERT, new MapSqlParameterSource("id", ids.newId())
                .addValue("userId", userId)
                .addValue("now", utc(now)));
    }

    @Scheduled(initialDelay = 1, fixedDelay = 1, timeUnit = TimeUnit.HOURS)
    public void purgeOnSchedule() {
        purge();
    }

    /** Efface les refus sortis de la période, tous comptes confondus : ils ne servent plus. */
    int purge() {
        Instant cutoff = clock.instant().minus(properties.attemptWindow());
        return jdbc.update(PURGE, new MapSqlParameterSource("cutoff", utc(cutoff)));
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }

    private static long lockKey(UUID userId) {
        return ByteBuffer.wrap(EstimateIdempotency.sha256("pricing-promo-attempts:" + userId), 0, Long.BYTES)
                .getLong();
    }
}
