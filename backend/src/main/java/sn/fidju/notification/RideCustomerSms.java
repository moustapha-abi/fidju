package sn.fidju.notification;

import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import sn.fidju.ride.RideOrigin;
import sn.fidju.ride.RideQueries;
import sn.fidju.ride.RideStatus;
import sn.fidju.ride.RideStatusChanged;
import sn.fidju.shared.PhoneNumber;

/**
 * SMS des étapes d'une course saisie par l'opérateur (L1-RID-02 et L1-NOT-01, partie 4, issue #443). À la réception de
 * {@link RideStatusChanged}, pour une course d'origine {@code OPERATEUR}, le passage en {@code ACCEPTEE} ou
 * {@code SUR_PLACE} envoie le SMS de l'étape ({@link RideStepSmsTexts}, mêmes textes que le SMS de secours de l'app) au
 * numéro que l'opérateur a saisi. Les autres statuts ({@code EN_COURSE}, {@code TERMINEE}...) et les autres origines
 * ({@code APP} : voir {@link RideStepPush} ; {@code HELEE} : aucun SMS) n'envoient rien.
 *
 * <p>L'événement ne porte pas le numéro (règles 5 et 6 de {@code evenements-modules.md}) : il est relu par l'API
 * publique du module Courses ({@link RideQueries#findOperatorCustomerPhone}). Course sans numéro (anonymisée) : rien.
 *
 * <p>Même garanties que le SMS de secours : {@code @ApplicationModuleListener} (après validation de la transaction de
 * l'émetteur, donc un refus ou une panne n'affecte jamais la transition de la course) ; réservation validée avant
 * l'appel à la passerelle ({@link SmsFallbackLedger}), jamais retenté ; politique d'envoi ({@link SmsSendPolicy} :
 * liste fermée, plafond quotidien) avant la passerelle. Aucun délai ni nouvelle tentative propres à cette partie.
 *
 * <p>Déduplication (décision du product owner titulaire du 28 novembre 2026) : le SMS « Acceptée » est envoyé à chaque
 * transition vers {@code ACCEPTEE}, clé = {@link RideStatusChanged#version()} ({@code reserveAcceptance}, V49). Si un
 * chauffeur annule et qu'un autre accepte ensuite, la course repasse en {@code ACCEPTEE} avec une nouvelle version : le
 * client reçoit un nouveau SMS ; le même événement rejoué (même version) n'en envoie qu'un. Le SMS « Sur place » reste
 * limité à un par course ({@code reserve}, V44). Le SMS de secours des courses {@code APP} est inchangé (un par course
 * et par étape). Aucune autre étape n'est ajoutée.
 *
 * <p>Le journal ne reçoit que l'identifiant de course, le statut et l'issue : jamais le numéro, le texte ni le nom du
 * client.
 */
@Component
class RideCustomerSms {

    private static final Logger log = LoggerFactory.getLogger(RideCustomerSms.class);

    private final RideStepSmsTexts texts;
    private final SmsFallbackLedger ledger;
    private final RideQueries rides;
    private final SmsSendPolicy policy;
    private final SmsGateway gateway;

    RideCustomerSms(
            RideStepSmsTexts texts,
            SmsFallbackLedger ledger,
            RideQueries rides,
            SmsSendPolicy policy,
            SmsGateway gateway) {
        this.texts = texts;
        this.ledger = ledger;
        this.rides = rides;
        this.policy = policy;
        this.gateway = gateway;
    }

    /** Vrai si l'événement notifie le client : course saisie par l'opérateur, passée en ACCEPTEE ou SUR_PLACE. */
    static boolean notifies(RideStatusChanged event) {
        return event.origin() == RideOrigin.OPERATEUR && RideStepSmsTexts.sendsSms(event.toStatus());
    }

    @ApplicationModuleListener
    public void on(RideStatusChanged event) {
        if (!notifies(event)) {
            return;
        }
        send(event);
    }

    /**
     * {@code ACCEPTEE} : une réservation par transition (version de l'événement), car une réattribution renvoie un SMS.
     * {@code SUR_PLACE} : une par course.
     */
    private boolean reserve(RideStatusChanged event) {
        return event.toStatus() == RideStatus.ACCEPTEE
                ? ledger.reserveAcceptance(event.rideId(), event.version())
                : ledger.reserve(event.rideId(), event.toStatus());
    }

    /** Ne lève jamais d'exception. */
    private void send(RideStatusChanged event) {
        UUID rideId = event.rideId();
        RideStatus status = event.toStatus();
        Optional<String> text = texts.forStatus(status);
        if (text.isEmpty() || !reserve(event)) {
            return;
        }
        try {
            Optional<PhoneNumber> phone = rides.findOperatorCustomerPhone(rideId);
            if (phone.isEmpty()) {
                log.warn("SMS client de course saisie : course {} statut {}, aucun numéro, rien envoyé.", rideId, status);
                return;
            }
            policy.authorize(phone.get());
            gateway.sendRideStep(phone.get(), text.get());
            log.info("SMS client de course saisie : course {} statut {} remis à la passerelle.", rideId, status);
        } catch (SmsDeliveryException e) {
            // Refus de la politique ou panne du fournisseur : déjà journalisé sans le numéro en clair.
            log.warn(
                    "SMS client de course saisie : course {} statut {} non envoyé (refus ou panne), pas de nouvelle"
                            + " tentative.",
                    rideId,
                    status);
        } catch (RuntimeException e) {
            // Garde-fou, sans message : il pourrait citer le numéro ou le texte.
            log.warn(
                    "SMS client de course saisie : course {} statut {} non envoyé, erreur inattendue ({}).",
                    rideId,
                    status,
                    e.getClass().getSimpleName());
        }
    }
}
