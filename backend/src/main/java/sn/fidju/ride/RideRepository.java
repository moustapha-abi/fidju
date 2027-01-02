package sn.fidju.ride;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import sn.fidju.account.Role;
import sn.fidju.shared.GeoPoint;
import sn.fidju.shared.Language;
import sn.fidju.shared.PhoneNumber;

/**
 * Dépôt interne des courses et de leur journal (tables {@code rides} et {@code ride_events}, migrations V10, V11, V13,
 * V15 et V21), en SQL direct dans la transaction en cours (même connexion que JPA) : les points sont écrits et lus par
 * les fonctions de PostGIS ({@code ST_MakePoint}, {@code ST_X}, {@code ST_Y}), sans type spatial côté Java.
 *
 * <p>Toutes les valeurs passent en paramètres liés, jamais concaténées au SQL ; seuls des fragments fixes de ce fichier
 * composent la requête de la liste. Aucun point, numéro ni nom n'est journalisé.
 */
@Repository
class RideRepository {

    /** Point WGS84 en geography ; {@code NULL} si la longitude et la latitude sont nulles. */
    private static final String POINT = "ST_SetSRID(ST_MakePoint(CAST(:%1$sLng AS double precision),"
            + " CAST(:%1$sLat AS double precision)), 4326)::geography";

    private static final String INSERT_RIDE = "INSERT INTO fidju.rides"
            + " (id, origin, status, version, revision, driver_id, vehicle_id, shift_id, pickup_point, pickup_label,"
            + " pickup_landmark_id, dropoff_point, dropoff_label, dropoff_landmark_id, fare_id, announced_price_xof,"
            + " discount_xof, amount_due_xof, payment_method, customer_phone, customer_name, customer_language,"
            + " price_estimate_id, driver_note, created_at, started_at, passenger_id, promo_code)"
            + " VALUES (:id, :origin, :status, :version, :revision, :driverId, :vehicleId, :shiftId, "
            + POINT.formatted("pickup") + ", :pickupLabel, :pickupLandmarkId, " + POINT.formatted("dropoff") + ","
            + " :dropoffLabel, :dropoffLandmarkId, :fareId, :announcedPriceXof, :discountXof, :amountDueXof,"
            + " :paymentMethod, :customerPhone, :customerName, :customerLanguage, :priceEstimateId, :driverNote,"
            + " :createdAt, :startedAt, :passengerId, :promoCode)";

    /**
     * Transition de statut d'une course : nouveau statut, {@code version}, {@code revision}, attribution (chauffeur,
     * véhicule, service et heure d'attribution, renseignés vers {@code ACCEPTEE} et repris tels quels sinon), heure de
     * prise en charge (renseignée vers {@code EN_COURSE} et reprise telle quelle sinon), annulation (renseignée seulement
     * vers {@code ANNULEE}) et paiement réussi (prix final, heure, statut et identifiant du dernier paiement, renseignés
     * seulement vers {@code PAYEE}), à condition que la course soit encore dans l'état lu (statut et révision), pour
     * qu'aucune autre modification ne soit écrasée. Le motif d'annulation n'est écrit que si la course n'est pas anonymisée
     * (V38) : une colonne effacée n'est jamais réécrite, et la garde {@code rides_anonymized_guard} reste stricte.
     * L'heure d'arrivée ({@code SUR_PLACE}) n'a pas de colonne : elle est
     * relue dans le journal ({@link #RIDE_COLUMNS}).
     */
    private static final String UPDATE_STATUS = "UPDATE fidju.rides SET status = :status, version = :version,"
            + " revision = :revision, driver_id = :driverId, vehicle_id = :vehicleId, shift_id = :shiftId,"
            + " accepted_at = :acceptedAt, started_at = :startedAt, cancelled_at = :cancelledAt,"
            + " cancelled_by_user_id = :cancelledByUserId,"
            + " cancelled_by_role = :cancelledByRole, cancellation_reason = CASE WHEN anonymized_at IS NULL"
            + " THEN CAST(:cancellationReason AS varchar) END,"
            + " cancelled_from_status = :cancelledFromStatus, final_price_xof = :finalPriceXof, paid_at = :paidAt,"
            + " payment_status = :paymentStatus, last_payment_id = :lastPaymentId,"
            + " mobile_payment_deadline_at = :mobilePaymentDeadlineAt"
            + " WHERE id = :id AND status = :fromStatus AND revision = :fromRevision";

    private static final String UPDATE_PAYMENT_ATTEMPT = "UPDATE fidju.rides SET revision = :revision,"
            + " payment_status = :paymentStatus, last_payment_id = :lastPaymentId"
            + " WHERE id = :id AND status = 'TERMINEE' AND revision = :fromRevision";

    private static final String UPDATE_LAST_PAYMENT_STATUS = UPDATE_PAYMENT_ATTEMPT
            + " AND last_payment_id = :lastPaymentId";

    private static final String UPDATE_REFUNDED_AMOUNT = "UPDATE fidju.rides SET revision = :revision,"
            + " refunded_amount_xof = :refundedAmountXof"
            + " WHERE id = :id AND status = 'PAYEE' AND revision = :fromRevision";

    /**
     * Destination d'une course (point, libellé et repère), remplacée à la fin d'une course hélée. Sur une course
     * anonymisée (V38), la destination effacée n'est pas réécrite : les trois colonnes restent nulles.
     */
    private static final String UPDATE_DROPOFF = "UPDATE fidju.rides SET"
            + " dropoff_point = CASE WHEN anonymized_at IS NULL THEN " + POINT.formatted("dropoff") + " END,"
            + " dropoff_label = CASE WHEN anonymized_at IS NULL THEN CAST(:dropoffLabel AS varchar) END,"
            + " dropoff_landmark_id = CASE WHEN anonymized_at IS NULL THEN CAST(:dropoffLandmarkId AS uuid) END"
            + " WHERE id = :id";

