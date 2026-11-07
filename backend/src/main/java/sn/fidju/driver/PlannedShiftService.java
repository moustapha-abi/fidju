package sn.fidju.driver;

import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.fidju.account.DirectoryUser;
import sn.fidju.account.UserDirectory;
import sn.fidju.driver.PlannedShiftEntity.Snapshot;
import sn.fidju.driver.PlannedShiftJournal.Action;
import sn.fidju.driver.PlannedShiftJournal.Author;
import sn.fidju.driver.PlannedShiftViews.Names;
import sn.fidju.driver.PlannedShiftViews.PlannedShift;
import sn.fidju.driver.PlannedShiftViews.PlannedShiftPage;
import sn.fidju.driver.ShiftViews.VehicleSummary;
import sn.fidju.fleet.FleetService;
import sn.fidju.fleet.Vehicle;
import sn.fidju.shared.IdGenerator;

/**
 * Planning des services (L1-DRV-04, partie 1) : créer, consulter, lister, modifier et annuler un créneau ; planning du
 * chauffeur connecté.
 *
 * <p>Les écritures rejoignent la transaction de {@link ShiftIdempotency} quand la requête porte une clé
 * {@code Idempotency-Key}, et en ouvrent une sinon. Elles font tous leurs contrôles avant d'écrire ; un refus
 * ({@link DriverException}) ne marque pas la transaction comme à annuler, pour être mémorisé avec la clé.
 *
 * <p>Seul un créneau à venir se crée, se modifie ou s'annule (ADR 0038, points 1 et 2), par rapport à l'heure du cœur
 * ({@link Clock}) au moment du traitement.
 *
 * <p>Création ({@code createPlannedShift}), dans cet ordre : début qui n'est pas postérieur à l'heure du cœur
 * ({@code 422 PLANNED_SHIFT_START_IN_PAST}) ; chauffeur lu dans l'annuaire du module {@code account}
 * ({@link UserDirectory}) : pas un compte chauffeur, {@code 404 RESOURCE_NOT_FOUND}, compte désactivé,
 * {@code 409 DRIVER_NOT_AVAILABLE} ; véhicule verrouillé par le module Flotte (inconnu :
 * {@code 404 RESOURCE_NOT_FOUND}) ; véhicule {@code RETIRED} ({@code 409 VEHICLE_NOT_AVAILABLE}) ; verrous du chauffeur
 * et du véhicule ({@link PlannedShiftLocks}) ; chevauchement avec un créneau actif du chauffeur, puis du véhicule
 * ({@code 409 PLANNED_SHIFT_CONFLICT}).
 *
 * <p>Modification ({@code updatePlannedShift}) : créneau verrouillé (inconnu : {@code 404}) ; annulé, rattaché à un
 * service ou dont le début est atteint ({@code 409 PLANNED_SHIFT_NOT_EDITABLE}, contrôlé aussi avant le corps de la
 * requête, voir {@link #requireUpcoming(UUID)}) ; nouveau début qui n'est pas postérieur à l'heure du cœur
 * ({@code 422 PLANNED_SHIFT_START_IN_PAST}) ; période résultante ({@code 400 VALIDATION_ERROR}) ; nouveau chauffeur,
 * contrôlé comme à la création ({@code 404} ou {@code 409 DRIVER_NOT_AVAILABLE}), le chauffeur inchangé ne l'étant
 * pas ; véhicule résultant
 * verrouillé (inconnu : {@code 404}), refusé s'il change pour un véhicule {@code RETIRED} ; puis verrous et
 * chevauchements comme à la création, le créneau lui-même exclu. Une modification qui ne change rien n'écrit rien.
 *
 * <p>Annulation ({@code cancelPlannedShift}) : créneau verrouillé (inconnu : {@code 404}) ; déjà annulé (deuxième
 * annulation), rattaché à un service ou dont le début est atteint ({@code 409 PLANNED_SHIFT_NOT_EDITABLE}).
 *
 * <p>Créneau actif (pour les chevauchements) : {@code PLANNED} (y compris passé, exposé {@code MISSED}) ou
 * {@code STARTED}. Les périodes sont des intervalles {@code [début, fin[} : deux créneaux qui se suivent ne se
 * chevauchent pas.
 *
 * <p>Journal : chaque écriture ajoute une ligne à {@link PlannedShiftJournal} (qui, quand, avant, après) dans la même
 * transaction, sans le texte de la note (ADR 0038, point 3). Journal applicatif : identifiants du créneau, de l'auteur,
 * du chauffeur et du véhicule ; jamais la note, un nom ni un numéro.
 *
 * <p>Noms : les vues du back-office (écritures, {@code getPlannedShift}, {@code listPlannedShifts}) portent
 * {@code driverName} et {@code createdBy.displayName} (prénom et nom), lus par {@link UserDirectory#findAllById} en une
 * requête par réponse, page comprise ; {@code driverName} seulement pour un compte au rôle {@code DRIVER},
 * {@code createdBy.displayName} seulement pour un compte du personnel (revue de conformité C6). La vue de la tablette ({@code listMyPlannedShifts}) les laisse à {@code null}.
 * Ni numéro de téléphone ni matricule ne sont exposés.
 */
