package sn.fidju.fleet;

import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Requête de {@code listMaintenanceRecords} : filtres facultatifs et pagination par clé (date de réalisation
 * décroissante, puis identifiant décroissant), sans décalage. Seuls les filtres présents entrent dans la requête : aucun
 * paramètre {@code null} n'est lié (PostgreSQL ne saurait pas en déduire le type).
 */
@Component
class MaintenanceRecordQueries {

    private final EntityManager entityManager;

    MaintenanceRecordQueries(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    /** Filtres de la liste ; chacun est facultatif. {@code from} inclus, {@code to} exclu (date de réalisation). */
    record Filter(UUID vehicleId, UUID maintenancePlanId, Instant from, Instant to) {}

    /**
     * Au plus {@code size} entretiens après la clé {@code after} ({@code null} pour la première page), dans l'ordre de
     * la liste.
     */
    List<MaintenanceRecordEntity> page(Filter filter, FleetCursor.RecordKey after, int size) {
        StringBuilder jpql = new StringBuilder("select r from MaintenanceRecordEntity r where 1 = 1");
        Map<String, Object> parameters = new LinkedHashMap<>();
        if (filter.vehicleId() != null) {
            jpql.append(" and r.vehicleId = :vehicleId");
            parameters.put("vehicleId", filter.vehicleId());
        }
        if (filter.maintenancePlanId() != null) {
            jpql.append(" and r.maintenancePlanId = :planId");
            parameters.put("planId", filter.maintenancePlanId());
        }
        if (filter.from() != null) {
            jpql.append(" and r.performedAt >= :from");
            parameters.put("from", filter.from());
        }
        if (filter.to() != null) {
            jpql.append(" and r.performedAt < :to");
            parameters.put("to", filter.to());
        }
        if (after != null) {
            jpql.append(" and (r.performedAt < :afterAt or (r.performedAt = :afterAt and r.id < :afterId))");
            parameters.put("afterAt", after.performedAt());
            parameters.put("afterId", after.id());
        }
        jpql.append(" order by r.performedAt desc, r.id desc");
        TypedQuery<MaintenanceRecordEntity> query =
                entityManager.createQuery(jpql.toString(), MaintenanceRecordEntity.class);
        parameters.forEach(query::setParameter);
        return query.setMaxResults(size).getResultList();
    }
}
