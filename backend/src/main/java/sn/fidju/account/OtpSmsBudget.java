package sn.fidju.account;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Limite globale des SMS de code que la plateforme envoie, toutes adresses et tous numéros confondus, contre l'envoi
 * massif de SMS payants (contrat, tag {@code account} ; {@link OtpProperties#globalSmsLimit()}). Fenêtre fixe, en
 * mémoire seulement.
 *
 * <p>Une demande servie y compte une fois, au moment où elle va produire un envoi, y compris pour un numéro de chauffeur
 * ou du back-office dont aucun SMS ne part (sans quoi l'épuisement de la limite révélerait le rôle du numéro). Un rejeu
 * servi depuis la réponse mémorisée n'y passe jamais ; un refus par numéro (blocage, limite par numéro, délai avant
 * renvoi) n'y compte pas.
 *
 * <p>Chaque refus incrémente {@code fidju.account.otp.global-limit.reached} : la limite est épuisable depuis quelques
 * adresses (5 adresses à 20 demandes par 15 minutes suffisent à atteindre 100 SMS par heure), donc elle se surveille
 * (consigne d'exploitation : {@code backend/README.md}, « Route {@code requestOtp} »).
 *
 * <p>Sans configuration, la limite ne refuse rien ici : c'est la route {@code requestOtp} qui reste fermée
 * ({@code OtpRequestAccess}), jamais ouverte sans limite.
 */
@Component
class OtpSmsBudget {

    private static final Logger log = LoggerFactory.getLogger(OtpSmsBudget.class);

    static final String METER_REACHED = "fidju.account.otp.global-limit.reached";

    private final Clock clock;
    private final Counter reached;
    private final Integer limit;
    private final long windowMillis;
    private long windowStartMillis;
    private int count;
    private boolean warned;

    OtpSmsBudget(OtpProperties properties, Clock clock, MeterRegistry meters) {
        this.clock = clock;
        this.reached = Counter.builder(METER_REACHED)
                .description("Demandes de code refusées parce que la limite globale de SMS est atteinte.")
                .register(meters);
        this.limit = properties.hasGlobalSmsLimit() ? properties.globalSmsLimit() : null;
        this.windowMillis = properties.hasGlobalSmsLimit() ? properties.globalSmsWindow().toMillis() : 0;
        this.windowStartMillis = clock.millis();
    }

    /** Vrai si la limite est configurée. */
    boolean isConfigured() {
        return limit != null;
    }

    /**
     * Compte un SMS : vide s'il est admis, sinon le temps avant la fin de la fenêtre. Sans limite configurée, admet
     * tout sans rien compter.
     */
    synchronized Optional<Duration> tryAcquire() {
        if (limit == null) {
            return Optional.empty();
        }
        long now = clock.millis();
        if (now - windowStartMillis >= windowMillis) {
            windowStartMillis = now;
            count = 0;
            warned = false;
        }
        if (count < limit) {
            count++;
            return Optional.empty();
        }
        reached.increment();
        if (!warned) {
            // Un seul avertissement par fenêtre : la limite est atteinte (les refus suivants sont comptés, pas journalisés).
            warned = true;
            log.warn("Limite globale de SMS de code atteinte ({} par {} ms) : les demandes sont refusées jusqu'à la fin de la fenêtre.", limit, windowMillis);
        }
        return Optional.of(Duration.ofMillis(Math.max(1, windowStartMillis + windowMillis - now)));
    }
}
