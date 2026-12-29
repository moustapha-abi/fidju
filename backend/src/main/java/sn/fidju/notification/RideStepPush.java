package sn.fidju.notification;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import sn.fidju.account.DirectoryUser;
import sn.fidju.account.UserDirectory;
import sn.fidju.ride.RideOrigin;
import sn.fidju.ride.RideStatusChanged;

/**
 * Notification push des étapes d'une course (L1-NOT-01, partie 2, issue #372). À la réception de {@link
 * RideStatusChanged}, pour une course d'origine {@code APP} qui a un passager, le passage en {@code ACCEPTEE}, {@code
 * SUR_PLACE} ou {@code TERMINEE} envoie un message à chaque installation de l'app passager du compte. Les autres statuts
 * et les courses {@code OPERATEUR} ou {@code HELEE} n'envoient rien ici (le SMS au client d'une course {@code OPERATEUR}
 * est envoyé par {@link RideCustomerSms} ; la course {@code HELEE} n'en envoie aucun).
 *
 * <p>Un compte désactivé (dont la suppression est demandée, L1-ACC-03) ne reçoit ni push ni SMS : le contrôle est fait
 * au moment de l'envoi, par l'annuaire du module Comptes.
 *
 * <p>{@code @ApplicationModuleListener} comme les autres écouteurs du dépôt : après validation de la transaction de
 * l'émetteur, de façon asynchrone, dans une nouvelle transaction, avec livraison enregistrée au registre de
 * publications. Idempotent par {@code rideId} et {@code version} ({@link PushDeliveryLedger}) : une livraison rejouée ne
 * renvoie rien. L'envoi ne lève jamais d'exception ({@link PushSender}) : un échec du fournisseur n'annule ni la
 * transaction de l'écouteur ni rien chez l'émetteur ; le push perdu n'est pas renvoyé.
 *
 * <p>SMS de secours (partie 3) : si aucun message n'a été accepté par le fournisseur pour l'étape (passager sans
 * installation, jetons invalides, échec de l'envoi, aucun fournisseur), l'appareil est tenu pour non joignable et
 * {@link RideStepSms} envoie le SMS de secours, pour {@code ACCEPTEE} et {@code SUR_PLACE} seulement.
 *
 * <p>Le message ne porte aucune donnée personnelle : texte fixe ({@link RideStepTexts}), et en données techniques
 * l'identifiant de la course et le statut. Un jeton déclaré invalide par le fournisseur supprime l'installation. Le
 * journal ne reçoit que des identifiants de course et des décomptes, jamais un jeton, un texte ni un compte.
 */
@Component
class RideStepPush {

    private static final Logger log = LoggerFactory.getLogger(RideStepPush.class);

    private final PushDeliveryLedger ledger;
    private final PushDeviceStore devices;
    private final PushSender sender;
    private final RideStepTexts texts;
    private final RideStepSms smsFallback;
    private final UserDirectory directory;

    RideStepPush(
            PushDeliveryLedger ledger,
            PushDeviceStore devices,
            PushSender sender,
            RideStepTexts texts,
            RideStepSms smsFallback,
            UserDirectory directory) {
        this.ledger = ledger;
        this.devices = devices;
        this.sender = sender;
        this.texts = texts;
        this.smsFallback = smsFallback;
        this.directory = directory;
    }

    /** Vrai si l'événement notifie le passager : course de l'app, avec passager, dans une des trois étapes. */
    static boolean notifies(RideStatusChanged event) {
        return event.origin() == RideOrigin.APP
                && event.passengerId() != null
                && RideStepTexts.notifies(event.toStatus());
    }

    @ApplicationModuleListener
    public void on(RideStatusChanged event) {
        if (!notifies(event)) {
            return;
        }
        Optional<RideStepTexts.Text> text = texts.forStatus(event.toStatus());
        if (text.isEmpty() || !ledger.firstTime(event.rideId(), event.version())) {
            return;
        }
        if (directory.findById(event.passengerId()).map(DirectoryUser::enabled).map(enabled -> !enabled).orElse(false)) {
            log.info("Push d'étape : course {} version {}, compte du passager désactivé, rien envoyé.",
                    event.rideId(), event.version());
            return;
        }
        List<PushDeviceStore.Installation> installations = devices.passengerInstallations(event.passengerId());
        Map<String, String> data = Map.of("rideId", event.rideId().toString(), "status", event.toStatus().name());
        int sent = 0;
        int invalid = 0;
        int failed = 0;
        for (PushDeviceStore.Installation installation : installations) {
            PushOutcome outcome = send(new PushMessage(installation.pushToken(), text.get().title(), text.get().body(), data));
            switch (outcome) {
                case SENT -> sent++;
                case INVALID_TOKEN -> {
                    invalid++;
                    devices.removeIfToken(installation.installationId(), installation.pushToken());
                }
                case FAILED -> failed++;
                case DISABLED -> {
                    // Aucun fournisseur : rien à compter.
                }
            }
        }
        log.info(
                "Push d'étape : course {} version {}, {} installation(s), {} envoyée(s), {} jeton(s) invalide(s) retiré(s),"
                        + " {} échec(s).",
                event.rideId(),
                event.version(),
                installations.size(),
                sent,
                invalid,
                failed);
        // Aucun envoi accepté (aucune installation, jetons invalides, échecs, aucun fournisseur) : appareil non joignable.
        if (sent == 0) {
            smsFallback.sendFallback(event.rideId(), event.passengerId(), event.toStatus());
        }
    }

    private PushOutcome send(PushMessage message) {
        try {
            return sender.send(message);
        } catch (RuntimeException e) {
            // Le contrat du port exclut les exceptions ; garde-fou, sans message (il pourrait citer le jeton).
            log.warn("Push d'étape : erreur inattendue de l'envoi ({}).", e.getClass().getSimpleName());
            return PushOutcome.FAILED;
        }
    }
}
