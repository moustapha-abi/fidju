package sn.fidju.notification;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import sn.fidju.account.PassengerAccountDeactivated;

/**
 * Suppression des jetons push d'un passager dès que la suppression de son compte est demandée (L1-ACC-03 ;
 * {@code docs/conception/evenements-modules.md}, section 3.1). Après validation de la demande. Idempotent : un événement
 * livré deux fois ne trouve plus rien à supprimer. Un échec remonte : la livraison reste au registre des publications et
 * est reprise.
 *
 * <p>Le journal ne reçoit que l'identifiant de la demande et un décompte.
 */
@Component
class PassengerDeletionPushListener {

    private static final Logger log = LoggerFactory.getLogger(PassengerDeletionPushListener.class);

    private final PushDeviceStore devices;

    PassengerDeletionPushListener(PushDeviceStore devices) {
        this.devices = devices;
    }

    @ApplicationModuleListener
    void on(PassengerAccountDeactivated event) {
        int removed = devices.removeAllOfAccount(event.userId());
        log.info("Demande de suppression {} : {} installation(s) push supprimée(s).",
                event.deletionRequestId(), removed);
    }
}
