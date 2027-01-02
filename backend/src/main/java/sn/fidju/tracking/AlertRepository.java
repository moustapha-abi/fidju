package sn.fidju.tracking;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import sn.fidju.shared.GeoPoint;

/**
 * Dépôt interne du registre des alertes (table {@code alerts}, migration V22), en SQL direct comme le reste du module :
 * la position est écrite par PostGIS ({@code ST_MakePoint}, ordre longitude puis latitude), sans type spatial côté Java.
 * Toutes les valeurs passent en paramètres liés, jamais concaténées au SQL. Aucune coordonnée n'est journalisée.
 */
@Repository
class AlertRepository {

    private static final String COLUMNS = "id, type, status, vehicle_id, driver_id, shift_id, ride_id,"
            + " ST_Y(position::geometry) AS lat, ST_X(position::geometry) AS lng, position_recorded_at, created_at,"
            + " acknowledged_at, acknowledged_by_id, acknowledged_by_role, acknowledgement_comment, resolved_at,"
            + " maintenance_plan_id, due_odometer_km, due_date, last_maintenance_record_id,"
            + " raised_by_id, raised_by_role, passenger_id, escalated_by_sms_at,"
            + " tablet_id, held_actions, held_since, expired_actions, held_safety_outcome, safety_alert_id,"
            + " driver_document_id";

    private static final String INSERT_DRIVER_LICENSE = "INSERT INTO alerts (id, type, status, driver_id,"
            + " driver_document_id, due_date, created_at) VALUES (:id, 'DRIVER_LICENSE_EXPIRING', 'OPEN', :driverId,"
            + " :documentId, :dueDate, CAST(:createdAt AS timestamptz))"
            + " ON CONFLICT (driver_id) WHERE type = 'DRIVER_LICENSE_EXPIRING' AND status <> 'RESOLVED' DO NOTHING";

    /** Espace de noms du verrou « permis » par chauffeur ; valeur arbitraire, à ne pas réutiliser. */
    private static final int DRIVER_LICENSE_LOCK_NAMESPACE = 0x44524c43;

    /**
     * Alerte « entretien dû » ouverte, sauf si une alerte de ce type non résolue existe déjà pour le plan (index unique
     * partiel {@code alerts_maintenance_due_unresolved_plan_uk}, V26).
     */
    static final String INSERT_MAINTENANCE_DUE = "INSERT INTO alerts (id, type, status, vehicle_id, maintenance_plan_id,"
            + " due_odometer_km, due_date, last_maintenance_record_id, created_at)"
            + " VALUES (CAST(:id AS uuid), 'MAINTENANCE_DUE', 'OPEN', CAST(:vehicleId AS uuid), CAST(:planId AS uuid),"
            + " CAST(:dueOdometerKm AS bigint), CAST(:dueDate AS date), CAST(:lastMaintenanceRecordId AS uuid),"
            + " CAST(:createdAt AS timestamptz))"
            + " ON CONFLICT (maintenance_plan_id) WHERE type = 'MAINTENANCE_DUE' AND status <> 'RESOLVED' DO NOTHING";

    /**
     * Espace de noms du verrou « entretien dû » par plan (forme à deux entiers de {@code pg_advisory_xact_lock}, comme
     * {@link #TABLET_SILENT_LOCK_NAMESPACE}). Valeur arbitraire, propre à cette alerte ; à ne pas réutiliser.
     */
    static final int MAINTENANCE_DUE_LOCK_NAMESPACE = 0x4d4e5444;

    /**
     * Alerte « tablette silencieuse » ouverte, sauf si une alerte de ce type non résolue existe déjà pour le véhicule
     * (index unique partiel {@code alerts_tablet_silent_unresolved_vehicle_uk}) ou si une position du service a été
     * reçue après l'instant de référence entre-temps. Une position absente donne un point {@code NULL}
     * ({@code ST_MakePoint} est strict). Le {@code NOT EXISTS} ne voit que des positions validées : contre un envoi de
     * positions encore en cours, c'est le verrou du véhicule ({@link #lockTabletSilent}) qui protège.
     */
    static final String INSERT_TABLET_SILENT = "INSERT INTO alerts (id, type, status, vehicle_id, driver_id, shift_id,"
            + " position, position_recorded_at, created_at)"
            + " SELECT CAST(:id AS uuid), 'TABLET_SILENT', 'OPEN', CAST(:vehicleId AS uuid), CAST(:driverId AS uuid),"
            + " CAST(:shiftId AS uuid), ST_SetSRID(ST_MakePoint(CAST(:lng AS double precision),"
            + " CAST(:lat AS double precision)), 4326)::geography, CAST(:positionRecordedAt AS timestamptz),"
            + " CAST(:createdAt AS timestamptz)"
            + " WHERE NOT EXISTS (SELECT 1 FROM vehicle_positions p WHERE p.vehicle_id = CAST(:vehicleId AS uuid)"
            + " AND p.shift_id = CAST(:shiftId AS uuid) AND p.on_duty"
            + " AND p.recorded_at >= CAST(:shiftStartedAt AS timestamptz)"
            + " AND p.received_at > CAST(:silentSince AS timestamptz))"
            + " ON CONFLICT (vehicle_id) WHERE type = 'TABLET_SILENT' AND status <> 'RESOLVED' DO NOTHING";

    /**
     * Espace de noms du verrou « tablette silencieuse » par véhicule : premier entier de la forme à deux entiers de
     * {@code pg_advisory_xact_lock(int, int)}. Cette forme ne rencontre jamais les verrous à une clé {@code bigint} des
     * autres modules (idempotence, planning) : PostgreSQL les distingue ({@code objsubid} 2 contre 1 dans
     * {@code pg_locks}). Valeur arbitraire, propre à cette alerte ; à ne pas réutiliser pour un autre verrou.
     */
    static final int TABLET_SILENT_LOCK_NAMESPACE = 0x54534c54;