@Service
class PlannedShiftService {

    private static final Logger log = LoggerFactory.getLogger(PlannedShiftService.class);

    /** Statuts enregistrés d'un créneau actif, pris en compte dans la recherche des chevauchements. */
    static final Set<PlannedShiftStatus> ACTIVE = EnumSet.of(PlannedShiftStatus.PLANNED, PlannedShiftStatus.STARTED);

    private final PlannedShiftRepository plannedShifts;
    private final PlannedShiftLocks locks;
    private final PlannedShiftJournal journal;
    private final FleetService fleet;
    private final UserDirectory directory;
    private final IdGenerator ids;
    private final Clock clock;
    private final EntityManager entityManager;

    PlannedShiftService(
            PlannedShiftRepository plannedShifts,
            PlannedShiftLocks locks,
            PlannedShiftJournal journal,
            FleetService fleet,
            UserDirectory directory,
            IdGenerator ids,
            Clock clock,
            EntityManager entityManager) {
        this.plannedShifts = plannedShifts;
        this.locks = locks;
        this.journal = journal;
        this.fleet = fleet;
        this.directory = directory;
        this.ids = ids;
        this.clock = clock;
        this.entityManager = entityManager;
    }

    /** Créneau à créer (corps {@code PlannedShiftCreate} contrôlé : champs présents, fin après le début). */
    record NewPlannedShift(UUID driverId, UUID vehicleId, Instant startsAt, Instant endsAt, String note) {

        NewPlannedShift {
            Objects.requireNonNull(driverId, "driverId");
            Objects.requireNonNull(vehicleId, "vehicleId");
            Objects.requireNonNull(startsAt, "startsAt");
            Objects.requireNonNull(endsAt, "endsAt");
        }
    }

    /**
     * Modification partielle (corps {@code PlannedShiftUpdate}) : un champ {@code null} est inchangé ; la note n'est
     * modifiée que si {@code noteSent}, et {@code null} l'efface alors.
     */
    record PlannedShiftChanges(
            UUID driverId, UUID vehicleId, Instant startsAt, Instant endsAt, boolean noteSent, String note) {}

    /** Filtres de {@code listPlannedShifts} ; chacun est facultatif. */
    record PlannedShiftFilter(UUID driverId, UUID vehicleId, PlannedShiftStatus status, Instant from, Instant to) {}

    /** {@code createPlannedShift}. */
    @Transactional(noRollbackFor = DriverException.class)
    public PlannedShift create(NewPlannedShift request, Author author) {
        Instant now = now();
        PlannedShiftRules.requireStartInFuture(request.startsAt(), now);
        requirePlannableDriver(request.driverId());
        Vehicle vehicle = fleet.lockVehicle(request.vehicleId()).orElseThrow(PlannedShiftService::vehicleNotFound);
        PlannedShiftRules.requireNotRetired(vehicle);
        locks.lock(request.driverId(), request.vehicleId());
        UUID plannedShiftId = ids.newId();
        requireNoOverlap(
                plannedShiftId, request.driverId(), request.vehicleId(), request.startsAt(), request.endsAt());

        PlannedShiftEntity plannedShift = PlannedShiftEntity.create(
                plannedShiftId,
                request.driverId(),
                request.vehicleId(),
                request.startsAt(),
                request.endsAt(),
                request.note(),
                author.userId(),
                author.role(),
                now);
        plannedShifts.saveAndFlush(plannedShift);
        journal.record(plannedShiftId, Action.CREATED, author, now, null, plannedShift.snapshot());
        log.info(
                "Créneau {} planifié par le compte {} pour le chauffeur {} sur le véhicule {}.",
                plannedShiftId,
                author.userId(),
                request.driverId(),
                request.vehicleId());
        return view(plannedShift, VehicleSummary.of(vehicle), now);
    }

