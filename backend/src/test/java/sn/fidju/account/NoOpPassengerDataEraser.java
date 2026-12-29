package sn.fidju.account;

import java.util.UUID;

/** Implémentation d'essai d'un module qui n'a rien à effacer (verrou de l'effacement, L1-ACC-03). */
record NoOpPassengerDataEraser(PassengerDataEraser.OwningModule module) implements PassengerDataEraser {

    @Override
    public void erase(UUID passengerId) {
        // Rien à effacer.
    }
}
