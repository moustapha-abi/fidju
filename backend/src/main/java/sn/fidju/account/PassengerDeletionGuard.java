package sn.fidju.account;

import java.util.Optional;
import java.util.UUID;

/**
 * Interface fournisseur (SPI) : course du passager qui fait refuser la suppression de son compte
 * ({@code docs/conception/evenements-modules.md}, section 3.1 ; question 110 du contrat, option C). Implémentée par le
 * module {@code ride}. Appelée dans la transaction qui enregistre la demande, la ligne du compte verrouillée.
 */
public interface PassengerDeletionGuard {

    /** Raison du refus. */
    enum Blocker {
        /** Course dans un statut actif. */
        RIDE_IN_PROGRESS,
        /** Course terminée non payée qui figure encore dans « Courses non payées ». */
        RIDE_UNPAID
    }

    /** Raison qui bloque la suppression, vide si rien ne la bloque ; la course active passe avant l'impayé. */
    Optional<Blocker> blockerFor(UUID passengerId);
}
