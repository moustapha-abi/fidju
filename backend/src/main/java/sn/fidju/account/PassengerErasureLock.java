package sn.fidju.account;

import java.util.EnumSet;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.stereotype.Component;
import sn.fidju.account.PassengerDataEraser.OwningModule;

/**
 * Verrou de l'effacement à l'échéance (L1-ACC-03, choix du product owner titulaire du 29 décembre 2026) : avec
 * {@code fidju.account.deletion.erasure-enabled=true}, le cœur refuse de démarrer tant qu'un des modules
 * {@link OwningModule} n'a pas son implémentation de {@link PassengerDataEraser}. Sans elle, la demande passerait
 * {@code DATA_ERASED} alors que des données resteraient rattachées au compte effacé. L'interrupteur seul suffit, même
 * sans les durées réglées. Interrupteur fermé : aucun contrôle.
 *
 * <p>Les quatre modules ont leur implémentation. Le verrou est gardé comme contrôle permanent : il arrête le démarrage si
 * l'une d'elles disparaît.
 */
@Component
class PassengerErasureLock implements SmartInitializingSingleton {

    private final AccountDeletionProperties properties;
    private final ObjectProvider<PassengerDataEraser> erasers;

    PassengerErasureLock(AccountDeletionProperties properties, ObjectProvider<PassengerDataEraser> erasers) {
        this.properties = properties;
        this.erasers = erasers;
    }

    /** Après la création de tous les beans, avant le serveur web et les tâches planifiées. */
    @Override
    public void afterSingletonsInstantiated() {
        if (!properties.erasureEnabled()) {
            return;
        }
        Set<OwningModule> missing = EnumSet.allOf(OwningModule.class);
        erasers.stream().forEach(eraser -> missing.remove(eraser.module()));
        if (!missing.isEmpty()) {
            String modules = missing.stream()
                    .map(module -> module.name().toLowerCase(Locale.ROOT))
                    .collect(Collectors.joining(", "));
            throw new IllegalStateException("Démarrage refusé : fidju.account.deletion.erasure-enabled=true"
                    + " (FIDJU_ACCOUNT_DELETION_ERASURE_ENABLED) alors que l'effacement des données est incomplet."
                    + " Modules sans PassengerDataEraser : " + modules + ". Remettre l'interrupteur à false.");
        }
    }
}
