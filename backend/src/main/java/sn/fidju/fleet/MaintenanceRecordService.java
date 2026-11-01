package sn.fidju.fleet;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.OptionalLong;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.fidju.shared.BusinessZone;
import sn.fidju.shared.IdGenerator;

/**
 * Entretiens réalisés et historique d'entretien des véhicules (L1-FLT-02, partie 3) : opérations
 * {@code recordMaintenance} et {@code listMaintenanceRecords}.
 *
 * <p><b>Kilométrage.</b> Les relevés de kilométrage ({@code odometer_readings}, {@code recordOdometerReading},
 * {@code correctOdometerReading}) n'existent pas encore. Le « dernier relevé valide » du contrat se lit donc dans les
 * données existantes : le plus grand du dernier kilométrage connu du véhicule ({@code vehicles.odometer_km}) et du
 * dernier relevé de service (SPI {@link VehicleShiftOdometer}, module {@code driver}), soit la même règle que
 * l'ouverture d'un service ({@code ShiftRules.lastKnownOdometerKm}). Un kilométrage inférieur est refusé par
 * {@code 422 ODOMETER_INVALID}. Accepté, il devient le dernier kilométrage connu du véhicule
 * ({@code vehicles.odometer_km}, que le module {@code driver} relit à la prise de service suivante) et reste porté par
 * l'entretien ({@code maintenance_records.odometer_km}), d'où la partie « relevés » de L1-FLT-02 tirera le relevé
 * d'origine {@code MAINTENANCE}.
 *
 * <p><b>Plan.</b> Un entretien rattaché à un plan exige un plan actif, non terminé et du même véhicule
 * ({@code 409 MAINTENANCE_PLAN_NOT_APPLICABLE}) ; le plan retient l'entretien ({@code lastMaintenanceRecordId}) et
 * reçoit son échéance suivante, ou passe {@code COMPLETED} ({@link MaintenancePlanEntity#recordMaintenance}). Le statut
 * du véhicule ne change pas : le gestionnaire le repasse {@code ACTIVE} par {@code updateVehicle}.
 *
 * <p><b>Verrous.</b> Véhicule, puis plan, puis dernier service du véhicule (SPI {@link VehicleShiftOdometer}),
 * verrouillés jusqu'à la fin de la transaction : l'ouverture d'un service verrouille la même ligne de véhicule, deux
 * entretiens du même plan s'attendent, et la fermeture d'un service verrouille la même ligne de service. Une fermeture
 * en cours est donc attendue, et son kilométrage de fin relu avant le contrôle ; une fermeture qui arrive après attend
 * l'écriture de l'entretien. Aucun chemin ne prend un service puis un véhicule ou un plan : pas d'interblocage.
 *
 * <p><b>Pas encore</b> : alerte {@code MAINTENANCE_DUE} fermée ({@code RESOLVED}) et événement
 * {@code MaintenanceDueChanged} (module des alertes à venir) ; relevé de kilométrage d'origine {@code MAINTENANCE}.
 *
 * <p><b>Journaux</b> : identifiants de l'entretien, du véhicule et du plan, {@code sub} de l'auteur ; jamais la
 * description.
 */
@Service
@Transactional
public class MaintenanceRecordService {

    private static final Logger log = LoggerFactory.getLogger(MaintenanceRecordService.class);

    private final MaintenanceRecordRepository records;
    private final MaintenanceRecordQueries queries;
    private final MaintenancePlanRepository plans;
    private final VehicleRepository vehicles;
    private final ObjectProvider<VehicleShiftOdometer> shiftOdometers;
    private final IdGenerator ids;
    private final Clock clock;
    private final BusinessZone businessZone;

    MaintenanceRecordService(
            MaintenanceRecordRepository records,
            MaintenanceRecordQueries queries,
            MaintenancePlanRepository plans,
            VehicleRepository vehicles,
            ObjectProvider<VehicleShiftOdometer> shiftOdometers,
            IdGenerator ids,
            Clock clock,
            BusinessZone businessZone) {
        this.records = records;
        this.queries = queries;
        this.plans = plans;
        this.vehicles = vehicles;
        this.shiftOdometers = shiftOdometers;
        this.ids = ids;
        this.clock = clock;
        this.businessZone = businessZone;
    }