    private static final String INSERT_EVENT = "INSERT INTO fidju.ride_events"
            + " (id, ride_id, sequence, from_status, to_status, actor_user_id, actor_role, occurred_at, recorded_at)"
            + " VALUES (:id, :rideId, :sequence, :fromStatus, :toStatus, :actorUserId, :actorRole, :occurredAt,"
            + " :recordedAt)";

    /**
     * Colonnes d'une course. L'heure d'arrivée au point de prise en charge ({@code Ride.arrivedAt}) et l'heure de fin de
     * course ({@code Ride.completedAt}) sont les heures de réception de la dernière transition vers {@code SUR_PLACE},
     * et vers {@code TERMINEE}, écrites dans le journal des événements de course (index unique
     * {@code ride_events_ride_sequence_uk}) : aucune colonne propre, aucune migration.
     */
    private static final String RIDE_COLUMNS = "SELECT id, origin, status, version, revision, driver_id, vehicle_id,"
            + " shift_id, ST_Y(pickup_point::geometry) AS pickup_lat, ST_X(pickup_point::geometry) AS pickup_lng,"
            + " pickup_label, pickup_landmark_id,"
            + " ST_Y(dropoff_point::geometry) AS dropoff_lat, ST_X(dropoff_point::geometry) AS dropoff_lng,"
            + " dropoff_label, dropoff_landmark_id, fare_id, announced_price_xof, discount_xof, amount_due_xof,"
            + " payment_method, customer_phone, customer_name, customer_language, price_estimate_id, driver_note,"
            + " passenger_id, created_at, accepted_at, (SELECT e.recorded_at FROM fidju.ride_events e WHERE e.ride_id = rides.id"
            + " AND e.to_status = 'SUR_PLACE' ORDER BY e.sequence DESC LIMIT 1) AS arrived_at, started_at,"
            + " (SELECT e.recorded_at FROM fidju.ride_events e WHERE e.ride_id = rides.id"
            + " AND e.to_status = 'TERMINEE' ORDER BY e.sequence DESC LIMIT 1) AS completed_at, cancelled_at,"
            + " cancelled_by_user_id, cancelled_by_role,"
            + " cancellation_reason, cancelled_from_status, final_price_xof, paid_at, last_payment_id, payment_status,"
            + " mobile_payment_deadline_at, anonymized_at, promo_code, refunded_amount_xof"
            + " FROM fidju.rides";

    private static final String SELECT_RIDE = RIDE_COLUMNS + " WHERE id = :id";

    /**
     * Course verrouillée jusqu'à la fin de la transaction : une autre écriture de la même course (annulation, transition)
     * attend, puis relit l'état validé ({@link #lockById}).
     */
    private static final String LOCK_RIDE = "SELECT id FROM fidju.rides WHERE id = :id FOR UPDATE";

    /** Courses de la file des demandes sans chauffeur (index partiel rides_awaiting_operator_idx, V15). */
    private static final String SELECT_AWAITING_OPERATOR = RIDE_COLUMNS + " WHERE status = 'DISPATCH_OPERATEUR'";

    /**
     * Page du journal d'une course ({@code listRideEvents}) : rang strictement supérieur à {@code :after}, par rang
     * croissant (index unique {@code ride_events_ride_sequence_uk}, V10). Le motif d'annulation n'est pas dans le
     * journal : il est relu sur la course (V13).
     */
    private static final String SELECT_EVENTS_PAGE = "SELECT id, ride_id, sequence, from_status, to_status,"
            + " actor_user_id, actor_role, occurred_at, recorded_at FROM fidju.ride_events"
            + " WHERE ride_id = :rideId AND sequence > :after ORDER BY sequence LIMIT :size";

    private static final String ACTIVE_RIDE_OF_DRIVER = "SELECT EXISTS (SELECT 1 FROM fidju.rides"
            + " WHERE driver_id = :driverId AND status IN ('ACCEPTEE', 'SUR_PLACE', 'EN_COURSE'))";

    private static final String ACTIVE_RIDES_OF_DRIVERS = "SELECT driver_id, id FROM fidju.rides"
            + " WHERE driver_id IN (:driverIds) AND status IN ('ACCEPTEE', 'SUR_PLACE', 'EN_COURSE')";

    /**
     * Course {@code ACCEPTEE}, {@code SUR_PLACE} ou {@code EN_COURSE} rattachée à un service (index
     * {@code rides_shift_idx}) ; au plus une, le chauffeur du service n'ayant qu'une course active
     * ({@code rides_active_driver_uk}).
     */
    private static final String SELECT_ACTIVE_OF_SHIFT =
            RIDE_COLUMNS + " WHERE shift_id = :shiftId AND status IN ('ACCEPTEE', 'SUR_PLACE', 'EN_COURSE')";

    /**
     * Courses d'un service (index {@code rides_shift_idx}), réduites à l'origine, au statut et au statut du dernier
     * paiement, pour les compteurs du récapitulatif de service ({@link RideShiftStatistics}).
     */
    private static final String SHIFT_RIDE_LINES = "SELECT origin, status, payment_status FROM fidju.rides"
            + " WHERE shift_id = :shiftId";

    /** Statut du dernier paiement d'une course payée ({@code PaymentStatus} du contrat). */
    static final String PAYMENT_SUCCEEDED = "SUCCEEDED";

    private final NamedParameterJdbcTemplate jdbc;

    RideRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Événement de course à écrire dans le journal (schéma {@code RideEvent}). */
    record NewRideEvent(
            UUID id,
            UUID rideId,
            long sequence,
            RideStatus fromStatus,
            RideStatus toStatus,
            UUID actorUserId,
            String actorRole,
            Instant occurredAt,
            Instant recordedAt) {}

