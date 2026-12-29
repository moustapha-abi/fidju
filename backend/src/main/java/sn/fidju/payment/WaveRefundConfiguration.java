package sn.fidju.payment;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Choix de la passerelle de remboursement Wave ({@code fidju.payment.wave.refund.provider}). Vide : mode
 * {@code PROVIDER} fermé. {@code fake} est refusé avec le fournisseur de paiement {@code wave} : un remboursement
 * fictif d'un paiement réel serait enregistré comme effectué.
 */
@Configuration(proxyBeanMethods = false)
class WaveRefundConfiguration {

    static final String PROPERTY = "fidju.payment.wave.refund.provider";

    private static final Logger log = LoggerFactory.getLogger(WaveRefundConfiguration.class);

    @Bean
    WaveRefundGateway waveRefundGateway(
            @Value("${" + PROPERTY + ":}") String provider,
            @Value("${fidju.payment.wave.checkout.provider:}") String checkoutProvider) {
        return gateway(provider, checkoutProvider);
    }

    static WaveRefundGateway gateway(String provider, String checkoutProvider) {
        String chosen = provider == null ? "" : provider.trim();
        if (chosen.isEmpty()) {
            return new DisabledWaveRefundGateway();
        }
        if (!"fake".equals(chosen)) {
            throw new IllegalStateException(PROPERTY + " doit être vide ou « fake ».");
        }
        if (checkoutProvider != null && "wave".equals(checkoutProvider.trim())) {
            throw new IllegalStateException(PROPERTY + " : « fake » est refusé avec le paiement Wave « wave ».");
        }
        log.warn("Remboursement Wave : bouchon, aucun argent n'est rendu.");
        return new FakeWaveRefundGateway();
    }
}
