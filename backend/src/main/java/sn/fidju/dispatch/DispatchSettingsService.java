package sn.fidju.dispatch;

import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * API publique du module Attribution : lecture des paramètres d'attribution en vigueur (L1-DSP-01), lue par
 * l'attribution automatique ({@link DispatchAttribution}) à chaque course qui entre en recherche et à chaque
 * proposition suivante. La modification et sa journalisation restent internes au module
 * ({@link DispatchSettingsAdministration}, route d'administration).
 *
 * <p>Aucune valeur par défaut : tant qu'aucun {@code updateDispatchSettings} n'a réussi, {@link #current()} rend un
 * {@link Optional} vide, et le cœur bascule aussitôt chez l'opérateur toute course qui entre en recherche (ADR 0063,
 * décision 5).
 */
@Service
@Transactional(readOnly = true)
public class DispatchSettingsService {

    private final DispatchSettingsStore store;

    DispatchSettingsService(DispatchSettingsStore store) {
        this.store = store;
    }

    /** Paramètres en vigueur, ou vide tant qu'ils n'ont jamais été saisis. */
    public Optional<DispatchSettings> current() {
        return store.find();
    }
}