    /** {@code updatePlannedShift} : seuls les champs présents sont modifiés. */
    @Transactional(noRollbackFor = DriverException.class)
    public PlannedShift update(UUID plannedShiftId, PlannedShiftChanges changes, Author author) {
        PlannedShiftEntity plannedShift =
                plannedShifts.findByIdForUpdate(plannedShiftId).orElseThrow(PlannedShiftService::notFound);
        Instant now = now();
        PlannedShiftRules.requireUpcoming(plannedShift.storedStatus(), plannedShift.startsAt(), now);
        if (changes.startsAt() != null) {
            PlannedShiftRules.requireStartInFuture(changes.startsAt(), now);
        }

        UUID driverId = changes.driverId() != null ? changes.driverId() : plannedShift.driverId();
        UUID vehicleId = changes.vehicleId() != null ? changes.vehicleId() : plannedShift.vehicleId();
        Instant startsAt = changes.startsAt() != null ? changes.startsAt() : plannedShift.startsAt();
        Instant endsAt = changes.endsAt() != null ? changes.endsAt() : plannedShift.endsAt();
        String note = changes.noteSent() ? changes.note() : plannedShift.note();
        PlannedShiftRules.requirePeriod(startsAt, endsAt, changes.endsAt() != null ? "endsAt" : "startsAt");

        // Comme pour le véhicule : seul un nouveau chauffeur est contrôlé. Le contrat ne dit rien d'un créneau dont le
        // chauffeur, inchangé, a été désactivé depuis (question ouverte de l'issue #149) : la modification reste admise.
        if (!driverId.equals(plannedShift.driverId())) {
            requirePlannableDriver(driverId);
        }
        boolean vehicleChanged = !vehicleId.equals(plannedShift.vehicleId());
        Vehicle vehicle = fleet.lockVehicle(vehicleId).orElseThrow(PlannedShiftService::vehicleNotFound);
        if (vehicleChanged) {
            PlannedShiftRules.requireNotRetired(vehicle);
        }

        Snapshot before = plannedShift.snapshot();
        boolean unchanged = driverId.equals(before.driverId())
                && !vehicleChanged
                && startsAt.equals(before.startsAt())
                && endsAt.equals(before.endsAt())
                && Objects.equals(note, before.note());
        if (unchanged) {
            return view(plannedShift, VehicleSummary.of(vehicle), now);
        }

        locks.lock(driverId, vehicleId);
        requireNoOverlap(plannedShiftId, driverId, vehicleId, startsAt, endsAt);
        plannedShift.reschedule(driverId, vehicleId, startsAt, endsAt, note);
        plannedShifts.saveAndFlush(plannedShift);
        journal.record(plannedShiftId, Action.UPDATED, author, now, before, plannedShift.snapshot());
        log.info(
                "Créneau {} modifié par le compte {} : chauffeur {}, véhicule {}.",
                plannedShiftId,
                author.userId(),
                driverId,
                vehicleId);
        return view(plannedShift, VehicleSummary.of(vehicle), now);
    }

    /**
     * Contrôle de {@code updatePlannedShift} fait avant le corps de la requête : appelé quand le corps est refusé, il
     * fait passer {@code 409 PLANNED_SHIFT_NOT_EDITABLE} avant {@code 400 VALIDATION_ERROR}. Un créneau inconnu ne
     * change rien : le refus du corps reste rendu. Lecture sans verrou ni écriture.
     */
    @Transactional(readOnly = true)
    public void requireUpcoming(UUID plannedShiftId) {
        Instant now = now();
        plannedShifts.findById(plannedShiftId).ifPresent(plannedShift -> PlannedShiftRules.requireUpcoming(
                plannedShift.storedStatus(), plannedShift.startsAt(), now));
    }

    /** {@code cancelPlannedShift} : le créneau passe {@code CANCELLED}. */
    @Transactional(noRollbackFor = DriverException.class)
    public PlannedShift cancel(UUID plannedShiftId, Author author) {
        PlannedShiftEntity plannedShift =
                plannedShifts.findByIdForUpdate(plannedShiftId).orElseThrow(PlannedShiftService::notFound);
        Instant now = now();
        PlannedShiftRules.requireUpcoming(plannedShift.storedStatus(), plannedShift.startsAt(), now);

        Snapshot before = plannedShift.snapshot();
        plannedShift.cancel();
        plannedShifts.saveAndFlush(plannedShift);
        journal.record(plannedShiftId, Action.CANCELLED, author, now, before, plannedShift.snapshot());
        log.info("Créneau {} annulé par le compte {}.", plannedShiftId, author.userId());
        return view(plannedShift, vehicleSummary(plannedShift.vehicleId()), now);
    }