    static final String LOCK_TABLET_SILENT = "SELECT pg_advisory_xact_lock(:namespace, :vehicleKey)";

    /**
     * Alerte de sécurité ouverte par le déclenchement d'un passager ou d'un chauffeur (V31). Une position absente donne
     * un point {@code NULL} ({@code ST_MakePoint} est strict), comme pour la tablette silencieuse. Aucun doublon n'est
     * écarté : chaque déclenchement, avec sa propre clé d'idempotence, est une alerte.
     */
    static final String INSERT_SAFETY = "INSERT INTO alerts (id, type, status, vehicle_id, driver_id, shift_id, ride_id,"
            + " position, position_recorded_at, created_at, raised_by_id, raised_by_role, passenger_id)"
            + " VALUES (CAST(:id AS uuid), 'SAFETY', 'OPEN', CAST(:vehicleId AS uuid), CAST(:driverId AS uuid),"
            + " CAST(:shiftId AS uuid), CAST(:rideId AS uuid), ST_SetSRID(ST_MakePoint(CAST(:lng AS double precision),"
            + " CAST(:lat AS double precision)), 4326)::geography, CAST(:positionRecordedAt AS timestamptz),"
            + " CAST(:createdAt AS timestamptz), CAST(:raisedById AS uuid), :raisedByRole,"
            + " CAST(:passengerId AS uuid))";

    /** Auteur passager remplacé, jamais effacé : une alerte {@code SAFETY} a toujours un auteur (V31). */
    static final String DETACH_PASSENGER = "UPDATE alerts SET passenger_id = NULL,"
            + " raised_by_id = CASE WHEN raised_by_id = CAST(:passengerId AS uuid) THEN gen_random_uuid()"
            + " ELSE raised_by_id END"
            + " WHERE type = 'SAFETY' AND (passenger_id = CAST(:passengerId AS uuid)"
            + " OR raised_by_id = CAST(:passengerId AS uuid))"
            + " RETURNING id";

    private final NamedParameterJdbcTemplate jdbc;

    AlertRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Alerte lue en base. Ni coordonnée ni commentaire dans un journal.
     *
     * @param safety auteur et passager d'une alerte {@code SAFETY} (V31), {@code null} pour les autres types
     */
    record StoredAlert(
            UUID id,
            AlertType type,
            AlertStatus status,
            UUID vehicleId,
            UUID driverId,
            UUID shiftId,
            UUID rideId,
            GeoPoint position,
            Instant positionRecordedAt,
            Instant createdAt,
            Instant acknowledgedAt,
            UUID acknowledgedById,
            String acknowledgedByRole,
            String acknowledgementComment,
            Instant resolvedAt,
            MaintenanceDue maintenanceDue,
            Safety safety,
            HeldDetail heldDetail,
            DriverLicense driverLicense) {

        /** Alerte qui n'est pas de type {@code DRIVER_LICENSE_EXPIRING}. */
        StoredAlert(
                UUID id,
                AlertType type,
                AlertStatus status,
                UUID vehicleId,
                UUID driverId,
                UUID shiftId,
                UUID rideId,
                GeoPoint position,
                Instant positionRecordedAt,
                Instant createdAt,
                Instant acknowledgedAt,
                UUID acknowledgedById,
                String acknowledgedByRole,
                String acknowledgementComment,
                Instant resolvedAt,
                MaintenanceDue maintenanceDue,
                Safety safety,
                HeldDetail heldDetail) {
            this(id, type, status, vehicleId, driverId, shiftId, rideId, position, positionRecordedAt, createdAt,
                    acknowledgedAt, acknowledgedById, acknowledgedByRole, acknowledgementComment, resolvedAt,
                    maintenanceDue, safety, heldDetail, null);
        }

        /** Alerte qui n'est pas de type {@code HELD_DRIVER_ACTIONS} ni {@code HELD_SAFETY_ALERT}. */
        StoredAlert(
                UUID id,
                AlertType type,
                AlertStatus status,
                UUID vehicleId,
                UUID driverId,
                UUID shiftId,
                UUID rideId,
                GeoPoint position,
                Instant positionRecordedAt,
                Instant createdAt,
                Instant acknowledgedAt,
                UUID acknowledgedById,
                String acknowledgedByRole,
                String acknowledgementComment,
                Instant resolvedAt,
                MaintenanceDue maintenanceDue,
                Safety safety) {
            this(id, type, status, vehicleId, driverId, shiftId, rideId, position, positionRecordedAt, createdAt,
                    acknowledgedAt, acknowledgedById, acknowledgedByRole, acknowledgementComment, resolvedAt,
                    maintenanceDue, safety, null);
        }

        /** Alerte qui n'est pas de type {@code SAFETY} : sans auteur ni passager. */
        StoredAlert(
                UUID id,
                AlertType type,
                AlertStatus status,
                UUID vehicleId,
                UUID driverId,
                UUID shiftId,
                UUID rideId,
                GeoPoint position,
                Instant positionRecordedAt,
                Instant createdAt,
                Instant acknowledgedAt,
                UUID acknowledgedById,
                String acknowledgedByRole,
                String acknowledgementComment,
                Instant resolvedAt,
                MaintenanceDue maintenanceDue) {
            this(id, type, status, vehicleId, driverId, shiftId, rideId, position, positionRecordedAt, createdAt,
                    acknowledgedAt, acknowledgedById, acknowledgedByRole, acknowledgementComment, resolvedAt,
                    maintenanceDue, null);
        }

        @Override
        public String toString() {
            return "StoredAlert[id=" + id + ", type=" + type + ", status=" + status + ", vehicleId=" + vehicleId
                    + ", maintenancePlanId=" + (maintenanceDue == null ? null : maintenanceDue.planId())
                    + ", coordonnées et commentaire masqués]";
        }
    }