    /**
     * Ligne lue du journal des événements de course (table {@code ride_events}, V10).
     *
     * @param actorUserId auteur, {@code null} pour une action du système
     * @param actorRole rôle de l'auteur ({@code Actor.role} du contrat, {@code SYSTEM} compris)
     * @param occurredAt heure de l'action sur l'appareil, {@code null} si elle n'a pas été fournie
     */
    record StoredRideEvent(
            UUID id,
            UUID rideId,
            long sequence,
            RideStatus fromStatus,
            RideStatus toStatus,
            UUID actorUserId,
            String actorRole,
            Instant occurredAt,
            Instant recordedAt) {}

    /** Vrai si le chauffeur a une course {@code ACCEPTEE}, {@code SUR_PLACE} ou {@code EN_COURSE}. */
    boolean hasActiveRide(UUID driverId) {
        Boolean exists = jdbc.queryForObject(
                ACTIVE_RIDE_OF_DRIVER, new MapSqlParameterSource("driverId", driverId), Boolean.class);
        return Boolean.TRUE.equals(exists);
    }

    /**
     * Course {@code ACCEPTEE}, {@code SUR_PLACE} ou {@code EN_COURSE} de chacun des chauffeurs donnés (au plus une par
     * chauffeur, index unique {@code rides_active_driver_uk}).
     */
    Map<UUID, UUID> activeRidesOfDrivers(Collection<UUID> driverIds) {
        Map<UUID, UUID> rideByDriver = new HashMap<>();
        jdbc.query(
                ACTIVE_RIDES_OF_DRIVERS,
                new MapSqlParameterSource("driverIds", List.copyOf(driverIds)),
                (RowCallbackHandler) rs ->
                        rideByDriver.put(rs.getObject("driver_id", UUID.class), rs.getObject("id", UUID.class)));
        return Map.copyOf(rideByDriver);
    }

    /** Course active du service (voir {@link #SELECT_ACTIVE_OF_SHIFT}), vide s'il n'en a pas. */
    Optional<StoredRide> findActiveOfShift(UUID shiftId) {
        return jdbc.query(
                        SELECT_ACTIVE_OF_SHIFT,
                        new MapSqlParameterSource().addValue("shiftId", shiftId, Types.OTHER),
                        RideRepository::ride)
                .stream()
                .findFirst();
    }

    /** Courses du service, réduites à l'origine, au statut et au statut du dernier paiement ; aucune donnée du client. */
    List<ShiftRideLine> findLinesOfShift(UUID shiftId) {
        return jdbc.query(
                SHIFT_RIDE_LINES,
                new MapSqlParameterSource().addValue("shiftId", shiftId, Types.OTHER),
                (row, index) -> new ShiftRideLine(
                        RideOrigin.valueOf(row.getString("origin")),
                        RideStatus.valueOf(row.getString("status")),
                        row.getString("payment_status")));
    }

    /** Nom de l'index unique partiel « une seule course ouverte par passager » (migration V45, ADR 0069). */
    static final String OPEN_PASSENGER_INDEX = "rides_open_passenger_uk";

    /** Nom du point de sauvegarde qui entoure l'usage d'un code et l'insertion d'une course. */
    private static final String PROMO_USAGE_SAVEPOINT = "ride_promo_usage";

    /** Pose le point de sauvegarde pris avant l'enregistrement de l'usage d'un code promotionnel. */
    void markBeforePromoCodeUsage() {
        jdbc.getJdbcOperations().execute("SAVEPOINT " + PROMO_USAGE_SAVEPOINT);
    }

    /**
     * Annule ce qui a été écrit depuis {@link #markBeforePromoCodeUsage} (usage du code et compteur), sans annuler la
     * transaction : la course n'a pas été créée.
     */
    void undoPromoCodeUsage() {
        jdbc.getJdbcOperations().execute("ROLLBACK TO SAVEPOINT " + PROMO_USAGE_SAVEPOINT);
    }

    /** Nom du point de sauvegarde de {@link #insertUnlessPassengerHasOpenRide}. */
    private static final String OPEN_PASSENGER_SAVEPOINT = "passenger_ride_insert";

    /** Statuts d'une course ouverte pour la règle de commande, repris de {@link RideStatus#isOpenForPassengerOrder}. */
    static final List<String> OPEN_STATUSES = java.util.Arrays.stream(RideStatus.values())
            .filter(RideStatus::isOpenForPassengerOrder)
            .map(RideStatus::name)
            .toList();

    private static final String EXISTS_OPEN_RIDE = "SELECT EXISTS (SELECT 1 FROM fidju.rides WHERE passenger_id = :passengerId"
            + " AND status IN ("
            + OPEN_STATUSES.stream().map(status -> "'" + status + "'").collect(Collectors.joining(", "))
            + "))";

