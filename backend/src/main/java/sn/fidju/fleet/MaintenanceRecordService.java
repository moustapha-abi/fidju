package sn.fidju.fleet;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.fidju.shared.BusinessZone;
import sn.fidju.shared.IdGenerator;

/**
 * Entretiens réalisés et historique d'entretien des véhicules (L1-FLT-02, partie 3) : opérations
 * {@code recordMaintenance} et {@code listMaintenanceRecords}.
 *
 * <p><b>Kilométrage.</b> Le kilométrage de l'entretien devient un relevé de kilométrage d'origine {@code MAINTENANCE}
 * (V25), à la date de réalisation : même règle que {@code recordOdometerReading}, il ne peut pas être inférieur au
 * dernier relevé valide du véhicule ({@code 422 ODOMETER_INVALID}, {@link OdometerLedger}). Accepté, il est porté par
 * l'entretien ({@code maintenance_records.odometer_km}) et {@code Vehicle.odometerKm} est recalculé (dernier relevé
 * valide). Une correction du relevé ({@code correctOdometerReading}) met à jour l'entretien
 * ({@link OdometerReadingService}).
 *
 * <p><b>Plan.</b> Un entretien rattaché à un plan exige un plan actif, non terminé et du même véhicule
 * ({@code 409 MAINTENANCE_PLAN_NOT_APPLICABLE}) ; le plan retient l'entretien ({@code lastMaintenanceRecordId}) et
 * reçoit son échéance suivante, ou passe {@code COMPLETED} ({@link MaintenancePlanEntity#recordMaintenance}). Le statut
 * du véhicule ne change pas : le gestionnaire le repasse {@code ACTIVE} par {@code updateVehicle}.
 *
 * <p><b>Verrous.</b> Véhicule, puis plan, verrouillés jusqu'à la fin de la transaction : l'ouverture et la fermeture
 * d'un service, les saisies et les corrections de relevés verrouillent d'abord la même ligne de véhicule, et deux
 * entretiens du même plan s'attendent. Les relevés d'un véhicule s'écrivent donc l'un après l'autre.
 *
 * <p><b>Alerte {@code MAINTENANCE_DUE}</b> : le plan de l'entretien et les plans actifs du véhicule (nouveau
 * kilométrage) sont réévalués à la validation de la transaction ({@link MaintenanceDueReevaluation}, événement
 * {@link MaintenanceDueChanged}) ; le module {@code tracking} ferme l'alerte de l'échéance réalisée ({@code RESOLVED})
 * et en ouvre une autre si l'échéance suivante est déjà dans son préavis.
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
    private final OdometerLedger ledger;
    private final IdGenerator ids;
    private final Clock clock;
    private final BusinessZone businessZone;
    private final MaintenanceDueReevaluation maintenanceDue;

    MaintenanceRecordService(
            MaintenanceRecordRepository records,
            MaintenanceRecordQueries queries,
            MaintenancePlanRepository plans,
            VehicleRepository vehicles,
            OdometerLedger ledger,
            IdGenerator ids,
            Clock clock,
            BusinessZone businessZone,
            MaintenanceDueReevaluation maintenanceDue) {
        this.records = records;
        this.queries = queries;
        this.plans = plans;
        this.vehicles = vehicles;
        this.ledger = ledger;
        this.ids = ids;
        this.clock = clock;
        this.businessZone = businessZone;
        this.maintenanceDue = maintenanceDue;
    }

    /**
     * Enregistre un entretien réalisé, auteur : le compte de la requête en cours.
     *
     * <p>Refus, dans cet ordre : auteur sans {@code sub} UUID ou sans rôle {@code FLEET_MANAGER} ni {@code ADMIN},
     * {@code 403} (avant toute lecture de la base) ; champ absent ou invalide, {@code 400 VALIDATION_ERROR} ; véhicule
     * ou plan inconnu, {@code 404 RESOURCE_NOT_FOUND} ; plan inactif, terminé ou d'un autre véhicule,
     * {@code 409 MAINTENANCE_PLAN_NOT_APPLICABLE} ; date de réalisation antérieure à la création du véhicule,
     * {@code 422 ODOMETER_RECORDED_BEFORE_VEHICLE_CREATION} ; kilométrage inférieur au dernier relevé valide, {@code 422
     * ODOMETER_INVALID}. Un refus n'écrit rien.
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
        OdometerLedger.requireNotBeforeCreation(vehicle, record.performedAt());
        OdometerLedger.requireNotBelowLastValid(vehicle, record.odometerKm());
        // Les effets sur le plan sont calculés avant toute écriture : une échéance suivante hors bornes refuse
        // l'entretien en 400 sans rien écrire.
        boolean completed = plan != null && plan.recordMaintenance(
                record.getId(), record.odometerKm(), businessDay(record.performedAt()), now);

        records.saveAndFlush(record);
        ledger.append(vehicle, OdometerReadingEntity.maintenance(ids.newId(), record, author));
        log.info("Entretien {} enregistré pour le véhicule {} (plan {}) par le compte {}.", record.getId(),
                record.vehicleId(), record.maintenancePlanId() == null ? "aucun" : record.maintenancePlanId(),
                author.userId());
        if (plan != null) {
            plans.saveAndFlush(plan);
            maintenanceDue.planChanged(plan.getId());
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
