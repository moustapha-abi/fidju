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
 * Requête de {@code listOdometerReadings} : relevés d'un véhicule, filtres {@code from} et {@code to} facultatifs et
 * pagination par clé (heure du relevé décroissante, puis clé d'ordre décroissante, puis identifiant décroissant),
 * sans décalage. Seuls les filtres
 * présents entrent dans la requête : aucun paramètre {@code null} n'est lié (PostgreSQL ne saurait pas en déduire le
 * type).
 */
@Component
class OdometerReadingQueries {

    private final EntityManager entityManager;

    OdometerReadingQueries(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    /**
     * Au plus {@code size} relevés du véhicule après la clé {@code after} ({@code null} pour la première page), dans
     * l'ordre de la liste, invalidés compris.
     *
     * @param from heure du relevé, borne basse incluse, ou {@code null}
     * @param to heure du relevé, borne haute exclue, ou {@code null}
     */
    List<OdometerReadingEntity> page(UUID vehicleId, Instant from, Instant to, FleetCursor.OdometerKey after, int size) {
        StringBuilder jpql = new StringBuilder("select r from OdometerReadingEntity r where r.vehicleId = :vehicleId");
        Map<String, Object> parameters = new LinkedHashMap<>();
        parameters.put("vehicleId", vehicleId);
        if (from != null) {
            jpql.append(" and r.recordedAt >= :from");
            parameters.put("from", from);
        }
        if (to != null) {
            jpql.append(" and r.recordedAt < :to");
            parameters.put("to", to);
        }
        if (after != null) {
            jpql.append(" and (r.recordedAt < :afterAt"
                    + " or (r.recordedAt = :afterAt and r.orderKey < :afterOrderKey)"
                    + " or (r.recordedAt = :afterAt and r.orderKey = :afterOrderKey and r.id < :afterId))");
            parameters.put("afterAt", after.recordedAt());
            parameters.put("afterOrderKey", after.orderKey());
            parameters.put("afterId", after.id());
        }
        jpql.append(" order by r.recordedAt desc, r.orderKey desc, r.id desc");
        TypedQuery<OdometerReadingEntity> query = entityManager.createQuery(jpql.toString(), OdometerReadingEntity.class);
        parameters.forEach(query::setParameter);
        return query.setMaxResults(size).getResultList();
    }
}
