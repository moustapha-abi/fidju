package sn.fidju.notification;

import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import sn.fidju.account.DirectoryUser;
import sn.fidju.account.UserDirectory;
import sn.fidju.ride.RideStatus;

/**
 * SMS de secours d'une étape de course (L1-NOT-01, partie 3, issue #372). Appelé par {@link RideStepPush}, dans la
 * transaction de l'écouteur donc après validation de celle de la transition, quand le push de l'étape n'a atteint aucun
 * appareil du passager : aucune installation active, ou aucun envoi accepté (jeton invalide, échec du fournisseur). Seuls
 * {@code ACCEPTEE} et {@code SUR_PLACE} envoient un SMS ; {@code TERMINEE} n'en envoie pas.
 *
 * <p>Un SMS au plus par course et par étape ({@link SmsFallbackLedger} : réservation validée dans sa propre transaction
 * avant l'appel à la passerelle, donc conservée même si la transaction de l'écouteur est annulée ensuite), jamais retenté : ni délai d'attente, ni
 * plafond, ni nouvelle tentative propres à cette partie. Le numéro est celui du compte (annuaire du module Comptes) ; un
 * compte désactivé ne reçoit rien. La
 * politique d'envoi des SMS réels ({@link SmsSendPolicy} : liste fermée, plafond quotidien) précède la passerelle. Un
 * refus ou un échec est journalisé sans rien renvoyer à l'appelant : il n'annule ni le push ni l'écouteur.
 *
 * <p>Le journal ne reçoit que l'identifiant de course, le statut et l'issue : jamais le numéro, le texte ni le compte (la
 * politique et la passerelle n'écrivent que le numéro masqué).
 */
@Component
class RideStepSms {

    private static final Logger log = LoggerFactory.getLogger(RideStepSms.class);

    private final RideStepSmsTexts texts;
    private final SmsFallbackLedger ledger;
    private final UserDirectory directory;
    private final SmsSendPolicy policy;
    private final SmsGateway gateway;

    RideStepSms(
            RideStepSmsTexts texts,
            SmsFallbackLedger ledger,
            UserDirectory directory,
            SmsSendPolicy policy,
            SmsGateway gateway) {
        this.texts = texts;
        this.ledger = ledger;
        this.directory = directory;
        this.policy = policy;
        this.gateway = gateway;
    }

    /** Envoie le SMS de secours de l'étape, s'il y en a un et s'il n'est pas déjà réservé. Ne lève jamais d'exception. */
    void sendFallback(UUID rideId, UUID passengerId, RideStatus status) {
        Optional<String> text = texts.forStatus(status);
        if (text.isEmpty() || !ledger.reserve(rideId, status)) {
            return;
        }
        try {
            Optional<DirectoryUser> user = directory.findById(passengerId);
            if (user.isEmpty()) {
                log.warn("SMS de secours : course {} statut {}, compte du passager inconnu, rien envoyé.", rideId, status);
                return;
            }
            if (!user.get().enabled()) {
                log.info("SMS de secours : course {} statut {}, compte du passager désactivé, rien envoyé.", rideId, status);
                return;
            }
            policy.authorize(user.get().phoneNumber());
            gateway.sendRideStep(user.get().phoneNumber(), text.get());
            log.info("SMS de secours : course {} statut {} remis à la passerelle.", rideId, status);
        } catch (SmsDeliveryException e) {
            // Refus de la politique ou panne du fournisseur : déjà journalisé sans le numéro en clair.
            log.warn(
                    "SMS de secours : course {} statut {} non envoyé (refus ou panne), pas de nouvelle tentative.",
                    rideId,
                    status);
        } catch (RuntimeException e) {
            // Garde-fou, sans message : il pourrait citer le numéro ou le texte.
            log.warn(
                    "SMS de secours : course {} statut {} non envoyé, erreur inattendue ({}).",
                    rideId,
                    status,
                    e.getClass().getSimpleName());
        }
    }
}
