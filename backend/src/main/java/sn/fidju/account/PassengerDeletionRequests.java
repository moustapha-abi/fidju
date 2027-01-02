package sn.fidju.account;

import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Demande de suppression d'un compte passager, lue par les autres modules (L1-ACC-03) : le lien de partage du trajet
 * d'un passager qui a demandé la suppression de son compte ne fonctionne plus ({@code getSharedRide}).
 */
@Component
public class PassengerDeletionRequests {

    private final AccountDeletionRepository requests;

    PassengerDeletionRequests(AccountDeletionRepository requests) {
        this.requests = requests;
    }

    /** Vrai dès qu'une demande est enregistrée pour ce compte, qu'elle soit en cours ou déjà exécutée. */
    @Transactional(readOnly = true)
    public boolean isRequested(UUID passengerId) {
        return requests.hasPending(passengerId) || requests.hasErased(passengerId);
    }
}
