package sn.fidju;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import org.springframework.jdbc.core.JdbcTemplate;
import sn.fidju.fleet.MaintenanceDueChanged;

/**
 * Nettoyage des alertes « entretien dû » pour les tests qui écrivent des plans d'entretien ou des relevés par les
 * services (L1-FLT-02, partie 6a). L'alerte est créée par un écouteur asynchrone du module {@code tracking}, après la
 * validation de la transaction : ses livraisons doivent être terminées avant de vider les tables, sinon une alerte
 * créée après le nettoyage référencerait un plan ou un véhicule supprimé, ou empêcherait leur suppression
 * ({@code alerts_vehicle_fk}, {@code alerts_maintenance_plan_fk}, {@code alerts_last_maintenance_record_fk}) dans les
 * classes de test suivantes.
 */
public final class TestMaintenanceDueAlerts {

    /** Attente maximale des livraisons en cours. */
    public static final Duration DELIVERY_WAIT = Duration.ofSeconds(10);

    private TestMaintenanceDueAlerts() {}

    /** Attend la fin des livraisons de {@link MaintenanceDueChanged}. */
    public static void awaitDeliveries(JdbcTemplate jdbc) {
        await().atMost(DELIVERY_WAIT).untilAsserted(() -> assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.event_publication WHERE event_type = ?",
                        Integer.class,
                        MaintenanceDueChanged.class.getName()))
                .isZero());
    }

    /** Attend la fin des livraisons, puis supprime toutes les alertes « entretien dû ». */
    public static void awaitDeliveriesAndClear(JdbcTemplate jdbc) {
        awaitDeliveries(jdbc);
        jdbc.update("DELETE FROM fidju.alerts WHERE type = 'MAINTENANCE_DUE'");
    }
}
