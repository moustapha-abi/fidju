package sn.fidju.account;

import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Sérialise une écriture faite pour un passager (commande d'une course) avec la suppression de son compte (L1-ACC-03) :
 * la ligne du compte est verrouillée en partage jusqu'à la fin de la transaction de l'appelant. Une commande passée par
 * la sécurité avant la demande de suppression soit se termine avant elle (et la demande la voit), soit attend puis est
 * refusée.
 */
@Component
public class ActivePassengerLock {

    private final StaffUserRepository users;

    ActivePassengerLock(StaffUserRepository users) {
        this.users = users;
    }

    /**
     * Verrouille le compte et contrôle qu'il est actif. Un compte absent de l'annuaire n'est pas concerné.
     *
     * @throws PassengerAccountDisabledException compte désactivé
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lockActive(UUID passengerId) {
        if (users.lockEnabledShared(passengerId).map(enabled -> !enabled).orElse(false)) {
            throw new PassengerAccountDisabledException();
        }
    }
}