    /**
     * Enregistre un entretien réalisé, auteur : le compte de la requête en cours.
     *
     * <p>Refus, dans cet ordre : auteur sans {@code sub} UUID ou sans rôle {@code FLEET_MANAGER} ni {@code ADMIN},
     * {@code 403} (avant toute lecture de la base) ; champ absent ou invalide, {@code 400 VALIDATION_ERROR} ; véhicule
     * ou plan inconnu, {@code 404 RESOURCE_NOT_FOUND} ; plan inactif, terminé ou d'un autre véhicule,
     * {@code 409 MAINTENANCE_PLAN_NOT_APPLICABLE} ; kilométrage inférieur au dernier kilométrage connu,
     * {@code 422 ODOMETER_INVALID}. Un refus n'écrit rien.
     */
    public MaintenanceRecord recordMaintenance(NewMaintenanceRecord request) {
        FleetActor.Author author = FleetActor.requiredAuthor();
        Instant now = now();
        MaintenanceRecordEntity record = MaintenanceRecordEntity.create(ids.newId(), request, author, now);

        VehicleEntity vehicle = vehicles.findByIdForUpdate(record.vehicleId())
                .orElseThrow(() -> notFound("Véhicule inconnu."));
        MaintenancePlanEntity plan = null;
        if (record.maintenancePlanId() != null) {
            plan = plans.findByIdForUpdate(record.maintenancePlanId())
                    .orElseThrow(() -> notFound("Plan d'entretien inconnu."));
            requireApplicable(plan, vehicle.getId());
        }
        // Après les verrous du véhicule et du plan : le dernier service du véhicule est lu verrouillé (voir « Verrous »).
        long lastKnownKm = lastKnownOdometerKm(vehicle);
        if (record.odometerKm() < lastKnownKm) {
            throw new FleetException(
                    FleetErrorCode.ODOMETER_INVALID,
                    "Le kilométrage saisi est inférieur au dernier kilométrage connu du véhicule.");
        }
        // Les effets sur le plan sont calculés avant toute écriture : une échéance suivante hors bornes refuse
        // l'entretien en 400 sans rien écrire.
        boolean completed = plan != null && plan.recordMaintenance(
                record.getId(), record.odometerKm(), businessDay(record.performedAt()), now);

        records.saveAndFlush(record);
        vehicle.recordOdometer(record.odometerKm());
        vehicles.saveAndFlush(vehicle);
        log.info("Entretien {} enregistré pour le véhicule {} (plan {}) par le compte {}.", record.getId(),
                record.vehicleId(), record.maintenancePlanId() == null ? "aucun" : record.maintenancePlanId(),
                author.userId());
        if (plan != null) {
            plans.saveAndFlush(plan);
            if (completed) {
                log.info("Plan d'entretien {} du véhicule {} terminé par l'entretien {}.", plan.getId(),
                        plan.vehicleId(), record.getId());
            } else {
                log.info("Plan d'entretien {} du véhicule {} : échéance suivante recalculée après l'entretien {}.",
                        plan.getId(), plan.vehicleId(), record.getId());
            }
        }
        return record.toView();
    }

    /**
     * Page d'entretiens réalisés (opération {@code listMaintenanceRecords}), par date de réalisation décroissante, puis
     * identifiant décroissant. Un véhicule ou un plan inconnu donne une page vide.
     *
     * @param from date de réalisation, borne basse incluse, ou {@code null}
     * @param to date de réalisation, borne haute exclue, ou {@code null}
     * @param cursor {@code nextCursor} de la page précédente ; {@code null} ou vide pour la première page
     * @param limit taille de la page, de 1 à 100 ; {@code null} : 20
     * @throws FleetException {@code VALIDATION_ERROR} sur {@code cursor} ou {@code limit} invalide
     */
    @Transactional(readOnly = true)
    public FleetPage<MaintenanceRecord> listMaintenanceRecords(
            UUID vehicleId, UUID maintenancePlanId, Instant from, Instant to, String cursor, Integer limit) {
        int size = FleetRules.pageLimit(limit);
        FleetCursor.RecordKey after = FleetCursor.readMaintenanceRecord(cursor);
        MaintenanceRecordQueries.Filter filter = new MaintenanceRecordQueries.Filter(
                vehicleId, maintenancePlanId, truncated(from), truncated(to));
        List<MaintenanceRecordEntity> found = queries.page(filter, after, size + 1);
        if (found.size() <= size) {
            return new FleetPage<>(found.stream().map(MaintenanceRecordEntity::toView).toList(), null);
        }
        List<MaintenanceRecordEntity> items = found.subList(0, size);
        MaintenanceRecordEntity last = items.get(size - 1);
        return new FleetPage<>(
                items.stream().map(MaintenanceRecordEntity::toView).toList(),
                FleetCursor.maintenanceRecord(last.performedAt(), last.getId()));
    }

    // ---------------------------------------------------------------- outils

    /** Plan actif, non terminé et du véhicule de l'entretien ; sinon {@code 409 MAINTENANCE_PLAN_NOT_APPLICABLE}. */
    private static void requireApplicable(MaintenancePlanEntity plan, UUID vehicleId) {
        String detail = null;
        if (!plan.vehicleId().equals(vehicleId)) {
            detail = "Le plan d'entretien concerne un autre véhicule.";
        } else if (!plan.active()) {
            detail = "Le plan d'entretien est désactivé.";
        } else if (plan.completed()) {
            detail = "Le plan d'entretien est déjà terminé.";
        }
        if (detail != null) {
            throw new FleetException(FleetErrorCode.MAINTENANCE_PLAN_NOT_APPLICABLE, detail);
        }
    }

    /**
     * Dernier kilométrage connu du véhicule, faute de relevés de kilométrage (voir la documentation de la classe) : le
     * plus grand de {@code vehicles.odometer_km} et du dernier relevé de service.
     */
    private long lastKnownOdometerKm(VehicleEntity vehicle) {
        long known = vehicle.odometerKm();
        for (VehicleShiftOdometer source : shiftOdometers.orderedStream().toList()) {
            OptionalLong shiftKm = source.lastShiftOdometerKm(vehicle.getId());
            if (shiftKm.isPresent()) {
                known = Math.max(known, shiftKm.getAsLong());
            }
        }
        return known;
    }

    /** Jour de l'instant dans le fuseau métier ({@code Africa/Dakar}, ADR 0015). */
    private LocalDate businessDay(Instant instant) {
        return LocalDate.ofInstant(instant, businessZone.zoneId());
    }

    private static Instant truncated(Instant value) {
        return value == null ? null : value.truncatedTo(ChronoUnit.MILLIS);
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MILLIS);
    }

    private static FleetException notFound(String detail) {
        return new FleetException(FleetErrorCode.RESOURCE_NOT_FOUND, detail);
    }
}
