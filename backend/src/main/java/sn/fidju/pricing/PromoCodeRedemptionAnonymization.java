package sn.fidju.pricing;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * Efface le numéro du client du journal des usages des codes promotionnels au terme de la durée d'anonymisation des
 * courses ({@link PromoCodeProperties#redemptionPhoneRetention}) : sans elle, l'anonymisation des courses se
 * contournerait par ce journal. La ligne reste (code, course, réduction) ; elle ne compte alors plus dans la limite par
 * numéro. Une fois par heure ; le journal applicatif ne donne que le nombre de lignes.
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
class PromoCodeRedemptionAnonymization {

    private static final Logger log = LoggerFactory.getLogger(PromoCodeRedemptionAnonymization.class);

    static final String ERASE = "UPDATE fidju.promo_code_redemptions SET customer_phone = NULL"
            + " WHERE customer_phone IS NOT NULL AND created_at < :cutoff";

    private final NamedParameterJdbcTemplate jdbc;
    private final PromoCodeProperties properties;
    private final Clock clock;

    PromoCodeRedemptionAnonymization(
            NamedParameterJdbcTemplate jdbc, PromoCodeProperties properties, Clock clock) {
        this.jdbc = jdbc;
        this.properties = properties;
        this.clock = clock;
    }

    @Scheduled(initialDelay = 1, fixedDelay = 1, timeUnit = TimeUnit.HOURS)
    public void eraseOnSchedule() {
        erase();
    }

    /** @return nombre de numéros effacés */
    int erase() {
        Instant cutoff = clock.instant()
                .atOffset(ZoneOffset.UTC)
                .minus(properties.redemptionPhoneRetention())
                .toInstant();
        int erased = jdbc.update(ERASE, new MapSqlParameterSource("cutoff", cutoff.atOffset(ZoneOffset.UTC)));
        if (erased > 0) {
            log.info("{} numéro(s) effacé(s) du journal des usages des codes promotionnels.", erased);
        }
        return erased;
    }
}
