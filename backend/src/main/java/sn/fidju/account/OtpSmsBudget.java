package sn.fidju.account;

import java.time.Clock;
import java.time.Duration;
import java.util.Optional;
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
 * <p>Sans configuration, la limite ne refuse rien ici : c'est la route {@code requestOtp} qui reste fermée
 * ({@code OtpRequestAccess}), jamais ouverte sans limite.
 */
@Component
class OtpSmsBudget {

    private final Clock clock;
    private final Integer limit;
    private final long windowMillis;
    private long windowStartMillis;
    private int count;

    OtpSmsBudget(OtpProperties properties, Clock clock) {
        this.clock = clock;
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
        }
        if (count < limit) {
            count++;
            return Optional.empty();
        }
        return Optional.of(Duration.ofMillis(Math.max(1, windowStartMillis + windowMillis - now)));
    }
}
