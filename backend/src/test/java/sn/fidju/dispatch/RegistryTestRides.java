package sn.fidju.dispatch;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import sn.fidju.ride.RideOrigin;
import sn.fidju.ride.RideStatus;
import sn.fidju.ride.RideStatusChanged;

/**
 * Outils des tests du registre de publications : course en {@code RECHERCHE} écrite directement en base, publication
 * de son passage en {@code RECHERCHE} dans une transaction (comme le fait le module Courses), lecture du registre.
 *
 * <p><strong>Données de test fictives</strong> : numéro de test ({@code +22170000000x}) et nom inventé qui ne désignent
 * personne, points arbitraires autour du point 0, 0.
 */
final class RegistryTestRides {

    /** Numéro et nom fictifs, cherchés dans le registre et dans les journaux. */
    static final String PHONE = "+221700000008";
    static final String PHONE_DIGITS = "700000008";
    static final String CUSTOMER_NAME = "Client Fictif Registre";

    private final JdbcTemplate jdbc;
    private final ApplicationEventPublisher publisher;
    private final TransactionTemplate transaction;

    RegistryTestRides(JdbcTemplate jdbc, ApplicationEventPublisher publisher, PlatformTransactionManager manager) {
        this.jdbc = jdbc;
        this.publisher = publisher;
        this.transaction = new TransactionTemplate(manager);
    }

    /** Course saisie par l'opérateur, en {@code RECHERCHE}, version et révision à 2, sans ligne de journal. */
    UUID insertSearchingRide() {
        UUID id = UUID.randomUUID();
        UUID fare = jdbc.queryForObject("SELECT id FROM fidju.fares WHERE effective_until IS NULL", UUID.class);
        jdbc.update(
                "INSERT INTO fidju.rides (id, origin, status, version, revision, pickup_point, dropoff_point, fare_id,"
                        + " announced_price_xof, discount_xof, amount_due_xof, payment_method, customer_phone,"
                        + " customer_name, customer_language, price_estimate_id, created_at) VALUES (?, 'OPERATEUR',"
                        + " 'RECHERCHE', 2, 2, ST_SetSRID(ST_MakePoint(0.2, 0.1), 4326)::geography,"
                        + " ST_SetSRID(ST_MakePoint(0.4, 0.3), 4326)::geography, ?, 500, 0, 500, 'CASH', ?, ?, 'fr', ?,"
                        + " now())",
                id,
                fare,
                PHONE,
                CUSTOMER_NAME,
                UUID.randomUUID());
        return id;
    }

    /** Publie le passage de la course en {@code RECHERCHE} dans une transaction validée, comme le module Courses. */
    void publishSearchStarted(UUID ride) {
        RideStatusChanged event = new RideStatusChanged(
                ride,
                2L,
                2L,
                RideOrigin.OPERATEUR,
                RideStatus.DEMANDEE,
                RideStatus.RECHERCHE,
                null,
                null,
                null,
                null,
                null,
                Instant.now());
        transaction.executeWithoutResult(status -> publisher.publishEvent(event));
    }

    /** Livraisons du registre qui portent cette course. */
    List<Map<String, Object>> publications(UUID ride) {
        return jdbc.queryForList(
                "SELECT listener_id, event_type, serialized_event, publication_date, completion_date"
                        + " FROM fidju.event_publication WHERE serialized_event LIKE ?"
                        // Livraisons de l'écouteur de dispatch seulement : le module notification écoute aussi l'événement.
                        + " AND listener_id LIKE 'sn.fidju.dispatch.%'",
                "%" + ride + "%");
    }

    String status(UUID ride) {
        return jdbc.queryForObject("SELECT status FROM fidju.rides WHERE id = ?", String.class, ride);
    }

    Integer journalSize(UUID ride) {
        return jdbc.queryForObject("SELECT count(*) FROM fidju.ride_events WHERE ride_id = ?", Integer.class, ride);
    }

    /**
     * Vide le registre avant un test : la base est partagée par toutes les classes de test, et une livraison laissée
     * par une autre classe serait reprise ici par le faux module Chauffeurs.
     */
    void emptyRegistry() {
        jdbc.update("DELETE FROM fidju.event_publication");
    }

    /** Supprime la course, son journal et ses livraisons. */
    void delete(UUID ride) {
        jdbc.update("DELETE FROM fidju.event_publication WHERE serialized_event LIKE ?", "%" + ride + "%");
        jdbc.update("DELETE FROM fidju.ride_events WHERE ride_id = ?", ride);
        jdbc.update("DELETE FROM fidju.rides WHERE id = ?", ride);
    }
}
