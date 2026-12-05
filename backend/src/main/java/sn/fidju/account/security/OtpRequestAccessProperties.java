package sn.fidju.account.security;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Limite par adresse IP de {@code requestOtp} (préfixe {@code fidju.anonymous-access.request-otp} ; contrat, tag
 * {@code account} : limites par numéro, par adresse IP et globale ; question 10 du contrat).
 *
 * <p><strong>Aucune valeur par défaut</strong> : seuil et fenêtre restent à fixer par le product owner. Sans les deux
 * valeurs, ou sans la limite globale de SMS ({@code fidju.account.otp.global-sms-limit} et
 * {@code global-sms-window}), la route reste <strong>fermée</strong> ({@code 401 UNAUTHENTICATED}, comme avant son
 * ouverture), jamais ouverte sans limite ({@link OtpRequestAccess}). La limite par numéro a ses valeurs par défaut de
 * l'ADR 0031 ({@code fidju.account.otp}).
 *
 * @param perIpLimit appels admis par adresse IP et par fenêtre, rejeux compris (au moins 1)
 * @param perIpWindow durée de la fenêtre (strictement positive)
 */
@ConfigurationProperties("fidju.anonymous-access.request-otp")
record OtpRequestAccessProperties(Integer perIpLimit, Duration perIpWindow) {

    static final String PREFIX = "fidju.anonymous-access.request-otp.";

    OtpRequestAccessProperties {
        if (perIpLimit != null && perIpLimit < 1) {
            throw new IllegalArgumentException(PREFIX + "per-ip-limit doit être au moins 1, reçu : " + perIpLimit);
        }
        if (perIpWindow != null && (perIpWindow.isNegative() || perIpWindow.isZero())) {
            throw new IllegalArgumentException(
                    PREFIX + "per-ip-window doit être une durée strictement positive, reçu : " + perIpWindow);
        }
    }

    boolean isComplete() {
        return perIpLimit != null && perIpWindow != null;
    }

    /** Noms complets des propriétés non renseignées. */
    List<String> missing() {
        List<String> names = new ArrayList<>();
        if (perIpLimit == null) {
            names.add(PREFIX + "per-ip-limit");
        }
        if (perIpWindow == null) {
            names.add(PREFIX + "per-ip-window");
        }
        return names;
    }
}