    /** {@code getPlannedShift}. */
    @Transactional(readOnly = true)
    public PlannedShift get(UUID plannedShiftId) {
        PlannedShiftEntity plannedShift =
                plannedShifts.findById(plannedShiftId).orElseThrow(PlannedShiftService::notFound);
        return view(plannedShift, vehicleSummary(plannedShift.vehicleId()), now());
    }

    /**
     * {@code listPlannedShifts} : début croissant, puis identifiant croissant, pagination par clé. {@code from} et
     * {@code to} bornent la période des créneaux : un créneau est retenu s'il recoupe {@code [from, to[}, c'est-à-dire
     * s'il finit après {@code from} et commence avant {@code to}.
     *
     * @throws DriverException {@code VALIDATION_ERROR} sur {@code cursor} ou {@code limit} invalide
     */
    @Transactional(readOnly = true)
    public PlannedShiftPage list(PlannedShiftFilter filter, String cursor, Integer limit) {
        Instant now = now();
        Query query = new Query();
        if (filter.driverId() != null) {
            query.and("p.driverId = :driverId", "driverId", filter.driverId());
        }
        if (filter.vehicleId() != null) {
            query.and("p.vehicleId = :vehicleId", "vehicleId", filter.vehicleId());
        }
        if (filter.status() == PlannedShiftStatus.PLANNED) {
            query.and("p.status = :status and p.endsAt > :now", "status", PlannedShiftStatus.PLANNED);
            query.parameters.put("now", now);
        } else if (filter.status() == PlannedShiftStatus.MISSED) {
            query.and("p.status = :status and p.endsAt <= :now", "status", PlannedShiftStatus.PLANNED);
            query.parameters.put("now", now);
        } else if (filter.status() != null) {
            query.and("p.status = :status", "status", filter.status());
        }
        return page(query, filter.from(), filter.to(), cursor, limit, now, true);
    }

    /**
     * {@code listMyPlannedShifts} : créneaux du chauffeur, sans les créneaux annulés, début croissant. Sans
     * {@code from}, la liste commence à l'heure courante : un créneau en cours y figure encore.
     */
    @Transactional(readOnly = true)
    public PlannedShiftPage listForDriver(UUID driverId, Instant from, Instant to, String cursor, Integer limit) {
        Instant now = now();
        Query query = new Query();
        query.and("p.driverId = :driverId", "driverId", driverId);
        query.and("p.status <> :cancelled", "cancelled", PlannedShiftStatus.CANCELLED);
        // Sans noms : le contrat ne précise pas la vue de la tablette, et la tâche ne remplit que les vues du back-office
        // (question ouverte de l'issue #149).
        return page(query, from != null ? from : now, to, cursor, limit, now, false);
    }

    private PlannedShiftPage page(
            Query query, Instant from, Instant to, String cursor, Integer limit, Instant now, boolean withNames) {
        int size = ShiftRules.pageLimit(limit);
        PlannedShiftCursor.Key after = PlannedShiftCursor.read(cursor);
        if (from != null) {
            query.and("p.endsAt > :from", "from", from);
        }
        if (to != null) {
            query.and("p.startsAt < :to", "to", to);
        }
        if (after != null) {
            query.and("(p.startsAt > :afterStartsAt or (p.startsAt = :afterStartsAt and p.id > :afterId))",
                    "afterStartsAt", after.startsAt());
            query.parameters.put("afterId", after.id());
        }
        String jpql = "select p from PlannedShiftEntity p where " + String.join(" and ", query.conditions)
                + " order by p.startsAt asc, p.id asc";
        TypedQuery<PlannedShiftEntity> typed = entityManager.createQuery(jpql, PlannedShiftEntity.class);
        query.parameters.forEach(typed::setParameter);
        List<PlannedShiftEntity> found = typed.setMaxResults(size + 1).getResultList();

        boolean more = found.size() > size;
        List<PlannedShiftEntity> items = more ? found.subList(0, size) : found;
        Map<UUID, VehicleSummary> vehicles = new HashMap<>();
        Names names = withNames ? displayNames(items) : Names.NONE;
        List<PlannedShift> views = items.stream()
                .map(plannedShift -> PlannedShift.of(
                        plannedShift,
                        vehicles.computeIfAbsent(plannedShift.vehicleId(), this::vehicleSummary),
                        names,
                        now))
                .toList();
        String next = null;
        if (more) {
            PlannedShiftEntity last = items.get(size - 1);
            next = PlannedShiftCursor.of(last.startsAt(), last.getId());
        }
        return new PlannedShiftPage(views, next);
    }

