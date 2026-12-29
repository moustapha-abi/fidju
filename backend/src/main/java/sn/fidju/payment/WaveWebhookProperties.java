package sn.fidju.payment;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Réglages de la notification serveur de Wave ({@code fidju.payment.wave.webhook}).
 *
 * @param secret secret de signature du webhook, lu de l'environnement ; vide, toute notification est refusée ; jamais
 *     journalisé
 * @param tolerance écart maximal entre l'horodatage signé et l'heure du serveur, contre le rejeu (5 minutes, demandé par
 *     la documentation de Wave, {@code L0-H3-gestes-wave-13-novembre.md}, section 9)
 */
@ConfigurationProperties("fidju.payment.wave.webhook")
record WaveWebhookProperties(String secret, Duration tolerance) {

    /** Le secret n'est jamais écrit. */
    @Override
    public String toString() {
        return "WaveWebhookProperties[tolerance=" + tolerance + "]";
    }
}
