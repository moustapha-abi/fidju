package sn.fidju.notification;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;
import sn.fidju.account.LoginCode;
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
        deliver(recipient, LoginCodeSms.text(code), "du code de connexion");
    }

    @Override
    public void sendRideStep(PhoneNumber recipient, String text) {
        // Même contrôle que le code de connexion : un texte hors alphabet est un défaut du code, jamais envoyé.
        try {
            SmsAlphabet.requireSendable(text);
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("Texte du SMS de course hors de l'alphabet des SMS.");
        }
        deliver(recipient, text, "de course");
    }

    @Override
    public void sendSafetyEscalation(PhoneNumber recipient, String text) {
        // Même contrôle : un texte hors alphabet est un défaut du code, jamais envoyé.
        try {
            SmsAlphabet.requireSendable(text);
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("Texte du SMS d'escalade hors de l'alphabet des SMS.");
        }
        deliver(recipient, text, "d'escalade");
    }

    /** @param purpose complément du journal, « du code de connexion », « de course » ou « d'escalade » ; jamais le texte */
    private void deliver(PhoneNumber recipient, String text, String purpose) {
        Payload body = new Payload(accountId, password, sender, text, recipient.value());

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
            throw failure(recipient, purpose, "erreur d'entrée-sortie ou délai dépassé (" + e.getClass().getSimpleName() + ")");
        }
        if (result.status() < 200 || result.status() >= 300) {
            throw failure(recipient, purpose, "statut HTTP " + result.status());
        }
        String messageId = result.body().trim();
        if (!MESSAGE_ID.matcher(messageId).matches()) {
            throw failure(recipient, purpose, "réponse sans identifiant numérique");
        }
        log.info(
                "SMS {} remis à LAfricaMobile pour {} (envoi n° {}).",
                purpose,
                recipient.masked(),
                messageId);
    }

    private static SmsDeliveryException failure(PhoneNumber recipient, String purpose, String reason) {
        log.warn(
                "LAfricaMobile : envoi du SMS {} impossible pour {} ({}).",
                purpose,
                recipient.masked(),
                reason);
        return new SmsDeliveryException();
    }

    /**
     * Lit au plus {@link #MAX_RESPONSE_BYTES} octets : la borne vaut pour la mémoire et les journaux, pas pour la
     * durée. À la fermeture de l'échange, {@code SimpleClientHttpResponse.close()} de Spring vide le reste du flux ;
     * une réponse très longue ou sans fin n'est donc limitée que par le délai de lecture de chaque lecture, non par une
     * échéance totale. Le corps n'est ni journalisé ni conservé au-delà de l'échange.
     */
    private static String read(InputStream stream) throws IOException {
        return new String(stream.readNBytes(MAX_RESPONSE_BYTES), StandardCharsets.UTF_8);
    }

    /**
     * Corps JSON de la requête ; les noms des composants sont ceux des champs de l'API. {@link #toString()} masque tout
     * : le client HTTP de Spring écrit le corps par {@code toString()} dans son journal {@code DEBUG} ({@code
     * org.springframework.web.client}).
     */
    private record Payload(String accountid, String password, String sender, String text, String to) {

        @Override
        public String toString() {
            return "Payload[masqué]";
        }
    }

    private record Exchange(int status, String body) {

        /** Le corps d'une réponse n'est jamais montré. */
        @Override
        public String toString() {
            return "Exchange[status=" + status + "]";
        }
    }
}
