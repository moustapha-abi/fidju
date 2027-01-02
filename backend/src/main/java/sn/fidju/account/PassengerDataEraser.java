package sn.fidju.account;

import java.util.UUID;

/**
 * Interface fournisseur (SPI) : effacement, à l'échéance, des données d'un compte passager tenues par un autre module
 * (L1-ACC-03 ; {@code docs/conception/evenements-modules.md}, section 3.1). Appelée par la tâche planifiée de
 * {@code account}, dans la transaction de l'effacement, avec le seul identifiant du compte.
 *
 * <p>Une implémentation est idempotente. Elle signale un échec par une exception : la transaction est alors annulée, la
 * demande passe {@code FAILED} (étape {@code ERASURE}) et l'effacement est repris. Le message de l'exception n'est pas
 * journalisé.
 *
 * <p>Chaque implémentation déclare son module ({@link #module()}). Tant que {@code ride}, {@code safety},
 * {@code notification}, {@code pricing} et {@code payment} n'ont pas la leur, le cœur refuse de démarrer avec
 * l'effacement ouvert ({@code PassengerErasureLock}).
 */
public interface PassengerDataEraser {

    /** Modules dont l'implémentation est exigée pour ouvrir l'effacement. */
    enum OwningModule {
        RIDE,
        SAFETY,
        NOTIFICATION,
        PRICING,
        PAYMENT
    }

    /** Module dont cette implémentation efface les données. */
    OwningModule module();

    /** Efface ou anonymise les données de ce compte passager ; sans effet si c'est déjà fait. */
    void erase(UUID passengerId);
}
