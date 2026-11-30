package sn.fidju.safety;

import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * API publique du module Sécurité : lecture des paramètres d'escalade en vigueur (L1-SAF-01, partie 2b-1), lue par la
 * tâche d'envoi du SMS d'escalade ({@link SafetyEscalationRunner}, partie 2b-2b) au moment de chaque envoi. La modification et sa journalisation restent internes au module
 * ({@link SafetySettingsAdministration}, route d'administration).
 *
 * <p>Aucune valeur par défaut : tant qu'aucun {@code updateSafetySettings} n'a réussi, {@link #current()} rend un
 * {@link Optional} vide.
 */
@Service
@Transactional(readOnly = true)
public class SafetyEscalationSettingsService {

    private final SafetySettingsStore store;

    SafetyEscalationSettingsService(SafetySettingsStore store) {
        this.store = store;
    }

    /** Paramètres en vigueur, ou vide tant qu'ils n'ont jamais été saisis. */
    public Optional<SafetyEscalationSettings> current() {
        return store.find();
    }
}
