package sn.fidju.dispatch;

import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * API publique du module Attribution : lecture des paramètres d'attribution en vigueur (L1-DSP-01), pour la future
 * attribution automatique (partie 4 : classement, propositions successives). La modification et sa journalisation
 * restent internes au module ({@link DispatchSettingsAdministration}, route d'administration).
 *
 * <p>Aucune valeur par défaut : tant qu'aucun {@code updateDispatchSettings} n'a réussi, {@link #current()} rend un
 * {@link Optional} vide. Ce que le cœur fait alors n'est pas décidé (question ouverte 11 du README du contrat) ; cette
 * lecture n'est pas encore utilisée, la bascule en dispatch opérateur de l'ADR 0039 ({@link OperatorHandover}) ne la
 * consulte pas.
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