    /** Vrai si le passager a une course de {@code DEMANDEE} à {@code EN_COURSE} (L1-ACC-03). */
    boolean hasActiveRideOfPassenger(UUID passengerId) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM fidju.rides WHERE passenger_id = :passengerId AND status IN ('DEMANDEE',"
                        + " 'RECHERCHE', 'DISPATCH_OPERATEUR', 'ACCEPTEE', 'SUR_PLACE', 'EN_COURSE'))",
                new MapSqlParameterSource("passengerId", passengerId),
                Boolean.class));
    }

    /**
     * Vrai si le passager a une course {@code TERMINEE} non payée terminée à {@code since} ou après, avec la même
     * définition et la même heure de fin que {@link #findUnpaidPage}.
     */
    boolean hasUnpaidRideOfPassengerEndedSince(UUID passengerId, Instant since) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM fidju.rides WHERE passenger_id = :passengerId AND status = 'TERMINEE'"
                        + " AND payment_status IS DISTINCT FROM '" + PAYMENT_SUCCEEDED + "'"
                        + " AND COALESCE((SELECT e.recorded_at FROM fidju.ride_events e WHERE e.ride_id = rides.id"
                        + " AND e.to_status = 'TERMINEE' ORDER BY e.sequence DESC LIMIT 1), created_at) >= :since)",
                new MapSqlParameterSource()
                        .addValue("passengerId", passengerId)
                        .addValue("since", utc(since), Types.TIMESTAMP_WITH_TIMEZONE),
                Boolean.class));
    }

    /**
     * Vrai si le compte passager a une course ouverte ({@link RideStatus#isOpenForPassengerOrder}). Lecture préalable
     * qui évite d'écrire pour un refus évident ; la garantie reste l'index {@value #OPEN_PASSENGER_INDEX}.
     */
    boolean hasOpenRide(UUID passengerId) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                EXISTS_OPEN_RIDE, new MapSqlParameterSource("passengerId", passengerId), Boolean.class));
    }

    /**
     * Écrit la course d'un passager dans un point de sauvegarde de la transaction en cours : si l'insertion viole l'index
     * {@value #OPEN_PASSENGER_INDEX} (une autre commande du même compte a gagné la course de vitesse), la transaction
     * revient au point de sauvegarde, reste utilisable, et la méthode rend {@code false}. Toute autre violation est
     * relancée telle quelle. Le message de la base, qui contient l'identifiant du compte, n'est ni journalisé ni propagé
     * pour la violation reconnue.
     *
     * @return {@code true} si la course est écrite, {@code false} si le passager a déjà une course ouverte
     */
    boolean insertUnlessPassengerHasOpenRide(StoredRide ride) {
        jdbc.getJdbcOperations().execute("SAVEPOINT " + OPEN_PASSENGER_SAVEPOINT);
        try {
            insert(ride);
        } catch (DataIntegrityViolationException e) {
            if (!violatesOpenPassengerIndex(e)) {
                throw e;
            }
            jdbc.getJdbcOperations().execute("ROLLBACK TO SAVEPOINT " + OPEN_PASSENGER_SAVEPOINT);
            return false;
        }
        jdbc.getJdbcOperations().execute("RELEASE SAVEPOINT " + OPEN_PASSENGER_SAVEPOINT);
        return true;
    }

    /**
     * Violation d'unicité (SQLSTATE 23505) de l'index des courses ouvertes, reconnue par le nom de la contrainte que le
     * serveur indique ({@code PSQLException.getServerErrorMessage().getConstraint()}), jamais par le texte du message,
     * qui dépend de {@code lc_messages}. Le pilote n'existe qu'à l'exécution : il est lu par réflexion.
     */
    static boolean violatesOpenPassengerIndex(Throwable failure) {
        Throwable cause = failure;
        for (int depth = 0; cause != null && depth < 10; depth++, cause = cause.getCause()) {
            if (cause instanceof SQLException sql
                    && "23505".equals(sql.getSQLState())
                    && OPEN_PASSENGER_INDEX.equalsIgnoreCase(constraintName(sql))) {
                return true;
            }
        }
        return false;
    }

    private static String constraintName(SQLException sql) {
        try {
            Object message = sql.getClass().getMethod("getServerErrorMessage").invoke(sql);
            if (message == null) {
                return null;
            }
            return message.getClass().getMethod("getConstraint").invoke(message) instanceof String name ? name : null;
        } catch (ReflectiveOperationException | RuntimeException e) {
            return null;
        }
    }

    void insert(StoredRide ride) {
        Place pickup = ride.pickup();
        Place dropoff = ride.dropoff();
        Customer customer = ride.customer();
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("id", ride.id())
                .addValue("origin", ride.origin().name())
                .addValue("status", ride.status().name())
                .addValue("version", ride.version())
                .addValue("revision", ride.revision())
                .addValue("driverId", ride.driverId(), Types.OTHER)
                .addValue("vehicleId", ride.vehicleId(), Types.OTHER)
                .addValue("shiftId", ride.shiftId(), Types.OTHER)
                .addValue("pickupLat", pickup.point().lat(), Types.DOUBLE)
                .addValue("pickupLng", pickup.point().lng(), Types.DOUBLE)
                .addValue("pickupLabel", pickup.label(), Types.VARCHAR)
                .addValue("pickupLandmarkId", pickup.landmarkId(), Types.OTHER)
                .addValue("dropoffLat", dropoff == null ? null : dropoff.point().lat(), Types.DOUBLE)
                .addValue("dropoffLng", dropoff == null ? null : dropoff.point().lng(), Types.DOUBLE)
                .addValue("dropoffLabel", dropoff == null ? null : dropoff.label(), Types.VARCHAR)
                .addValue("dropoffLandmarkId", dropoff == null ? null : dropoff.landmarkId(), Types.OTHER)
                .addValue("fareId", ride.fareId())
                .addValue("announcedPriceXof", ride.announcedPriceXof())
                .addValue("discountXof", ride.discountXof())
                .addValue("amountDueXof", ride.amountDueXof())
                .addValue("paymentMethod", ride.paymentMethod().name())
                .addValue("customerPhone", customer == null ? null : customer.phone().value(), Types.VARCHAR)
                .addValue("customerName", customer == null ? null : customer.name(), Types.VARCHAR)
                .addValue(
                        "customerLanguage",
                        customer == null || customer.language() == null ? null : customer.language().code(),
                        Types.VARCHAR)
                .addValue("priceEstimateId", ride.priceEstimateId(), Types.OTHER)
                .addValue("driverNote", ride.driverNote(), Types.VARCHAR)
                .addValue("createdAt", utc(ride.createdAt()), Types.TIMESTAMP_WITH_TIMEZONE)
                .addValue("startedAt", utc(ride.startedAt()), Types.TIMESTAMP_WITH_TIMEZONE)
                .addValue("passengerId", ride.passengerId(), Types.OTHER)
                .addValue("promoCode", ride.promoCode(), Types.VARCHAR);
        jdbc.update(INSERT_RIDE, parameters);
    }

    /**
     * Écrit la transition de {@code from} vers {@code to} (statut, {@code version}, {@code revision}).
     *
     * @return la course telle qu'elle est enregistrée : {@code to}, sans destination ni motif d'annulation si la course
     *     est anonymisée (V38), dont ces colonnes ne sont pas réécrites. Réponse, réponse mémorisée et message temps réel
     *     partent de cet objet, jamais de {@code to}
     * @throws IllegalStateException si la course n'est plus dans l'état {@code from} : modification concurrente, la
     *     transaction est annulée
     */
    StoredRide updateStatus(StoredRide from, StoredRide to) {
        StoredRide.Cancellation cancellation = to.cancellation();
        StoredRide.Paid paid = to.paid();
        int updated = jdbc.update(UPDATE_STATUS, new MapSqlParameterSource()
                .addValue("id", to.id())
                .addValue("status", to.status().name())
                .addValue("version", to.version())
                .addValue("revision", to.revision())
                .addValue("driverId", to.driverId(), Types.OTHER)
                .addValue("vehicleId", to.vehicleId(), Types.OTHER)
                .addValue("shiftId", to.shiftId(), Types.OTHER)
                .addValue("acceptedAt", utc(to.acceptedAt()), Types.TIMESTAMP_WITH_TIMEZONE)
                .addValue("startedAt", utc(to.startedAt()), Types.TIMESTAMP_WITH_TIMEZONE)
                .addValue(
                        "cancelledAt",
                        cancellation == null ? null : utc(cancellation.at()),
                        Types.TIMESTAMP_WITH_TIMEZONE)
                .addValue("cancelledByUserId", cancellation == null ? null : cancellation.byUserId(), Types.OTHER)
                .addValue(
                        "cancelledByRole", cancellation == null ? null : cancellation.byRole().name(), Types.VARCHAR)
                .addValue("cancellationReason", cancellation == null ? null : cancellation.reason(), Types.VARCHAR)
                .addValue(
                        "cancelledFromStatus",
                        cancellation == null ? null : cancellation.fromStatus().name(),
                        Types.VARCHAR)
                .addValue("finalPriceXof", paid == null ? null : paid.finalPriceXof(), Types.BIGINT)
                .addValue("paidAt", paid == null ? null : utc(paid.at()), Types.TIMESTAMP_WITH_TIMEZONE)
                // Seul un paiement réussi est enregistré sur la course (L1-PAY-01) ; une course à montant dû nul passée
                // à PAYEE sans paiement n'a ni dernier paiement ni statut de paiement.
                .addValue("paymentStatus", paymentStatus(paid), Types.VARCHAR)
                .addValue("lastPaymentId", paid == null ? null : paid.paymentId(), Types.OTHER)
                .addValue(
                        "mobilePaymentDeadlineAt",
                        utc(to.mobilePaymentDeadlineAt()),
                        Types.TIMESTAMP_WITH_TIMEZONE)
                .addValue("fromStatus", from.status().name())
                .addValue("fromRevision", from.revision()));
        if (updated != 1) {
            throw new IllegalStateException("Course " + to.id() + " modifiée pendant sa transition.");
        }
        if (!Objects.equals(from.dropoff(), to.dropoff())) {
            updateDropoff(to.id(), to.dropoff());
        }
        boolean carriesErasable =
                to.dropoff() != null || (cancellation != null && cancellation.reason() != null);
        if (carriesErasable && isAnonymized(to.id())) {
            return to.withoutErasedPlaces();
        }
        return to;
    }

    /**
     * Nouvelle tentative de paiement mobile d'une course {@code TERMINEE} verrouillée : dernier paiement, son statut et
     * la révision.
     */
    void updatePaymentAttempt(StoredRide from, StoredRide to, UUID paymentId) {
        int updated = jdbc.update(UPDATE_PAYMENT_ATTEMPT, new MapSqlParameterSource()
                .addValue("id", to.id())
                .addValue("revision", to.revision())
                .addValue("paymentStatus", to.attemptStatus(), Types.VARCHAR)
                .addValue("lastPaymentId", paymentId, Types.OTHER)
                .addValue("fromRevision", from.revision()));
        if (updated != 1) {
            throw new IllegalStateException("Course " + to.id() + " modifiée pendant sa demande de paiement.");
        }
    }

    /**
     * Écrit le nouveau statut du dernier paiement d'une course {@code TERMINEE}.
     *
     * @return faux, sans rien écrire, si la course n'est pas {@code TERMINEE} ou si ce paiement n'est pas son dernier
     */
    boolean updateLastPaymentStatus(StoredRide from, StoredRide to, UUID paymentId) {
        return jdbc.update(UPDATE_LAST_PAYMENT_STATUS, new MapSqlParameterSource()
                        .addValue("id", to.id())
                        .addValue("revision", to.revision())
                        .addValue("paymentStatus", to.attemptStatus(), Types.VARCHAR)
                        .addValue("lastPaymentId", paymentId, Types.OTHER)
                        .addValue("fromRevision", from.revision()))
                == 1;
    }

    /** Total remboursé d'une course {@code PAYEE} ({@link StoredRide#refunded}). */
    void updateRefundedAmount(StoredRide from, StoredRide to) {
        int updated = jdbc.update(UPDATE_REFUNDED_AMOUNT, new MapSqlParameterSource()
                .addValue("id", to.id())
                .addValue("revision", to.revision())
                .addValue("refundedAmountXof", to.paid().refundedAmountXof())
                .addValue("fromRevision", from.revision()));
        if (updated != 1) {
            throw new IllegalStateException("Course " + to.id() + " modifiée pendant son remboursement.");
        }
    }

    /** Course anonymisée (V38) ; lue dans la transaction de l'écriture, course déjà verrouillée. */
    private boolean isAnonymized(UUID id) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT anonymized_at IS NOT NULL FROM fidju.rides WHERE id = :id",
                new MapSqlParameterSource("id", id),
                Boolean.class));
    }

    /**
     * Statut du dernier paiement écrit sur la course : {@code SUCCEEDED} pour un paiement réussi, {@code null} sans
     * paiement (course non payée, ou course à montant dû nul passée à {@code PAYEE} sans paiement).
     */
    static String paymentStatus(StoredRide.Paid paid) {
        return paid == null || paid.paymentId() == null ? null : PAYMENT_SUCCEEDED;
    }

    /**
     * Destination saisie par le chauffeur d'une course hélée à la fin de course ({@code completeRide}), écrite dans la
     * transaction de la transition, course déjà verrouillée ; le point, le libellé et le repère sont remplacés ensemble
     * (contrainte rides_dropoff_place_ck, V10).
     */
    private void updateDropoff(UUID id, Place dropoff) {
        jdbc.update(UPDATE_DROPOFF, new MapSqlParameterSource()
                .addValue("id", id)
                .addValue("dropoffLat", dropoff == null ? null : dropoff.point().lat(), Types.DOUBLE)
                .addValue("dropoffLng", dropoff == null ? null : dropoff.point().lng(), Types.DOUBLE)
                .addValue("dropoffLabel", dropoff == null ? null : dropoff.label(), Types.VARCHAR)
                .addValue("dropoffLandmarkId", dropoff == null ? null : dropoff.landmarkId(), Types.OTHER));
    }

    void insert(NewRideEvent event) {
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("id", event.id())
                .addValue("rideId", event.rideId())
                .addValue("sequence", event.sequence())
                .addValue("fromStatus", event.fromStatus() == null ? null : event.fromStatus().name(), Types.VARCHAR)
                .addValue("toStatus", event.toStatus().name())
                .addValue("actorUserId", event.actorUserId(), Types.OTHER)
                .addValue("actorRole", event.actorRole())
                .addValue("occurredAt", utc(event.occurredAt()), Types.TIMESTAMP_WITH_TIMEZONE)
                .addValue("recordedAt", utc(event.recordedAt()), Types.TIMESTAMP_WITH_TIMEZONE);
        jdbc.update(INSERT_EVENT, parameters);
    }

    Optional<StoredRide> findById(UUID id) {
        return jdbc.query(SELECT_RIDE, new MapSqlParameterSource("id", id), RideRepository::ride).stream()
                .findFirst();
    }

    /**
     * Course lue et verrouillée ({@code FOR UPDATE}) jusqu'à la fin de la transaction en cours : deux annulations, ou
     * une annulation et une autre transition, de la même course passent l'une après l'autre, et la seconde voit l'état
     * écrit par la première.
     *
     * <p>Le verrou est pris par une première requête, puis la course est relue par une requête distincte : en
     * {@code READ COMMITTED}, une requête qui a attendu le verrou ne revoit à jour que la ligne verrouillée, pas ses
     * sous-requêtes (heure d'arrivée lue dans {@code ride_events}). La seconde requête prend un nouvel instantané, qui
     * voit le journal validé par la transaction précédente.
     */
    Optional<StoredRide> lockById(UUID id) {
        MapSqlParameterSource parameters = new MapSqlParameterSource("id", id);
        if (jdbc.queryForList(LOCK_RIDE, parameters, UUID.class).isEmpty()) {
            return Optional.empty();
        }
        return findById(id);
    }

    /**
     * Page de {@code listRides} : courses qui passent les filtres, triées par heure de création décroissante puis par
     * identifiant décroissant, strictement après {@code after} s'il est donné.
     *
     * @param onlyDriverId périmètre du chauffeur (ses courses seulement), ou {@code null} pour toutes les courses
     * @param onlyPassengerId périmètre du passager (les courses de son compte seulement, index partiel de V39), ou
     *     {@code null}
     * @param size nombre maximal de courses lues
     */
    List<StoredRide> findPage(
            RideFilter filter, UUID onlyDriverId, UUID onlyPassengerId, RideCursor.Key after, int size) {
        StringBuilder sql = new StringBuilder(RIDE_COLUMNS).append(" WHERE TRUE");
        MapSqlParameterSource parameters = new MapSqlParameterSource();
        if (onlyDriverId != null) {
            sql.append(" AND driver_id = :onlyDriverId");
            parameters.addValue("onlyDriverId", onlyDriverId);
        }
        if (onlyPassengerId != null) {
            sql.append(" AND passenger_id = :onlyPassengerId");
            parameters.addValue("onlyPassengerId", onlyPassengerId);
        }
        if (!filter.statuses().isEmpty()) {
            sql.append(" AND status IN (:statuses)");
            parameters.addValue("statuses", filter.statuses().stream().map(Enum::name).sorted().toList());
        }
        if (filter.origin() != null) {
            sql.append(" AND origin = :origin");
            parameters.addValue("origin", filter.origin().name());
        }
        if (filter.driverId() != null) {
            sql.append(" AND driver_id = :driverId");
            parameters.addValue("driverId", filter.driverId());
        }
        if (filter.vehicleId() != null) {
            sql.append(" AND vehicle_id = :vehicleId");
            parameters.addValue("vehicleId", filter.vehicleId());
        }
        if (filter.shiftId() != null) {
            sql.append(" AND shift_id = :shiftId");
            parameters.addValue("shiftId", filter.shiftId());
        }
        if (filter.customerPhone() != null) {
            sql.append(" AND customer_phone = :customerPhone");
            parameters.addValue("customerPhone", filter.customerPhone().value());
        }
        if (filter.from() != null) {
            sql.append(" AND created_at >= :from");
            parameters.addValue("from", utc(filter.from()), Types.TIMESTAMP_WITH_TIMEZONE);
        }
        if (filter.to() != null) {
            sql.append(" AND created_at < :to");
            parameters.addValue("to", utc(filter.to()), Types.TIMESTAMP_WITH_TIMEZONE);
        }
        if (after != null) {
            sql.append(" AND (created_at, id) < (:afterCreatedAt, :afterId)");
            parameters.addValue("afterCreatedAt", utc(after.createdAt()), Types.TIMESTAMP_WITH_TIMEZONE);
            parameters.addValue("afterId", after.id());
        }
        sql.append(" ORDER BY created_at DESC, id DESC LIMIT :size");
        parameters.addValue("size", size);
        return jdbc.query(sql.toString(), parameters, RideRepository::ride);
    }

    /**
     * Courses non payées ({@link RideQueries#findUnpaidRides}) : {@code TERMINEE} et sans paiement réussi (même règle
     * que {@link RideShiftStatistics#counts}), triées par heure de fin de course croissante ({@code ended_at} : heure
     * de réception de la dernière transition vers {@code TERMINEE}, ou heure de création à défaut) puis par identifiant
     * croissant, strictement après {@code after} s'il est donné. {@code from} inclus et {@code to} exclu portent sur
     * la même heure. Peu de courses restent {@code TERMINEE} (elles en sortent au paiement) : aucun index propre.
     *
     * @param size nombre maximal de courses lues
     */
    List<UnpaidRideRow> findUnpaidPage(RideQueries.UnpaidRideCriteria criteria, RideQueries.UnpaidRidePosition after,
            int size) {
        StringBuilder inner = new StringBuilder(RIDE_COLUMNS)
                .append(" WHERE status = 'TERMINEE' AND payment_status IS DISTINCT FROM '")
                .append(PAYMENT_SUCCEEDED)
                .append("'");
        MapSqlParameterSource parameters = new MapSqlParameterSource();
        if (criteria.driverId() != null) {
            inner.append(" AND driver_id = :driverId");
            parameters.addValue("driverId", criteria.driverId());
        }
        if (criteria.shiftId() != null) {
            inner.append(" AND shift_id = :shiftId");
            parameters.addValue("shiftId", criteria.shiftId());
        }
        if (criteria.paymentMethod() != null) {
            inner.append(" AND payment_method = :paymentMethod");
            parameters.addValue("paymentMethod", criteria.paymentMethod());
        }
        StringBuilder sql = new StringBuilder("SELECT * FROM (SELECT unpaid.*,")
                .append(" COALESCE(unpaid.completed_at, unpaid.created_at) AS ended_at FROM (")
                .append(inner)
                .append(") unpaid) ended WHERE TRUE");
        if (criteria.from() != null) {
            sql.append(" AND ended_at >= :from");
            parameters.addValue("from", utc(criteria.from()), Types.TIMESTAMP_WITH_TIMEZONE);
        }
        if (criteria.to() != null) {
            sql.append(" AND ended_at < :to");
            parameters.addValue("to", utc(criteria.to()), Types.TIMESTAMP_WITH_TIMEZONE);
        }
        if (after != null) {
            sql.append(" AND (ended_at, id) > (:afterEndedAt, :afterId)");
            parameters.addValue("afterEndedAt", utc(after.endedAt()), Types.TIMESTAMP_WITH_TIMEZONE);
            parameters.addValue("afterId", after.rideId());
        }
        sql.append(" ORDER BY ended_at, id LIMIT :size");
        parameters.addValue("size", size);
        return jdbc.query(
                sql.toString(),
                parameters,
                (rs, row) -> new UnpaidRideRow(ride(rs, row), instant(rs, "ended_at")));
    }

    /**
     * Prochaine course dont le délai d'attente du paiement mobile est atteint à {@code now} et dont le message
     * {@code PAYMENT_TIMEOUT} n'a pas été émis, verrouillée ({@code FOR UPDATE SKIP LOCKED}) jusqu'à la fin de la
     * transaction en cours : une course déjà verrouillée (par un paiement, ou par une autre instance du cœur) est
     * sautée. Par échéance croissante puis identifiant (index {@code rides_mobile_payment_due_idx}, V51). Même critère
     * « non payée » que {@link #findUnpaidPage}.
     *
     * @param excluded courses jamais sélectionnées (échec de leur traitement dans la passe en cours), éventuellement vide
     */
    Optional<UUID> lockNextMobilePaymentTimeout(Instant now, java.util.Set<UUID> excluded) {
        MapSqlParameterSource parameters =
                new MapSqlParameterSource().addValue("now", utc(now), Types.TIMESTAMP_WITH_TIMEZONE);
        String exclusion = "";
        if (!excluded.isEmpty()) {
            exclusion = " AND r.id NOT IN (:excluded)";
            parameters.addValue("excluded", List.copyOf(excluded));
        }
        return jdbc
                .queryForList(
                        "SELECT r.id FROM fidju.rides r WHERE r.status = 'TERMINEE'"
                                + " AND r.mobile_payment_deadline_at IS NOT NULL"
                                + " AND r.mobile_payment_deadline_at <= :now"
                                + " AND r.payment_status IS DISTINCT FROM '" + PAYMENT_SUCCEEDED + "'"
                                + exclusion
                                + " AND NOT EXISTS (SELECT 1 FROM fidju.ride_payment_timeouts t WHERE t.ride_id = r.id)"
                                + " ORDER BY r.mobile_payment_deadline_at, r.id LIMIT 1 FOR UPDATE OF r SKIP LOCKED",
                        parameters,
                        UUID.class)
                .stream()
                .findFirst();
    }

    /**
     * Note l'émission de {@code PAYMENT_TIMEOUT} de la course (V51).
     *
     * @return vrai si le marqueur vient d'être posé ; faux s'il existait déjà (émission déjà faite, par une autre
     *     instance ou avant un redémarrage) : l'appelant n'émet rien
     */
    boolean markPaymentTimeoutEmitted(UUID rideId, Instant emittedAt) {
        return jdbc.update(
                        "INSERT INTO fidju.ride_payment_timeouts (ride_id, emitted_at) VALUES (:rideId, :emittedAt)"
                                + " ON CONFLICT (ride_id) DO NOTHING",
                        new MapSqlParameterSource()
                                .addValue("rideId", rideId)
                                .addValue("emittedAt", utc(emittedAt), Types.TIMESTAMP_WITH_TIMEZONE))
                == 1;
    }

    /** Course non payée lue, avec sa clé de tri. */
    record UnpaidRideRow(StoredRide ride, Instant endedAt) {}

    /**
     * Page de {@code listUnassignedRides} : courses {@code DISPATCH_OPERATEUR}, triées par heure de création croissante
     * puis par identifiant croissant, strictement après {@code after} s'il est donné.
     *
     * @param size nombre maximal de courses lues
     */
    List<StoredRide> findAwaitingOperatorPage(RideCursor.Key after, int size) {
        StringBuilder sql = new StringBuilder(SELECT_AWAITING_OPERATOR);
        MapSqlParameterSource parameters = new MapSqlParameterSource();
        if (after != null) {
            sql.append(" AND (created_at, id) > (:afterCreatedAt, :afterId)");
            parameters.addValue("afterCreatedAt", utc(after.createdAt()), Types.TIMESTAMP_WITH_TIMEZONE);
            parameters.addValue("afterId", after.id());
        }
        sql.append(" ORDER BY created_at, id LIMIT :size");
        parameters.addValue("size", size);
        return jdbc.query(sql.toString(), parameters, RideRepository::ride);
    }

    /**
     * Page de {@code listRideEvents} : événements de la course de rang strictement supérieur à {@code afterSequence}
     * (0 pour la première page), par rang croissant.
     *
     * @param size nombre maximal d'événements lus
     */
    List<StoredRideEvent> findEventsPage(UUID rideId, long afterSequence, int size) {
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("rideId", rideId)
                .addValue("after", afterSequence)
                .addValue("size", size);
        return jdbc.query(SELECT_EVENTS_PAGE, parameters, RideRepository::event);
    }

    private static StoredRideEvent event(ResultSet rs, int row) throws SQLException {
        String fromStatus = rs.getString("from_status");
        return new StoredRideEvent(
                rs.getObject("id", UUID.class),
                rs.getObject("ride_id", UUID.class),
                rs.getLong("sequence"),
                fromStatus == null ? null : RideStatus.valueOf(fromStatus),
                RideStatus.valueOf(rs.getString("to_status")),
                rs.getObject("actor_user_id", UUID.class),
                rs.getString("actor_role"),
                instant(rs, "occurred_at"),
                instant(rs, "recorded_at"));
    }

    private static StoredRide ride(ResultSet rs, int row) throws SQLException {
        Double dropoffLat = rs.getObject("dropoff_lat", Double.class);
        Double dropoffLng = rs.getObject("dropoff_lng", Double.class);
        Place dropoff = dropoffLat == null || dropoffLng == null
                ? null
                : new Place(
                        new GeoPoint(dropoffLat, dropoffLng),
                        rs.getString("dropoff_label"),
                        rs.getObject("dropoff_landmark_id", UUID.class));
        // Départ absent d'une course anonymisée (V38) : jamais un point par défaut.
        Double pickupLat = rs.getObject("pickup_lat", Double.class);
        Double pickupLng = rs.getObject("pickup_lng", Double.class);
        Place pickup = pickupLat == null || pickupLng == null
                ? null
                : new Place(
                        new GeoPoint(pickupLat, pickupLng),
                        rs.getString("pickup_label"),
                        rs.getObject("pickup_landmark_id", UUID.class));
        String phone = rs.getString("customer_phone");
        String language = rs.getString("customer_language");
        Customer customer = phone == null
                ? null
                : new Customer(
                        PhoneNumber.of(phone),
                        rs.getString("customer_name"),
                        language == null ? null : Language.fromCode(language));
        return new StoredRide(
                rs.getObject("id", UUID.class),
                RideOrigin.valueOf(rs.getString("origin")),
                RideStatus.valueOf(rs.getString("status")),
                rs.getLong("version"),
                rs.getLong("revision"),
                rs.getObject("driver_id", UUID.class),
                rs.getObject("vehicle_id", UUID.class),
                rs.getObject("shift_id", UUID.class),
                pickup,
                dropoff,
                rs.getObject("fare_id", UUID.class),
                rs.getLong("announced_price_xof"),
                rs.getLong("discount_xof"),
                rs.getLong("amount_due_xof"),
                PaymentMethod.valueOf(rs.getString("payment_method")),
                customer,
                rs.getObject("price_estimate_id", UUID.class),
                rs.getString("driver_note"),
                instant(rs, "created_at"),
                instant(rs, "accepted_at"),
                instant(rs, "arrived_at"),
                instant(rs, "started_at"),
                instant(rs, "completed_at"),
                cancellation(rs),
                paid(rs),
                rs.getObject("passenger_id", UUID.class),
                instant(rs, "mobile_payment_deadline_at"),
                instant(rs, "anonymized_at"),
                instant(rs, "paid_at") == null ? rs.getString("payment_status") : null,
                rs.getString("promo_code"));
    }

    /**
     * Paiement réussi lu (migration V21), ou {@code null} sans heure de paiement : les contraintes rides_paid_ck et
     * rides_paid_status_ck lient le prix final à l'heure de paiement, sur une course {@code PAYEE} seulement.
     */
    private static StoredRide.Paid paid(ResultSet rs) throws SQLException {
        Instant at = instant(rs, "paid_at");
        if (at == null) {
            return null;
        }
        return new StoredRide.Paid(
                rs.getObject("last_payment_id", UUID.class),
                rs.getLong("final_price_xof"),
                at,
                rs.getLong("refunded_amount_xof"));
    }

    /** Annulation lue (migration V13), ou {@code null} : la contrainte rides_cancellation_ck la rend complète ou vide. */
    private static StoredRide.Cancellation cancellation(ResultSet rs) throws SQLException {
        Instant at = instant(rs, "cancelled_at");
        if (at == null) {
            return null;
        }
        return new StoredRide.Cancellation(
                rs.getObject("cancelled_by_user_id", UUID.class),
                Role.valueOf(rs.getString("cancelled_by_role")),
                rs.getString("cancellation_reason"),
                RideStatus.valueOf(rs.getString("cancelled_from_status")),
                at);
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant == null ? null : instant.atOffset(ZoneOffset.UTC);
    }
}