    /**
     * Permis d'une alerte {@code DRIVER_LICENSE_EXPIRING} (V76).
     *
     * @param expiresOn date d'expiration ({@code due_date})
     */
    record DriverLicense(UUID driverDocumentId, LocalDate expiresOn) {

        DriverLicense {
            Objects.requireNonNull(driverDocumentId, "driverDocumentId");
            Objects.requireNonNull(expiresOn, "expiresOn");
        }

        @Override
        public String toString() {
            return "DriverLicense[driverDocumentId=" + driverDocumentId + "]";
        }
    }

    /** Verrou consultatif de transaction : les réévaluations du permis d'un chauffeur passent l'une après l'autre. */
    void lockDriverLicense(UUID driverId) {
        jdbc.query(
                "SELECT pg_advisory_xact_lock(:namespace, :driverKey)",
                new MapSqlParameterSource()
                        .addValue("namespace", DRIVER_LICENSE_LOCK_NAMESPACE)
                        .addValue("driverKey", Objects.requireNonNull(driverId, "driverId").hashCode()),
                (ResultSetExtractor<Void>) resultSet -> null);
    }

    /** Alerte « permis » ouverte ou accusée du chauffeur (au plus une, index unique partiel). */
    Optional<StoredAlert> findUnresolvedDriverLicense(UUID driverId) {
        return jdbc.query(
                        "SELECT " + COLUMNS + " FROM alerts WHERE driver_id = :driverId"
                                + " AND type = 'DRIVER_LICENSE_EXPIRING' AND status <> 'RESOLVED'",
                        new MapSqlParameterSource("driverId", driverId),
                        (rs, row) -> map(rs))
                .stream()
                .findFirst();
    }

    /**
     * Crée l'alerte « permis », sauf doublon (alerte non résolue du chauffeur).
     *
     * @return vrai si l'alerte a été créée
     */
    boolean insertDriverLicense(UUID id, UUID driverId, DriverLicense license, Instant createdAt) {
        return jdbc.update(
                        INSERT_DRIVER_LICENSE,
                        new MapSqlParameterSource()
                                .addValue("id", id)
                                .addValue("driverId", driverId)
                                .addValue("documentId", license.driverDocumentId())
                                .addValue("dueDate", license.expiresOn(), java.sql.Types.DATE)
                                .addValue("createdAt", utc(createdAt)))
                == 1;
    }

    /**
     * Téléphone et comptes d'une alerte {@code HELD_DRIVER_ACTIONS} (V57) ou {@code HELD_SAFETY_ALERT} (V58).
     *
     * @param expired actions supprimées, {@code null} pour {@code HELD_SAFETY_ALERT}
     * @param safetyOutcome issue d'une alerte {@code HELD_SAFETY_ALERT}, {@code null} tant qu'elle est en cours et pour
     *     l'autre type
     * @param safetyAlertId alerte {@code SAFETY} réelle, avec la seule issue {@code SAFETY_ALERT_RECEIVED}
     */
    record HeldDetail(
            UUID tabletId,
            HeldDriverActionCounts held,
            Instant heldSince,
            HeldDriverActionCounts expired,
            HeldSafetyAlertOutcome safetyOutcome,
            UUID safetyAlertId) {

        /** Alerte {@code HELD_DRIVER_ACTIONS}. */
        HeldDetail(UUID tabletId, HeldDriverActionCounts held, Instant heldSince, HeldDriverActionCounts expired) {
            this(tabletId, held, heldSince, expired, null, null);
        }
    }

    /**
     * Auteur du déclenchement et passager de la course d'une alerte {@code SAFETY} : identifiants de compte seulement,
     * jamais un nom ni un numéro.
     *
     * @param raisedById compte qui a déclenché l'alerte
     * @param raisedByRole son rôle, {@code PASSENGER} ou {@code DRIVER}
     * @param passengerId compte du passager de la course, {@code null} sans compte passager
     * @param escalatedBySmsAt heure d'envoi du SMS d'escalade (heure du serveur), {@code null} tant qu'il n'est pas parti
     *     (L1-SAF-01, partie 2b-2b ; V48)
     */
    record Safety(UUID raisedById, String raisedByRole, UUID passengerId, Instant escalatedBySmsAt) {

        Safety {
            Objects.requireNonNull(raisedById, "raisedById");
            Objects.requireNonNull(raisedByRole, "raisedByRole");
        }

        /** Alerte {@code SAFETY} à la création : le SMS d'escalade n'est pas encore parti. */
        Safety(UUID raisedById, String raisedByRole, UUID passengerId) {
            this(raisedById, raisedByRole, passengerId, null);
        }
    }

    /**
     * Alerte {@code SAFETY} à créer.
     *
     * @param position position du déclenchement envoyée par l'appareil, {@code null} s'il n'en a pas envoyé ;
     *     {@code positionRecordedAt} suit (heure de réception par le serveur)
     */
    record NewSafetyAlert(
            UUID id,
            UUID rideId,
            UUID vehicleId,
            UUID driverId,
            UUID shiftId,
            Safety safety,
            GeoPoint position,
            Instant positionRecordedAt,
            Instant createdAt) {

        NewSafetyAlert {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(rideId, "rideId");
            Objects.requireNonNull(safety, "safety");
            Objects.requireNonNull(createdAt, "createdAt");
            if ((position == null) != (positionRecordedAt == null)) {
                throw new IllegalArgumentException("Une position va avec son heure de mesure.");
            }
        }

        @Override
        public String toString() {
            return "NewSafetyAlert[id=" + id + ", rideId=" + rideId + ", coordonnées masquées]";
        }
    }

