package sn.fidju;

import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Paramètres de suivi des tests (table {@code tracking_settings}, V50), saisis directement en SQL sous le rôle
 * propriétaire du schéma (le rôle d'exécution ne peut pas supprimer la ligne). Les valeurs passées par les tests sont
 * des valeurs d'essai, pas des valeurs décidées. Un test qui saisit des paramètres les retire à sa fin ({@link #clear()}),
 * pour ne pas changer le comportement des autres classes de test (le cœur n'applique rien tant que rien n'est saisi).
 */
public final class TestTrackingSettings {

    private static final UUID AUTHOR = UUID.fromString("0190d0a0-0000-7000-8000-0000000fe001");

    private TestTrackingSettings() {}

    /**
     * Délai de la tablette silencieuse d'essai quand un test n'en dépend pas : un an, pour qu'aucune tablette ne soit
     * jamais silencieuse. Valeur d'essai, pas une valeur décidée.
     */
    public static final int NO_SILENCE_SECONDS = 365 * 24 * 3600;

    /** Saisit les paramètres avec un délai de tablette silencieuse qui ne se déclenche jamais ({@link #NO_SILENCE_SECONDS}). */
    public static void set(int maxBatchSize) {
        set(maxBatchSize, NO_SILENCE_SECONDS);
    }

    /** Saisit (ou remplace) l'ensemble des paramètres ; cadences, heures et seuil hors service sont sans effet ici. */
    public static void set(int maxBatchSize, int silentTabletThresholdSeconds) {
        JdbcTemplate owner = TestDatabase.owner();
        owner.update(
                "INSERT INTO fidju.tracking_settings (id, idle_seconds, on_ride_seconds, off_duty_seconds,"
                        + " operating_hours, off_duty_movement_threshold_meters, silent_tablet_threshold_seconds,"
                        + " max_batch_size, updated_by_user_id, updated_at)"
                        + " VALUES (1, 11, 12, 13, CAST(? AS jsonb), 14, ?, ?, ?, now())"
                        + " ON CONFLICT (id) DO UPDATE SET"
                        + " silent_tablet_threshold_seconds = EXCLUDED.silent_tablet_threshold_seconds,"
                        + " max_batch_size = EXCLUDED.max_batch_size",
                "{\"timeZone\":\"Africa/Dakar\",\"slots\":[{\"daysOfWeek\":[\"MONDAY\"],\"opensAt\":\"06:00\","
                        + "\"closesAt\":\"20:00\"}]}",
                silentTabletThresholdSeconds,
                maxBatchSize,
                AUTHOR);
    }

    /** Retire les paramètres : le cœur revient à « jamais saisis ». */
    public static void clear() {
        TestDatabase.owner().update("DELETE FROM fidju.tracking_settings");
    }
}
