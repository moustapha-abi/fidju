package sn.fidju.notification;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import sn.fidju.account.LoginCode;
import sn.fidju.shared.Language;
import sn.fidju.shared.PhoneNumber;

/**
 * Faux fournisseur SMS, actif par défaut ({@code fidju.notification.sms.provider} absent ou {@code fake}), tous
 * profils confondus. L'ADR 0062 (décision 4) l'exclut en recette, où l'envoi réel passe par la liste fermée : la
 * bascule du défaut est suivie dans l'issue #353, ce comportement n'est pas encore changé. Il n'envoie rien et ne
 * journalise que le numéro masqué et la langue, jamais le code.
 *
 * <p>Toute autre valeur de {@code fidju.notification.sms.provider} désactive ce faux fournisseur : seule la valeur
 * {@code lafricamobile} active une passerelle réelle ; toute autre valeur empêche le cœur de démarrer (aucune
 * passerelle SMS), plutôt que de faire croire à un envoi.
 */
@Component
@ConditionalOnProperty(prefix = "fidju.notification.sms", name = "provider", havingValue = "fake", matchIfMissing = true)
class FakeSmsGateway implements SmsGateway {

    private static final Logger log = LoggerFactory.getLogger(FakeSmsGateway.class);

    @Override
    public void sendLoginCode(PhoneNumber recipient, LoginCode code, Language language) {
        log.info(
                "Faux fournisseur SMS : code de connexion non envoyé à {} (langue {}).",
                recipient.masked(),
                language == null ? "non précisée" : language.code());
    }

    @Override
    public void sendRideStep(PhoneNumber recipient, String text) {
        log.info("Faux fournisseur SMS : SMS de course non envoyé à {}.", recipient.masked());
    }

    @Override
    public void sendSafetyEscalation(PhoneNumber recipient, String text) {
        log.info("Faux fournisseur SMS : SMS d'escalade non envoyé à {}.", recipient.masked());
    }

    @Override
    public void sendReceipt(PhoneNumber recipient, String text) {
        log.info("Faux fournisseur SMS : SMS de reçu non envoyé à {}.", recipient.masked());
    }

    @Override
    public void sendRideShareLink(PhoneNumber recipient, String text) {
        log.info("Faux fournisseur SMS : SMS de partage du trajet non envoyé à {}.", recipient.masked());
    }
}