    /** Détache le compte du passager des alertes {@code SAFETY} et rend les alertes modifiées (L1-ACC-03). */
    List<UUID> detachPassenger(UUID passengerId) {
        return jdbc.queryForList(DETACH_PASSENGER, new MapSqlParameterSource("passengerId", passengerId), UUID.class);
    }

    /** Crée l'alerte {@code SAFETY}, ouverte. */
    void insertSafety(NewSafetyAlert alert) {
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("id", alert.id())
                .addValue("rideId", alert.rideId())
                .addValue("vehicleId", alert.vehicleId(), java.sql.Types.OTHER)
                .addValue("driverId", alert.driverId(), java.sql.Types.OTHER)
                .addValue("shiftId", alert.shiftId(), java.sql.Types.OTHER)
                .addValue("lat", alert.position() == null ? null : alert.position().lat(), java.sql.Types.DOUBLE)
                .addValue("lng", alert.position() == null ? null : alert.position().lng(), java.sql.Types.DOUBLE)
                .addValue("positionRecordedAt", utc(alert.positionRecordedAt()))
                .addValue("createdAt", utc(alert.createdAt()))
                .addValue("raisedById", alert.safety().raisedById())
                .addValue("raisedByRole", alert.safety().raisedByRole())
                .addValue("passengerId", alert.safety().passengerId(), java.sql.Types.OTHER);
        jdbc.update(INSERT_SAFETY, params);
    }

    /**
     * Plan et échéance d'une alerte {@code MAINTENANCE_DUE} (V26), recopiée du plan à l'ouverture de l'alerte. Deux
     * échéances sont les mêmes si plan, échéances et cycle sont égaux : un entretien réalisé ouvre un nouveau cycle,
     * même quand l'échéance suivante est identique à la précédente (entretien fait dans le préavis, périodicité égale au
     * préavis).
     *
     * @param dueOdometerKm échéance par kilométrage, {@code null} si le plan n'en a pas
     * @param dueDate échéance par date (jour du fuseau métier), {@code null} si le plan n'en a pas
     * @param lastMaintenanceRecordId cycle de l'échéance : dernier entretien réalisé rattaché au plan
     *     ({@code MaintenancePlan.lastMaintenanceRecordId}), {@code null} avant le premier entretien ; absent du contrat
     */
    record MaintenanceDue(UUID planId, Long dueOdometerKm, LocalDate dueDate, UUID lastMaintenanceRecordId) {

        MaintenanceDue {
            Objects.requireNonNull(planId, "planId");
        }
    }

    /** Alerte « entretien dû » à créer, avec le véhicule du plan. */
    record NewMaintenanceDueAlert(UUID id, UUID vehicleId, MaintenanceDue due, Instant createdAt) {

        NewMaintenanceDueAlert {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(vehicleId, "vehicleId");
            Objects.requireNonNull(due, "due");
            Objects.requireNonNull(createdAt, "createdAt");
            if (due.dueOdometerKm() == null && due.dueDate() == null) {
                throw new IllegalArgumentException("Une alerte « entretien dû » porte au moins une échéance.");
            }
        }
    }

    /**
     * Verrou consultatif de transaction du plan pour l'alerte « entretien dû » : les réévaluations d'un même plan
     * passent l'une après l'autre (voir {@link MaintenanceDueAlerts}). Libéré à la fin de la transaction ; exige donc
     * une transaction.
     */
    void lockMaintenanceDue(UUID planId) {
        // Second entier : empreinte UUID#hashCode() du plan, stable ; deux plans de même empreinte passent l'un après
        // l'autre, sans autre effet.
        jdbc.query(
                "SELECT pg_advisory_xact_lock(:namespace, :planKey)",
                new MapSqlParameterSource()
                        .addValue("namespace", MAINTENANCE_DUE_LOCK_NAMESPACE)
                        .addValue("planKey", Objects.requireNonNull(planId, "planId").hashCode()),
                (ResultSetExtractor<Void>) resultSet -> null);
    }

    /** Alerte « entretien dû » ouverte ou accusée du plan (au plus une, index unique partiel). */
    Optional<StoredAlert> findUnresolvedMaintenanceDue(UUID planId) {
        return jdbc.query(
                        "SELECT " + COLUMNS + " FROM alerts WHERE maintenance_plan_id = :planId"
                                + " AND type = 'MAINTENANCE_DUE' AND status <> 'RESOLVED'",
                        new MapSqlParameterSource("planId", planId),
                        (rs, row) -> map(rs))
                .stream()
                .findFirst();
    }

    /**
     * Crée l'alerte, sauf doublon (alerte non résolue du plan).
     *
     * @return vrai si l'alerte a été créée
     */
    boolean insertMaintenanceDue(NewMaintenanceDueAlert alert) {
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("id", alert.id())
                .addValue("vehicleId", alert.vehicleId())
                .addValue("planId", alert.due().planId())
                .addValue("dueOdometerKm", alert.due().dueOdometerKm(), java.sql.Types.BIGINT)
                .addValue("dueDate", alert.due().dueDate(), java.sql.Types.DATE)
                .addValue("lastMaintenanceRecordId", alert.due().lastMaintenanceRecordId(), java.sql.Types.OTHER)
                .addValue("createdAt", utc(alert.createdAt()));
        return jdbc.update(INSERT_MAINTENANCE_DUE, params) == 1;
    }

