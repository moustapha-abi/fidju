package sn.fidju.tracking;

import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import sn.fidju.shared.GeoPoint;

/** Implémentation de l'API publique {@link PositionQueries}, sur le dépôt interne des positions. */
@Component
class PositionQueriesImpl implements PositionQueries {

    private final PositionRepository positions;

    PositionQueriesImpl(PositionRepository positions) {
        this.positions = positions;
    }

    @Override
    @Transactional(readOnly = true)
    public List<VehiclePosition> findOnDutyWithin(Collection<UUID> vehicleIds, GeoPoint center, int radiusMeters) {
        Objects.requireNonNull(vehicleIds, "vehicleIds");
        Objects.requireNonNull(center, "center");
        if (radiusMeters < 1) {
            throw new IllegalArgumentException("Le rayon est d'au moins 1 mètre.");
        }
        return positions.findLatestOnDutyWithin(vehicleIds, center, radiusMeters);
    }
}
