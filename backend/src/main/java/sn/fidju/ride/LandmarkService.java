package sn.fidju.ride;

import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Repères locaux (L1-RID-02, partie 4a) : liste paginée de {@code GET /api/v1/places/landmarks}. Lecture seule : les
 * repères viennent de la migration V20 et ne changent que par migration.
 */
@Service
@Transactional(readOnly = true)
class LandmarkService {

    private final LandmarkRepository landmarks;

    LandmarkService(LandmarkRepository landmarks) {
        this.landmarks = landmarks;
    }

    /**
     * {@code listLandmarks} : tri par nom, puis par identifiant pour un ordre stable. Contrôles dans cet ordre : taille
     * de page ({@code limit} de 1 à 100, 20 par défaut), puis curseur ; un curseur qui désigne un repère inconnu est
     * invalide ({@code 400 VALIDATION_ERROR} sur {@code cursor}).
     */
    Landmark.Page list(String cursor, Integer limit) {
        int size = RideRules.pageLimit(limit);
        UUID afterId = LandmarkCursor.read(cursor);
        String afterName =
                afterId == null ? null : landmarks.findNameById(afterId).orElseThrow(LandmarkCursor::invalid);
        List<Landmark> found = landmarks.findPage(afterName, afterId, size + 1);
        if (found.size() <= size) {
            return new Landmark.Page(found, null);
        }
        List<Landmark> items = found.subList(0, size);
        return new Landmark.Page(items, LandmarkCursor.of(items.get(size - 1).id()));
    }
}