    /**
     * Ferme ({@code RESOLVED}) une alerte ouverte ou accusée.
     *
     * @return vrai si l'alerte a été fermée
     */
    boolean resolve(UUID alertId, Instant resolvedAt) {
        return jdbc.update(
                        "UPDATE alerts SET status = 'RESOLVED',"
                                + " resolved_at = GREATEST(CAST(:resolvedAt AS timestamptz), created_at)"
                                + " WHERE id = :id AND status IN ('OPEN', 'ACKNOWLEDGED')",
                        new MapSqlParameterSource()
                                .addValue("id", alertId)
                                .addValue("resolvedAt", utc(resolvedAt)))
                == 1;
    }

    /**
     * Accusé de réception ({@code acknowledgeAlert}) : passe l'alerte de {@code OPEN} à {@code ACKNOWLEDGED} avec son
     * auteur, son rôle, son heure et son commentaire, seulement si elle est encore {@code OPEN}. Mise à jour
     * conditionnelle : de deux accusés simultanés, le second attend le verrou de ligne pris par le premier, puis
     * réévalue la condition sur la ligne validée et ne modifie rien. L'heure n'est jamais antérieure à la création
     * (contrainte {@code alerts_acknowledged_at_ck}).
     *
     * @param comment commentaire, {@code null} s'il n'y en a pas ; jamais journalisé
     * @return vrai si l'alerte a été accusée par cet appel
     */
    boolean acknowledge(UUID alertId, Instant acknowledgedAt, UUID acknowledgedById, String acknowledgedByRole,
            String comment) {
        return jdbc.update(
                        "UPDATE alerts SET status = 'ACKNOWLEDGED',"
                                + " acknowledged_at = GREATEST(CAST(:acknowledgedAt AS timestamptz), created_at),"
                                + " acknowledged_by_id = :acknowledgedById, acknowledged_by_role = :acknowledgedByRole,"
                                + " acknowledgement_comment = :comment"
                                + " WHERE id = :id AND status = 'OPEN'",
                        new MapSqlParameterSource()
                                .addValue("id", alertId)
                                .addValue("acknowledgedAt", utc(acknowledgedAt))
                                .addValue("acknowledgedById", acknowledgedById)
                                .addValue("acknowledgedByRole", acknowledgedByRole)
                                .addValue("comment", comment, java.sql.Types.VARCHAR))
                == 1;
    }

    /**
     * État d'une alerte {@code SAFETY} lu sous verrou pour l'escalade par SMS.
     *
     * @param status statut de l'alerte
     * @param escalatedBySmsAt heure d'envoi du SMS d'escalade, {@code null} s'il n'est pas parti
     */
    record EscalationState(AlertStatus status, Instant escalatedBySmsAt) {}

    /**
     * Verrouille la ligne de l'alerte {@code SAFETY} jusqu'à la fin de la transaction en cours et en lit l'état
     * ({@code FOR UPDATE SKIP LOCKED}) : une ligne déjà verrouillée par une autre transaction (autre instance du cœur,
     * accusé de réception en cours) n'est pas attendue, la méthode rend alors un résultat vide, comme pour une alerte
     * inconnue ou d'un autre type. Exige une transaction.
     */
    Optional<EscalationState> lockSafetyForEscalation(UUID alertId) {
        return jdbc
                .query(
                        "SELECT status, escalated_by_sms_at FROM alerts WHERE id = :id AND type = 'SAFETY'"
                                + " FOR UPDATE SKIP LOCKED",
                        new MapSqlParameterSource("id", alertId),
                        (rs, row) -> new EscalationState(
                                AlertStatus.valueOf(rs.getString("status")), instant(rs, "escalated_by_sms_at")))
                .stream()
                .findFirst();
    }

    /** Véhicule de l'alerte {@code SAFETY} ; vide si l'alerte est inconnue, d'un autre type ou sans véhicule. */
    Optional<UUID> findSafetyVehicleId(UUID alertId) {
        List<UUID> ids = jdbc.query(
                "SELECT vehicle_id FROM alerts WHERE id = :id AND type = 'SAFETY'",
                new MapSqlParameterSource("id", alertId),
                (rs, row) -> rs.getObject("vehicle_id", UUID.class));
        return ids.isEmpty() ? Optional.empty() : Optional.ofNullable(ids.get(0));
    }

    /**
     * Pose l'heure d'envoi du SMS d'escalade, une seule fois : sans effet si elle est déjà posée. L'heure n'est jamais
     * antérieure à la création (contrainte {@code alerts_escalated_by_sms_ck}).
     *
     * @return vrai si l'heure a été posée par cet appel
     */
    boolean markEscalatedBySms(UUID alertId, Instant at) {
        return jdbc.update(
                        "UPDATE alerts SET escalated_by_sms_at = GREATEST(CAST(:at AS timestamptz), created_at)"
                                + " WHERE id = :id AND type = 'SAFETY' AND escalated_by_sms_at IS NULL",
                        new MapSqlParameterSource().addValue("id", alertId).addValue("at", utc(at)))
                == 1;
    }

    /**
     * Alerte « tablette silencieuse » à créer.
     *
     * @param position dernière position du service en cours, {@code null} s'il n'en a encore aucune (jamais celle d'un
     *     service précédent, option B du 6 novembre 2026) ; {@code positionRecordedAt} suit
     * @param silentSince instant de référence du délai : dernière réception d'une position du service, ou ouverture du
     *     service
     */
    record NewTabletSilentAlert(
            UUID id,
            UUID vehicleId,
            UUID driverId,
            UUID shiftId,
            Instant shiftStartedAt,
            Instant silentSince,
            GeoPoint position,
            Instant positionRecordedAt,
            Instant createdAt) {

        NewTabletSilentAlert {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(vehicleId, "vehicleId");
            Objects.requireNonNull(driverId, "driverId");
            Objects.requireNonNull(shiftId, "shiftId");
            Objects.requireNonNull(shiftStartedAt, "shiftStartedAt");
            Objects.requireNonNull(silentSince, "silentSince");
            Objects.requireNonNull(createdAt, "createdAt");
            if ((position == null) != (positionRecordedAt == null)) {
                throw new IllegalArgumentException("Une position va avec son heure de mesure.");
            }
        }

        @Override
        public String toString() {
            return "NewTabletSilentAlert[id=" + id + ", vehicleId=" + vehicleId + ", shiftId=" + shiftId
                    + ", coordonnées masquées]";
        }
    }

