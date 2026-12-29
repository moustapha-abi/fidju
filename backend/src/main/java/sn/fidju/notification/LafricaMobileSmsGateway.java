package sn.fidju.notification;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import sn.fidju.account.LoginCode;
import sn.fidju.shared.Language;
import sn.fidju.shared.PhoneNumber;

/**
 * Passerelle SMS par l'API de LAfricaMobile (ADR 0061 et 0062) : un {@code POST} JSON sur l'adresse de l'API, champs
 * {@code accountid}, {@code password}, {@code sender}, {@code text} et {@code to}. Réponse attendue : {@code 200} avec,
 * en texte brut, l'identifiant numérique de l'envoi. Ni {@code ret_url} ni {@code ret_id} ne sont envoyés : pas
 * d'accusé de réception dans cette version.
 *
 * <p>Échange borné de bout en bout ({@link BoundedHttp}) : une seule échéance, {@code readTimeout}, couvre la
 * connexion, l'envoi, les en-têtes et la réception complète du corps. Un fournisseur qui répond au compte-gouttes ne
 * garde donc pas le fil au-delà. L'envoi du code de connexion a lieu hors du fil de la requête (exécuteur asynchrone du module
 * Comptes, après la validation de la transaction) ; le SMS de course part dans la transaction de son appelant et,
 * pour l'escalade d'une alerte de sécurité, pendant que le verrou de ligne de l'alerte est tenu : la valeur par défaut
 * (8 secondes) reste inférieure au budget d'envoi de l'escalade ({@code fidju.safety.escalation.send-budget}, 10
 * secondes par défaut), dont le pire cas est le budget plus un seul appel en cours.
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

    private static final ObjectMapper JSON = new ObjectMapper();

    private final HttpClient client;
    private final URI apiUri;
    private final String accountId;
    private final String password;
    private final String sender;
    private final Duration deadline;

    LafricaMobileSmsGateway(HttpClient client, URI apiUri, LafricaMobileProperties properties) {
        this.client = client;
        this.apiUri = apiUri;
        this.deadline = properties.readTimeout();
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

    @Override
    public void sendReceipt(PhoneNumber recipient, String text) {
        try {
            SmsAlphabet.requireSendable(text);
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("Texte du SMS de reçu hors de l'alphabet des SMS.");
        }
        deliver(recipient, text, "de reçu");
    }

    @Override
    public void sendRideShareLink(PhoneNumber recipient, String text) {
        // Même contrôle : un texte hors alphabet est un défaut du code, jamais envoyé.
        try {
            SmsAlphabet.requireSendable(text);
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("Texte du SMS de partage hors de l'alphabet des SMS.");
        }
        deliver(recipient, text, "de partage du trajet");
    }

    /**
     * @param purpose complément du journal, « du code de connexion », « de course », « d'escalade », « de reçu » ou
     *     « de partage du trajet » ; jamais le texte
     */
    private void deliver(PhoneNumber recipient, String text, String purpose) {
        Payload body = new Payload(accountId, password, sender, text, recipient.value());

        BoundedHttp.Response result;
        try {
            HttpRequest request = HttpRequest.newBuilder(apiUri)
                    .timeout(deadline)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(json(body), StandardCharsets.UTF_8))
                    .build();
            result = BoundedHttp.exchange(client, request, MAX_RESPONSE_BYTES, deadline);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw failure(recipient, purpose, "interrompu");
        } catch (IOException | RuntimeException e) {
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

    private static String json(Payload body) throws JsonProcessingException {
        return JSON.writeValueAsString(body);
    }

    /**
     * Corps JSON de la requête ; les noms des composants sont ceux des champs de l'API. {@link #toString()} masque tout
     * : par précaution, au cas où un client HTTP journaliserait le corps par {@code
     * toString()} ; le client du JDK n'écrit aucun journal applicatif. La sérialisation JSON n'utilise pas {@code
     * toString()}.
     */
    private record Payload(String accountid, String password, String sender, String text, String to) {

        @Override
        public String toString() {
            return "Payload[masqué]";
        }
    }
}
