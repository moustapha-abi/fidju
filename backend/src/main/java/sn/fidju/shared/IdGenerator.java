package sn.fidju.shared;

import com.fasterxml.uuid.Generators;
import com.fasterxml.uuid.impl.TimeBasedEpochGenerator;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Seule source des identifiants des ressources créées par le cœur (ADR 0015, point 2) : UUID version 7 (RFC 9562),
 * générés avant l'insertion. La base ne génère aucune valeur.
 *
 * <p>Les identifiants sont croissants : dans une même milliseconde, le générateur incrémente la partie aléatoire au
 * lieu de la tirer à nouveau. Sûr entre fils d'exécution.
 */
@Component
public class IdGenerator {

    private final TimeBasedEpochGenerator generator = Generators.timeBasedEpochGenerator();

    /** Nouvel identifiant UUID version 7. */
    public UUID newId() {
        return generator.generate();
    }
}