    /** Conditions et paramètres d'une liste ; toutes les valeurs passent en paramètres liés. */
    private static final class Query {

        private final List<String> conditions = new ArrayList<>(List.of("1 = 1"));
        private final Map<String, Object> parameters = new HashMap<>();

        void and(String condition, String parameter, Object value) {
            conditions.add(condition);
            parameters.put(parameter, value);
        }
    }

    private void requireNoOverlap(UUID plannedShiftId, UUID driverId, UUID vehicleId, Instant startsAt, Instant endsAt) {
        if (plannedShifts.countDriverOverlaps(driverId, plannedShiftId, ACTIVE, startsAt, endsAt) > 0) {
            throw PlannedShiftRules.driverConflict();
        }
        if (plannedShifts.countVehicleOverlaps(vehicleId, plannedShiftId, ACTIVE, startsAt, endsAt) > 0) {
            throw PlannedShiftRules.vehicleConflict();
        }
    }

    /**
     * Chauffeur à planifier : lu dans l'annuaire seulement s'il s'agit d'un compte chauffeur, si bien que le nom d'un
     * autre compte n'est jamais lu ; sinon {@code 404}, désactivé {@code 409} ({@link
     * PlannedShiftRules#requirePlannableDriver}).
     */
    private void requirePlannableDriver(UUID driverId) {
        DirectoryUser driver =
                directory.isDriverAccount(driverId) ? directory.findById(driverId).orElse(null) : null;
        PlannedShiftRules.requirePlannableDriver(driver);
    }

    /** Vue d'un créneau du back-office, avec les noms du chauffeur et de l'auteur. */
    private PlannedShift view(PlannedShiftEntity plannedShift, VehicleSummary vehicle, Instant now) {
        return PlannedShift.of(plannedShift, vehicle, displayNames(List.of(plannedShift)), now);
    }

    /**
     * Noms affichés des chauffeurs et des auteurs de ces créneaux, lus dans l'annuaire en une seule requête. Un compte
     * absent de l'annuaire n'a pas de nom ({@code null} dans la vue).
     */
    private Names displayNames(List<PlannedShiftEntity> items) {
        Set<UUID> driverIds = new HashSet<>();
        Set<UUID> authorIds = new HashSet<>();
        for (PlannedShiftEntity plannedShift : items) {
            driverIds.add(plannedShift.driverId());
            authorIds.add(plannedShift.createdById());
        }
        if (items.isEmpty()) {
            return Names.NONE;
        }
        Set<UUID> userIds = new HashSet<>(driverIds);
        userIds.addAll(authorIds);
        Map<UUID, String> drivers = new HashMap<>();
        Map<UUID, String> authors = new HashMap<>();
        for (DirectoryUser user : directory.findAllById(userIds)) {
            // Nom retenu seulement pour l'usage qui convient au compte (revue de conformité C6).
            String driverName = PlannedShiftRules.driverName(user);
            if (driverIds.contains(user.id()) && driverName != null) {
                drivers.put(user.id(), driverName);
            }
            String authorName = PlannedShiftRules.authorName(user);
            if (authorIds.contains(user.id()) && authorName != null) {
                authors.put(user.id(), authorName);
            }
        }
        return new Names(drivers, authors);
    }

    private VehicleSummary vehicleSummary(UUID vehicleId) {
        // Le véhicule existe toujours : clé étrangère planned_shifts_vehicle_fk, et la flotte ne supprime aucun véhicule.
        return VehicleSummary.of(fleet.getVehicle(vehicleId));
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MILLIS);
    }

    private static DriverException notFound() {
        return new DriverException(DriverErrorCode.RESOURCE_NOT_FOUND, "Créneau inconnu.");
    }

    private static DriverException vehicleNotFound() {
        return new DriverException(DriverErrorCode.RESOURCE_NOT_FOUND, "Véhicule inconnu.");
    }
}