    /**
     * Verrou consultatif de transaction ({@code pg_advisory_xact_lock}, bloquant) du véhicule pour l'alerte « tablette
     * silencieuse » : la détection et la fermeture au retour des positions d'un même véhicule passent l'une après
     * l'autre (voir {@link SilentTabletAlerts}). Attend si une autre transaction le tient ; libéré à la fin de la
     * transaction en cours, validation ou annulation, jamais avant. Exige donc une transaction : hors transaction, le
     * verrou serait rendu dès la fin de la requête.
     *
     * <p>Ne verrouille aucune ligne, ni de {@code alerts} ni de {@code vehicles} (module Flotte) : seul ce chemin le prend.
     */
    void lockTabletSilent(UUID vehicleId) {
        jdbc.query(
                LOCK_TABLET_SILENT,
                new MapSqlParameterSource()
                        .addValue("namespace", TABLET_SILENT_LOCK_NAMESPACE)
                        .addValue("vehicleKey", tabletSilentLockKey(vehicleId)),
                (ResultSetExtractor<Void>) resultSet -> null);
    }

    /**
     * Second entier du verrou : l'empreinte {@link UUID#hashCode()} de l'identifiant du véhicule, dont le calcul est fixé
     * par la documentation de Java (stable d'une version à l'autre). Deux véhicules de même empreinte partagent le verrou
     * : ils passent alors l'un après l'autre, sans autre effet.
     */
    static int tabletSilentLockKey(UUID vehicleId) {
        return Objects.requireNonNull(vehicleId, "vehicleId").hashCode();
    }

    /**
     * Crée l'alerte, sauf doublon (alerte non résolue du véhicule) ou position reçue entre-temps.
     *
     * @return vrai si l'alerte a été créée
     */
    boolean insertTabletSilent(NewTabletSilentAlert alert) {
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("id", alert.id())
                .addValue("vehicleId", alert.vehicleId())
                .addValue("driverId", alert.driverId())
                .addValue("shiftId", alert.shiftId())
                .addValue("lat", alert.position() == null ? null : alert.position().lat(), java.sql.Types.DOUBLE)
                .addValue("lng", alert.position() == null ? null : alert.position().lng(), java.sql.Types.DOUBLE)
                .addValue("positionRecordedAt", utc(alert.positionRecordedAt()))
                .addValue("createdAt", utc(alert.createdAt()))
                .addValue("shiftStartedAt", utc(alert.shiftStartedAt()))
                .addValue("silentSince", utc(alert.silentSince()));
        return jdbc.update(INSERT_TABLET_SILENT, params) == 1;
    }

    /**
     * Ferme ({@code RESOLVED}) l'alerte « tablette silencieuse » ouverte ou accusée du véhicule.
     *
     * @return identifiants des alertes fermées (au plus une)
     */
    List<UUID> resolveTabletSilent(UUID vehicleId, Instant resolvedAt) {
        return jdbc.queryForList(
                "UPDATE alerts SET status = 'RESOLVED',"
                        + " resolved_at = GREATEST(CAST(:resolvedAt AS timestamptz), created_at)"
                        + " WHERE vehicle_id = :vehicleId AND type = 'TABLET_SILENT'"
                        + " AND status IN ('OPEN', 'ACKNOWLEDGED') RETURNING id",
                new MapSqlParameterSource()
                        .addValue("vehicleId", vehicleId)
                        .addValue("resolvedAt", utc(resolvedAt)),
                UUID.class);
    }

    /** Véhicules, parmi ceux donnés, qui ont une alerte « tablette silencieuse » ouverte ou accusée. */
    Set<UUID> vehiclesWithUnresolvedTabletSilent(Collection<UUID> vehicleIds) {
        if (vehicleIds.isEmpty()) {
            return Set.of();
        }
        return new HashSet<>(jdbc.queryForList(
                "SELECT vehicle_id FROM alerts WHERE vehicle_id IN (:vehicleIds) AND type = 'TABLET_SILENT'"
                        + " AND status <> 'RESOLVED'",
                new MapSqlParameterSource("vehicleIds", Set.copyOf(vehicleIds)),
                UUID.class));
    }

