package sn.fidju.notification;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;
import sn.fidju.shared.Language;
import sn.fidju.shared.PhoneNumber;

/**
 * Passerelle SMS par l'API de LAfricaMobile (ADR 0061 et 0062) : un {@code POST} JSON sur l'adresse de l'API, champs
 * {@code accountid}, {@code password}, {@code sender}, {@code text} et {@code to}. Réponse attendue : {@code 200} avec,
 * en texte brut, l'identifiant numérique de l'envoi. Ni {@code ret_url} ni {@code ret_id} ne sont envoyés : pas
 * d'accusé de réception dans cette version.
 *
 * <p>Tout échec (autre statut, réponse vide ou non numérique, délai dépassé, erreur réseau) lève
 * {@link SmsDeliveryException}, au message unique et sans cause chaînée : ni le code, ni le numéro, ni le mot de passe,
 * ni le corps de la réponse n'en sortent. Le journal ne reçoit que le numéro masqué, la catégorie de l'échec et
 * l'identifiant de l'envoi ; le code, le texte et le mot de passe n'y figurent jamais.
 *
 * <p>La langue est ignorée : les SMS sont en français seul (ADR 0057).
 */
final class LafricaMobileSmsGateway implements SmsGateway {

    private static final Logger log = LoggerFactory.getLogger(LafricaMobileSmsGateway.class);

    /** Identifiant d'envoi : des chiffres seuls. Borne large, pour ne jamais recopier un corps long. */
    private static final Pattern MESSAGE_ID = Pattern.compile("[0-9]{1,40}");

    private static final int MAX_RESPONSE_BYTES = 256;

    private final RestClient rest;
    private final URI apiUri;
    private final String accountId;
    private final String password;
    private final String sender;

    LafricaMobileSmsGateway(RestClient rest, URI apiUri, LafricaMobileProperties properties) {
        this.rest = rest;
        this.apiUri = apiUri;
        this.accountId = properties.accountId();
        this.password = properties.password();
        this.sender = properties.sender();
    }

    @Override
    public void sendLoginCode(PhoneNumber recipient, LoginCode code, Language language) {
        // Hors du try : un gabarit hors alphabet est un défaut du code, pas une panne du fournisseur.
        String text = LoginCodeSms.text(code);
        Map<String, String> body = new LinkedHashMap<>();
        body.put("accountid", accountId);
        body.put("password", password);
        body.put("sender", sender);
        body.put("text", text);
        body.put("to", recipient.value());

        Exchange result;
        try {
            result = rest.post()
                    .uri(apiUri)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .exchange((request, response) ->
                            new Exchange(response.getStatusCode().value(), read(response.getBody())));
        } catch (RuntimeException e) {
            // Ni l'exception ni son message ne sont recopiés : ils peuvent reprendre l'adresse ou la requête.
            throw failure(recipient, "erreur d'entrée-sortie ou délai dépassé (" + e.getClass().getSimpleName() + ")");
        }
        if (result.status() < 200 || result.status() >= 300) {
            throw failure(recipient, "statut HTTP " + result.status());
        }
        String messageId = result.body().trim();
        if (!MESSAGE_ID.matcher(messageId).matches()) {
            throw failure(recipient, "réponse sans identifiant numérique");
        }
        log.info(
                "SMS du code de connexion remis à LAfricaMobile pour {} (envoi n° {}).",
                recipient.masked(),
                messageId);
    }

    private static SmsDeliveryException failure(PhoneNumber recipient, String reason) {
        log.warn(
                "LAfricaMobile : envoi du SMS du code de connexion impossible pour {} ({}).",
                recipient.masked(),
                reason);
        return new SmsDeliveryException();
    }

    /** Lit au plus {@link #MAX_RESPONSE_BYTES} octets : le corps n'est ni journalisé ni conservé au-delà de l'échange. */
    private static String read(InputStream stream) throws IOException {
        return new String(stream.readNBytes(MAX_RESPONSE_BYTES), StandardCharsets.UTF_8);
    }

    private record Exchange(int status, String body) {

        /** Le corps d'une réponse n'est jamais montré. */
        @Override
        public String toString() {
            return "Exchange[status=" + status + "]";
        }
    }
}
