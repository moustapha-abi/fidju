package sn.fidju.payment;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Réglages du paiement Wave en ligne ({@code fidju.payment.wave.checkout}), lus de l'environnement. Valeurs techniques
 * des délais dans {@code application.yml} ; aucune valeur pour la clé et les adresses.
 *
 * @param provider vide (fermé), {@code fake} (faux fournisseur) ou {@code wave} (API de Wave)
 * @param baseUrl adresse de base de l'API Wave
 * @param apiKey clé d'API de test ; jamais journalisée
 * @param successUrl adresse où Wave renvoie le passager après un paiement
 * @param errorUrl adresse où Wave renvoie le passager après un échec ou un abandon
 * @param connectTimeout délai maximal de connexion
 * @param readTimeout échéance de l'échange entier
 * @param defaultSessionTtl durée d'une session dont Wave ne donne pas l'expiration (ADR 0096)
 */
@ConfigurationProperties("fidju.payment.wave.checkout")
record WaveCheckoutProperties(
        String provider,
        String baseUrl,
        String apiKey,
        String successUrl,
        String errorUrl,
        Duration connectTimeout,
        Duration readTimeout,
        Duration defaultSessionTtl) {

    /** La clé n'est jamais écrite. */
    @Override
    public String toString() {
        return "WaveCheckoutProperties[provider=" + provider + "]";
    }
}