    /**
     * Alerte « sortie de zone » ouverte (L1-TRK-03), à trois conditions, toutes sans effet quand elles échouent :
     * <ul>
     *   <li>une seule alerte ouverte (non accusée) par service : index unique partiel
     *       {@code alerts_out_of_zone_open_shift_uk} (V33), sur lequel {@code ON CONFLICT DO NOTHING} écarte l'insertion,
     *       y compris pour un lot renvoyé après une coupure ; après l'accusé de réception, une nouvelle sortie en ouvre
     *       une autre (décision du product owner titulaire du 19 novembre 2026) ;</li>
     *   <li>pas de seconde alerte pour la même heure de sortie du service (le {@code NOT EXISTS}, qui ne voit que des
     *       alertes validées) : une sortie déjà alertée puis accusée ne rouvre rien si on la revoit ;</li>
     *   <li>pas d'alerte pour une sortie mesurée avant le dernier accusé de réception d'une alerte du service : une
     *       nouvelle alerte n'est créée qu'à une nouvelle sortie après l'accusé (ADR 0063, section A), pas pour un point
     *       plus ancien de l'excursion déjà alertée arrivé en retard.</li>
     * </ul>
     * Un service clos suit la même règle qu'un service ouvert (choix B du titulaire du 19 novembre 2026).
     * Position et heure de mesure sont celles du point de sortie. Le verrou du véhicule ({@link #lockOutOfZone}), tenu
     * jusqu'à la validation de la transaction, fait passer deux lots du véhicule l'un après l'autre ; l'index garde la
     * contrainte en base même si ce verrou venait à manquer.
     */
    static final String INSERT_OUT_OF_ZONE = "INSERT INTO alerts (id, type, status, vehicle_id, driver_id, shift_id,"
            + " position, position_recorded_at, created_at)"
            + " SELECT CAST(:id AS uuid), 'OUT_OF_ZONE', 'OPEN', CAST(:vehicleId AS uuid), CAST(:driverId AS uuid),"
            + " CAST(:shiftId AS uuid), ST_SetSRID(ST_MakePoint(CAST(:lng AS double precision),"
            + " CAST(:lat AS double precision)), 4326)::geography, CAST(:positionRecordedAt AS timestamptz),"
            + " CAST(:createdAt AS timestamptz)"
            + " WHERE NOT EXISTS (SELECT 1 FROM alerts a WHERE a.type = 'OUT_OF_ZONE'"
            + " AND a.shift_id = CAST(:shiftId AS uuid)"
            + " AND a.position_recorded_at = CAST(:positionRecordedAt AS timestamptz))"
            + " AND NOT EXISTS (SELECT 1 FROM alerts k WHERE k.type = 'OUT_OF_ZONE'"
            + " AND k.shift_id = CAST(:shiftId AS uuid)"
            + " AND k.acknowledged_at > CAST(:positionRecordedAt AS timestamptz))"
            + " ON CONFLICT (shift_id) WHERE type = 'OUT_OF_ZONE' AND status = 'OPEN' DO NOTHING";

    /** Espace de noms du verrou « sortie de zone » par véhicule (voir {@link #TABLET_SILENT_LOCK_NAMESPACE}). */
    static final int OUT_OF_ZONE_LOCK_NAMESPACE = 0x4f4f5a4e;

    /**
     * Alerte « sortie de zone » à créer : toujours pendant un service (véhicule, chauffeur et service connus), à la
     * position et à l'heure de mesure du premier point hors zone.
     */
    record NewOutOfZoneAlert(
            UUID id,
            UUID vehicleId,
            UUID driverId,
            UUID shiftId,
            GeoPoint position,
            Instant positionRecordedAt,
            Instant createdAt) {

        NewOutOfZoneAlert {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(vehicleId, "vehicleId");
            Objects.requireNonNull(driverId, "driverId");
            Objects.requireNonNull(shiftId, "shiftId");
            Objects.requireNonNull(position, "position");
            Objects.requireNonNull(positionRecordedAt, "positionRecordedAt");
            Objects.requireNonNull(createdAt, "createdAt");
        }

        @Override
        public String toString() {
            return "NewOutOfZoneAlert[id=" + id + ", vehicleId=" + vehicleId + ", shiftId=" + shiftId
                    + ", coordonnées masquées]";
        }
    }

    /**
     * Verrou consultatif de transaction du véhicule pour l'alerte « sortie de zone » : deux lots d'un même véhicule
     * passent l'un après l'autre, le second voit les alertes validées du premier. Même principe que
     * {@link #lockTabletSilent}, autre espace de noms.
     */
    void lockOutOfZone(UUID vehicleId) {
        jdbc.query(
                LOCK_TABLET_SILENT,
                new MapSqlParameterSource()
                        .addValue("namespace", OUT_OF_ZONE_LOCK_NAMESPACE)
                        .addValue("vehicleKey", tabletSilentLockKey(vehicleId)),
                (ResultSetExtractor<Void>) resultSet -> null);
    }

    /**
     * Crée l'alerte « sortie de zone », sauf si le service en porte déjà une ouverte (non accusée) ou une pour cette
     * heure de sortie.
     *
     * @return vrai si l'alerte a été créée
     */
    boolean insertOutOfZone(NewOutOfZoneAlert alert) {
        return jdbc.update(
                        INSERT_OUT_OF_ZONE,
                        new MapSqlParameterSource()
                                .addValue("id", alert.id())
                                .addValue("vehicleId", alert.vehicleId())
                                .addValue("driverId", alert.driverId())
                                .addValue("shiftId", alert.shiftId())
                                .addValue("lat", alert.position().lat())
                                .addValue("lng", alert.position().lng())
                                .addValue("positionRecordedAt", utc(alert.positionRecordedAt()))
                                .addValue("createdAt", utc(alert.createdAt())))
                == 1;
    }

    /** Espace de noms du verrou « actions gardées » par téléphone (voir {@link #TABLET_SILENT_LOCK_NAMESPACE}). */
    static final int HELD_DRIVER_ACTIONS_LOCK_NAMESPACE = 0x48454c44;

    /**
     * Verrou consultatif de transaction du téléphone : ses signalements d'actions gardées et les accusés de réception
     * de leurs alertes passent l'un après l'autre.
     */
    void lockHeldDriverActions(UUID tabletId) {
        jdbc.query(
                LOCK_TABLET_SILENT,
                new MapSqlParameterSource()
                        .addValue("namespace", HELD_DRIVER_ACTIONS_LOCK_NAMESPACE)
                        .addValue("vehicleKey", tabletId.hashCode()),
                (ResultSetExtractor<Void>) resultSet -> null);
    }

