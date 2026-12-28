package sn.fidju.account.security;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Limite par adresse IP de {@code verifyOtp} (préfixe {@code fidju.anonymous-access.verify-otp} ; contrat, tag
 * {@code account} : « par adresse IP de l'appelant, sur {@code requestOtp} comme sur {@code verifyOtp} »). Distincte de
 * celle de {@code requestOtp} : les deux compteurs ne se partagent rien.
 *
 * <p><strong>Aucune valeur par défaut, et aucune valeur décidée</strong> : le seuil et la fenêtre sont une question
 * ouverte au product owner (issue #671 ; l'ADR 0078 ne fixe que la limite de {@code requestOtp}). Sans les deux valeurs, la route reste <strong>fermée</strong> ({@code 401 UNAUTHENTICATED}, code
 * non consommé, rien compté), comme sans clé de signature du ticket ({@link PassengerLoginAccess}), jamais ouverte sans
 * limite. Aucun fichier de configuration du dépôt, profil {@code dev} compris, ne fixe de valeur : elles se saisissent
 * dans la configuration de l'environnement, une fois la décision prise.
 *
 * @param perIpLimit appels admis par adresse IP et par fenêtre, refus compris (au moins 1)
 * @param perIpWindow durée de la fenêtre (strictement positive)
 */
@ConfigurationProperties("fidju.anonymous-access.verify-otp")
record PassengerLoginAccessProperties(Integer perIpLimit, Duration perIpWindow) {

    static final String PREFIX = "fidju.anonymous-access.verify-otp.";

    PassengerLoginAccessProperties {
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
