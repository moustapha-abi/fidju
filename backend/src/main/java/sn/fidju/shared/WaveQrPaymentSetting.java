package sn.fidju.shared;

import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Réglage « paiement Wave par QR fixe actif » du cœur (ADR 0089, issue #634, contrat 3.26.0), **inactif par défaut**.
 *
 * <p>Configuration du déploiement, lue une seule fois au démarrage dans la propriété {@code
 * fidju.payment.wave-qr.enabled}, alimentée par la variable d'environnement {@code FIDJU_PAYMENT_WAVE_QR_ENABLED}
 * ({@code application.yml}). Aucune route, aucun écran, aucun message ne le change ni ne le rend : seul un redémarrage
 * du cœur avec une autre valeur le modifie.
 *
 * <p>Valeurs : {@code true} active le réglage ; {@code false}, une valeur absente ou vide (variable définie sans valeur)
 * le laissent inactif. Toute autre valeur (faute de frappe, « oui », « 1 ») empêche le démarrage, avec un message qui
 * nomme la variable : un réglage qui commande l'acceptation d'un paiement ne se devine pas.
 *
 * <p>Porté par ce paquet partagé pour être lu par le module Paiement ({@code declareWaveQrPayment}) et par le module
 * Chauffeurs ({@code Shift.waveQrPaymentEnabled}) sans dépendance de {@code driver} vers {@code payment}.
 */
@Component
public class WaveQrPaymentSetting {

    /** Nom de la variable d'environnement, cité par les messages. */
    public static final String VARIABLE = "FIDJU_PAYMENT_WAVE_QR_ENABLED";

    private static final Logger log = LoggerFactory.getLogger(WaveQrPaymentSetting.class);

    private final boolean enabled;

    /**
     * @param value valeur brute du réglage ({@code true}, {@code false}, vide ou absente)
     * @throws IllegalStateException si la valeur n'est ni vide, ni {@code true}, ni {@code false}
     */
    public WaveQrPaymentSetting(@Value("${fidju.payment.wave-qr.enabled:false}") String value) {
        this.enabled = parse(value);
        log.info(
                "Paiement Wave par QR fixe : {} ({}).",
                enabled ? "ACTIF" : "inactif",
                VARIABLE);
    }

    /** Vrai si les déclarations « payé par Wave » par le QR fixe sont acceptées. */
    public boolean isEnabled() {
        return enabled;
    }

    static boolean parse(String value) {
        String trimmed = value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
        return switch (trimmed) {
            case "", "false" -> false;
            case "true" -> true;
            default -> throw new IllegalStateException(
                    "Valeur invalide pour " + VARIABLE + " (fidju.payment.wave-qr.enabled) : « true » ou « false »"
                            + " attendu, vide ou absente pour inactif.");
        };
    }
}