    Optional<StoredAlert> find(UUID id) {
        return jdbc.query(
                        "SELECT " + COLUMNS + " FROM alerts WHERE id = :id",
                        new MapSqlParameterSource("id", id),
                        (rs, row) -> map(rs))
                .stream()
                .findFirst();
    }

    /**
     * Filtres de {@code listAlerts}.
     *
     * @param types types retenus, jamais vide (types demandés et visibles de l'appelant)
     * @param statuses statuts retenus ; vide, tous les statuts
     * @param vehicleId véhicule, {@code null} pour tous
     * @param after clé de la dernière alerte de la page précédente, {@code null} pour la première page
     */
    record Filter(Set<AlertType> types, Set<AlertStatus> statuses, UUID vehicleId, AlertCursor.Key after) {

        Filter {
            if (types.isEmpty()) {
                throw new IllegalArgumentException("Au moins un type d'alerte.");
            }
            types = Set.copyOf(types);
            statuses = Set.copyOf(statuses);
        }
    }

    /** Alertes filtrées, triées par heure de création décroissante puis par identifiant décroissant. */
    List<StoredAlert> page(Filter filter, int limit) {
        StringBuilder sql = new StringBuilder("SELECT " + COLUMNS + " FROM alerts WHERE type IN (:types)");
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("types", filter.types().stream().map(Enum::name).toList())
                .addValue("limit", limit);
        if (!filter.statuses().isEmpty()) {
            sql.append(" AND status IN (:statuses)");
            params.addValue("statuses", filter.statuses().stream().map(Enum::name).toList());
        }
        if (filter.vehicleId() != null) {
            sql.append(" AND vehicle_id = :vehicleId");
            params.addValue("vehicleId", filter.vehicleId());
        }
        if (filter.after() != null) {
            sql.append(" AND (created_at < :afterCreatedAt OR (created_at = :afterCreatedAt AND id < :afterId))");
            params.addValue("afterCreatedAt", utc(filter.after().createdAt()));
            params.addValue("afterId", filter.after().id());
        }
        sql.append(" ORDER BY created_at DESC, id DESC LIMIT :limit");
        return jdbc.query(sql.toString(), params, (rs, row) -> map(rs));
    }

    private static StoredAlert map(ResultSet rs) throws SQLException {
        double lat = rs.getDouble("lat");
        GeoPoint position = rs.wasNull() ? null : new GeoPoint(lat, rs.getDouble("lng"));
        return new StoredAlert(
                rs.getObject("id", UUID.class),
                AlertType.valueOf(rs.getString("type")),
                AlertStatus.valueOf(rs.getString("status")),
                rs.getObject("vehicle_id", UUID.class),
                rs.getObject("driver_id", UUID.class),
                rs.getObject("shift_id", UUID.class),
                rs.getObject("ride_id", UUID.class),
                position,
                instant(rs, "position_recorded_at"),
                instant(rs, "created_at"),
                instant(rs, "acknowledged_at"),
                rs.getObject("acknowledged_by_id", UUID.class),
                rs.getString("acknowledged_by_role"),
                rs.getString("acknowledgement_comment"),
                instant(rs, "resolved_at"),
                maintenanceDue(rs),
                safety(rs),
                heldDetail(rs),
                driverLicense(rs));
    }

    /** Permis d'une alerte {@code DRIVER_LICENSE_EXPIRING}, {@code null} pour les autres types. */
    private static DriverLicense driverLicense(ResultSet rs) throws SQLException {
        UUID documentId = rs.getObject("driver_document_id", UUID.class);
        return documentId == null
                ? null
                : new DriverLicense(documentId, rs.getObject("due_date", LocalDate.class));
    }

    /** Détail d'une alerte d'actions ou d'alerte de sécurité gardées, {@code null} pour une alerte sans téléphone. */
    private static HeldDetail heldDetail(ResultSet rs) throws SQLException {
        UUID tabletId = rs.getObject("tablet_id", UUID.class);
        if (tabletId == null) {
            return null;
        }
        return new HeldDetail(
                tabletId,
                HeldDriverActionCounts.fromJson(rs.getString("held_actions")),
                instant(rs, "held_since"),
                rs.getString("expired_actions") == null
                        ? null
                        : HeldDriverActionCounts.fromJson(rs.getString("expired_actions")),
                rs.getString("held_safety_outcome") == null
                        ? null
                        : HeldSafetyAlertOutcome.valueOf(rs.getString("held_safety_outcome")),
                rs.getObject("safety_alert_id", UUID.class));
    }

    /** Auteur et passager d'une alerte {@code SAFETY}, {@code null} pour une alerte sans auteur. */
    private static Safety safety(ResultSet rs) throws SQLException {
        UUID raisedById = rs.getObject("raised_by_id", UUID.class);
        if (raisedById == null) {
            return null;
        }
        return new Safety(
                raisedById,
                rs.getString("raised_by_role"),
                rs.getObject("passenger_id", UUID.class),
                instant(rs, "escalated_by_sms_at"));
    }

    /** Plan, échéance et cycle d'une alerte {@code MAINTENANCE_DUE}, {@code null} pour une alerte sans plan. */
    private static MaintenanceDue maintenanceDue(ResultSet rs) throws SQLException {
        UUID planId = rs.getObject("maintenance_plan_id", UUID.class);
        if (planId == null) {
            return null;
        }
        long km = rs.getLong("due_odometer_km");
        Long dueOdometerKm = rs.wasNull() ? null : km;
        return new MaintenanceDue(
                planId,
                dueOdometerKm,
                rs.getObject("due_date", LocalDate.class),
                rs.getObject("last_maintenance_record_id", UUID.class));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    static OffsetDateTime utc(Instant instant) {
        return instant == null ? null : instant.atOffset(ZoneOffset.UTC);
    }
}
