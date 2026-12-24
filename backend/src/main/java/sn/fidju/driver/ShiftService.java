package sn.fidju.driver;

import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import sn.fidju.driver.ShiftViews.Shift;
import sn.fidju.driver.ShiftViews.ShiftPage;
import sn.fidju.driver.ShiftViews.ShiftSummary;
import sn.fidju.driver.ShiftViews.VehicleSummary;
import sn.fidju.driver.ShiftWavePayments.PendingWaveRide;
import sn.fidju.fleet.FleetService;
import sn.fidju.fleet.OdometerReadingService;
import sn.fidju.fleet.OdometerReadingSource;
import sn.fidju.fleet.Vehicle;
import sn.fidju.shared.CallingTablet;
import sn.fidju.shared.IdGenerator;
import sn.fidju.shared.WaveQrPaymentSetting;

/**
 * Services des chauffeurs (L1-DRV-01, partie 1) : ouverture, service ouvert, fermeture et liste.
 *
 * <p>L'ouverture et la fermeture exigent une transaction en cours, celle de {@link ShiftIdempotency}, qui mémorise la
 * réponse avec la clé {@code Idempotency-Key}. Elles font tous leurs contrôles avant d'écrire, et un refus
 * ({@link DriverException}) ne marque pas la transaction comme à annuler : le refus est mémorisé dans la même
 * transaction.
 *
 * <p>Ouverture ({@code openShift}), sur le véhicule de la tablette appelante, dans cet ordre : tablette associée à
 * aucun véhicule ({@code 409 TABLET_NOT_ASSOCIATED}) ; véhicule verrouillé par le module Flotte (inconnu :
 * {@code 404 RESOURCE_NOT_FOUND}), puis association relue sous ce verrou (tablette dissociée entre-temps :
 * {@code 409 TABLET_NOT_ASSOCIATED}) ; service déjà ouvert du chauffeur ({@code SHIFT_ALREADY_OPEN}) ; service ouvert sur
 * le véhicule ({@code VEHICLE_IN_SHIFT}) ; véhicule non {@code ACTIVE} ({@code VEHICLE_NOT_AVAILABLE}) ; kilométrage
 * inférieur au dernier relevé valide du véhicule ({@code ODOMETER_INVALID}).
 *
 * <p>Fermeture ({@code closeShift}) : service inconnu, d'un autre chauffeur ou d'un autre véhicule que celui de la
 * tablette appelante ({@code 404 RESOURCE_NOT_FOUND}, règle « Tablette appelante ») ;
 * service déjà fermé ({@code NO_OPEN_SHIFT}) ; kilométrage de fin inférieur au dernier relevé valide du véhicule
 * ({@code ODOMETER_INVALID} : le début du service, ou un relevé plus récent saisi ou corrigé au back-office) ;
 * course du chauffeur {@code ACCEPTEE}, {@code SUR_PLACE} ou {@code EN_COURSE} ({@code 409 RIDE_IN_PROGRESS}, lue par
 * la SPI {@link DriverRideActivity}, sous le verrou du service : la création d'une course hélée et l'attribution
 * manuelle prennent le même verrou, une course créée en même temps est donc attendue puis vue) ;
 * paiement Wave en attente d'une course du service ({@code 409 WAVE_PAYMENT_PENDING}, ADR 0061, décision 6, issue #583 :
 * {@link ShiftWavePayments}), contrôlé après les autres, juste avant la première écriture, et qui désigne toutes les
 * courses en attente. Ordre des refus fixé par le contrat depuis 3.22.1 : service inconnu, service déjà fermé,
 * kilométrage, course en cours, paiement Wave en attente. Chaque refus est mémorisé avec la clé d'idempotence ; rien
 * n'est écrit sur refus. Le service fermé, sa remise de caisse est créée dans la même transaction (L1-DRV-02, ADR 0012).
 *
 * <p>Fermeture par le gestionnaire ({@code closeShiftByManager}, ADR 0021, contrat 3.27.0) : le même chemin que
 * {@code closeShift}, sans la condition de la tablette appelante ; le service peut être celui de n'importe quel
 * chauffeur. Mêmes refus dans le même ordre, mêmes effets, avec le gestionnaire pour auteur du relevé de fin et du
 * journal de la fermeture ({@link ShiftEntity#closeByManager}).
 *
 * <p>Kilométrage (L1-FLT-02) : les relevés de prise et de fin de service sont enregistrés dans le module Flotte
 * ({@link OdometerReadingService#recordShiftReading}), dans la même transaction, et deviennent le kilométrage du
 * véhicule ; le « dernier relevé valide » est lu là-bas, sous le verrou du véhicule. L'ouverture et la fermeture
 * verrouillent le véhicule avant le service : même ordre que la correction d'un relevé ({@link ShiftOdometerCorrector}).
 *
 * <p>Journaux : identifiants du service, du chauffeur ({@code sub} du compte) et du véhicule ; jamais un nom, un
 * matricule ni un numéro.
 */
@Service
class ShiftService {

    private static final Logger log = LoggerFactory.getLogger(ShiftService.class);

    private final ShiftRepository shifts;
    private final ShiftInsertion insertion;
    private final FleetService fleet;
    private final OdometerReadingService odometer;
    private final IdGenerator ids;
    private final Clock clock;
    private final ApplicationEventPublisher events;
    private final EntityManager entityManager;
    private final CashHandoverService cashHandovers;
    private final ShiftSummaries summaries;
    private final ShiftWavePayments waveRides;
    private final ObjectProvider<DriverRideActivity> rideActivities;
    private final ShiftCurrentRides currentRides;
    private final WaveQrPaymentSetting waveQrSetting;

    ShiftService(
            ShiftRepository shifts,
            ShiftInsertion insertion,
            FleetService fleet,
            OdometerReadingService odometer,
            IdGenerator ids,
            Clock clock,
            ApplicationEventPublisher events,
            EntityManager entityManager,
            CashHandoverService cashHandovers,
            ShiftSummaries summaries,
            ShiftWavePayments waveRides,
            ObjectProvider<DriverRideActivity> rideActivities,
            ShiftCurrentRides currentRides,
            WaveQrPaymentSetting waveQrSetting) {
        this.shifts = shifts;
        this.insertion = insertion;
        this.fleet = fleet;
        this.odometer = odometer;
        this.ids = ids;
        this.clock = clock;
        this.events = events;
        this.entityManager = entityManager;
        this.cashHandovers = cashHandovers;
        this.summaries = summaries;
        this.waveRides = waveRides;
        this.rideActivities = rideActivities;
        this.currentRides = currentRides;
        this.waveQrSetting = waveQrSetting;
    }

    /** Ouverture du service du chauffeur sur le véhicule ; publie {@link ShiftOpened}. */
    @Transactional(propagation = Propagation.MANDATORY, noRollbackFor = DriverException.class)
    public Shift open(UUID driverId, CallingTablet tablet, long startOdometerKm, Instant occurredAt) {
        if (!tablet.isAssociated()) {
            throw tabletNotAssociated();
        }
        UUID vehicleId = tablet.vehicleId();
        Vehicle vehicle = fleet.lockVehicle(vehicleId)
                .orElseThrow(() -> new DriverException(DriverErrorCode.RESOURCE_NOT_FOUND, "Véhicule inconnu."));
        // L'association se change sous le même verrou du véhicule (FleetService.assignTablet) : relue ici, elle ne
        // bouge plus jusqu'à la fin de la transaction.
        if (!tablet.tabletId().equals(vehicle.tabletId())) {
            throw tabletNotAssociated();
        }
        if (shifts.existsByDriverIdAndStatus(driverId, ShiftStatus.OPEN)) {
            throw alreadyOpen();
        }
        if (shifts.existsByVehicleIdAndStatus(vehicleId, ShiftStatus.OPEN)) {
            throw vehicleInShift();
        }
        ShiftRules.requireAvailable(vehicle);
        ShiftRules.requireNotBelowLastReading(startOdometerKm, lastValidOdometerKm(vehicleId));

        UUID shiftId = ids.newId();
        Instant startedAt = now();
        boolean inserted = insertion.insertIfNoOpenShift(
                shiftId, driverId, vehicleId, startedAt, startOdometerKm, ShiftRules.truncated(occurredAt));
        if (!inserted) {
            // Ouverture concurrente validée entre les contrôles et l'insertion (autre clé d'idempotence).
            throw shifts.existsByDriverIdAndStatus(driverId, ShiftStatus.OPEN) ? alreadyOpen() : vehicleInShift();
        }
        ShiftEntity shift = shifts.findById(shiftId).orElseThrow();
        odometer.recordShiftReading(
                vehicleId, shiftId, OdometerReadingSource.SHIFT_START, startOdometerKm, driverId, startedAt);
        log.info("Service {} ouvert par le chauffeur {} sur le véhicule {}.", shiftId, driverId, vehicleId);
        events.publishEvent(new ShiftOpened(shiftId, driverId, vehicleId, null, false, startedAt));
        return Shift.of(shift, VehicleSummary.of(vehicle), currentRides.of(shift))
                .withWaveQrPaymentEnabled(waveQrSetting.isEnabled());
    }

    /**
     * Fermeture du service du chauffeur ; crée sa remise de caisse dans la même transaction, sous le verrou du service
     * (ADR 0012, {@link CashHandoverService#createAtClose}). Le récapitulatif ({@link ShiftSummaries#summaryOf}) donne
     * l'identifiant de la remise, les espèces à remettre (son montant attendu), les compteurs de courses et les paiements
     * mobiles du service, lus dans la même transaction.
     */
    @Transactional(propagation = Propagation.MANDATORY, noRollbackFor = DriverException.class)
    public ShiftSummary close(
            UUID driverId, CallingTablet tablet, UUID shiftId, long endOdometerKm, Instant occurredAt) {
        return closeShift(shiftId, endOdometerKm, Closure.byDriver(driverId, tablet, occurredAt));
    }

    /**
     * Fermeture d'un service oublié par le gestionnaire de flotte ({@code closeShiftByManager}, ADR 0021, contrat
     * 3.27.0) : le chemin de {@link #close}, sans la condition de la tablette appelante (le service est celui de
     * n'importe quel chauffeur). Mêmes effets, mêmes refus dans le même ordre, mêmes verrous ; l'heure de fin est celle
     * de la réception par le serveur, et le relevé de fin a le gestionnaire pour auteur.
     *
     * <p>S'exécute dans la transaction de {@link ShiftIdempotency} quand l'appel porte une clé d'idempotence, dans la sienne
     * sinon (la clé est facultative) ; un refus ne l'annule pas, rien n'ayant été écrit.
     *
     * @param managerId gestionnaire appelant ({@code sub} du jeton)
     */
    @Transactional(noRollbackFor = DriverException.class)
    public ShiftSummary closeByManager(UUID managerId, UUID shiftId, long endOdometerKm) {
        return closeShift(shiftId, endOdometerKm, Closure.byManager(managerId));
    }

    private ShiftSummary closeShift(UUID shiftId, long endOdometerKm, Closure closure) {
        // Véhicule verrouillé avant le service (ordre de la correction d'un relevé) : le véhicule d'un service ne
        // change pas, il se lit sans verrou.
        UUID vehicleId = shifts.findVehicleIdById(shiftId).orElseThrow(ShiftService::shiftNotFound);
        if (fleet.lockVehicle(vehicleId).isEmpty()) {
            throw shiftNotFound();
        }
        ShiftEntity shift = shifts.findByIdForUpdate(shiftId)
                .filter(closure::mayClose)
                .orElseThrow(ShiftService::shiftNotFound);
        if (!shift.isOpen()) {
            throw new DriverException(DriverErrorCode.NO_OPEN_SHIFT, "Ce service est déjà fermé.");
        }
        ShiftRules.requireNotBelowLastReading(endOdometerKm, lastValidOdometerKm(vehicleId));
        // Le dernier relevé valide peut être inférieur au début du service : un relevé daté dans le futur reste le
        // dernier dans l'ordre de l'historique. La fin est donc aussi contrôlée contre le début du service.
        ShiftRules.requireNotBelowShiftStart(endOdometerKm, shift.startOdometerKm());

        // Course en cours (contrat : ACCEPTEE, SUR_PLACE, EN_COURSE), lue sous le verrou du service déjà pris : avant le
        // refus Wave, et avant toute écriture. Le chauffeur est celui du service, quel que soit l'auteur de la fermeture.
        UUID driverId = shift.driverId();
        if (rideActivities.orderedStream().anyMatch(activity -> activity.hasActiveRide(driverId))) {
            log.info("Fermeture du service {} refusée (RIDE_IN_PROGRESS) : chauffeur {}.", shiftId, driverId);
            throw new DriverException(
                    DriverErrorCode.RIDE_IN_PROGRESS,
                    closure.role() == ShiftClosedBy.FLEET_MANAGER
                            ? "Fermeture refusée : une course du chauffeur est en cours."
                            : "Fermeture refusée : une course est en cours. Terminez-la avant de fermer le service.");
        }

        Instant receivedAt = now();
        // Paiement Wave en attente (ADR 0061, décision 6) : contrôlé sur l'état des paiements à cet instant, avant toute
        // écriture ; le refus est mémorisé avec la clé d'idempotence, liste comprise, et rejoué à l'identique.
        List<PendingWaveRide> pendingWave = waveRides.pendingRidesOf(shiftId, receivedAt);
        if (!pendingWave.isEmpty()) {
            log.info(
                    "Fermeture du service {} refusée (WAVE_PAYMENT_PENDING) : courses {}.",
                    shiftId,
                    pendingWave.stream().map(PendingWaveRide::rideId).toList());
            throw DriverException.wavePaymentPending(pendingWave);
        }
        closure.apply(shift, receivedAt, endOdometerKm);
        shifts.saveAndFlush(shift);
        if (closure.role() == ShiftClosedBy.FLEET_MANAGER) {
            odometer.recordShiftEndByManager(vehicleId, shiftId, endOdometerKm, closure.authorId(), shift.endedAt());
        } else {
            odometer.recordShiftReading(
                    vehicleId, shiftId, OdometerReadingSource.SHIFT_END, endOdometerKm, driverId, shift.endedAt());
        }
        CashHandoverEntity handover = cashHandovers.createAtClose(shift, receivedAt);
        if (closure.role() == ShiftClosedBy.FLEET_MANAGER) {
            // Journal de la fermeture forcée (ADR 0021) : auteur (sub), rôle, heure et service ; ni nom, ni matricule,
            // ni numéro, ni position.
            log.info(
                    "Service {} fermé par le compte {} (rôle {}) à {}.",
                    shiftId,
                    closure.authorId(),
                    closure.role(),
                    shift.endedAt());
        } else {
            log.info("Service {} fermé par le chauffeur {} sur le véhicule {}.", shiftId, driverId, shift.vehicleId());
        }
        return summaries.summaryOf(shift, handover);
    }

    /**
     * Auteur d'une fermeture : le chauffeur sur sa tablette ({@code closeShift}, service du chauffeur et du véhicule de
     * la tablette appelante, heure de l'action sur l'appareil) ou le gestionnaire ({@code closeShiftByManager}, tout
     * service, aucune heure d'appareil).
     */
    private record Closure(
            ShiftClosedBy role, UUID authorId, CallingTablet tablet, Instant occurredAt) {

        static Closure byDriver(UUID driverId, CallingTablet tablet, Instant occurredAt) {
            return new Closure(ShiftClosedBy.DRIVER, driverId, tablet, ShiftRules.truncated(occurredAt));
        }

        static Closure byManager(UUID managerId) {
            return new Closure(ShiftClosedBy.FLEET_MANAGER, managerId, null, null);
        }

        /** Le service est-il dans le périmètre de l'auteur ? Hors périmètre : même refus qu'un service inconnu. */
        boolean mayClose(ShiftEntity shift) {
            return role == ShiftClosedBy.FLEET_MANAGER
                    || (shift.belongsTo(authorId) && tablet.isOn(shift.vehicleId()));
        }

        void apply(ShiftEntity shift, Instant receivedAt, long endOdometerKm) {
            if (role == ShiftClosedBy.FLEET_MANAGER) {
                shift.closeByManager(receivedAt, endOdometerKm, authorId);
            } else {
                shift.close(receivedAt, endOdometerKm, occurredAt);
            }
        }
    }

    /**
     * Service ouvert du chauffeur sur le véhicule de la tablette appelante ({@code getCurrentShift}, règle « Tablette
     * appelante ») : un service ouvert sur un autre véhicule n'est pas rendu (même réponse que sans service).
     */
    @Transactional(readOnly = true)
    public Optional<Shift> current(UUID driverId, CallingTablet tablet) {
        return shifts.findByDriverIdAndStatus(driverId, ShiftStatus.OPEN)
                .filter(shift -> tablet.isOn(shift.vehicleId()))
                .map(shift -> Shift.of(shift, vehicleSummary(shift.vehicleId()), currentRides.of(shift))
                        .withWaveQrPaymentEnabled(waveQrSetting.isEnabled()));
    }

    /** Vrai si un service est ouvert sur le véhicule (SPI {@code VehicleShiftGuard} du module Flotte). */
    @Transactional(readOnly = true)
    public boolean hasOpenShift(UUID vehicleId) {
        return shifts.existsByVehicleIdAndStatus(vehicleId, ShiftStatus.OPEN);
    }

    /** Filtres de {@code listShifts} ; chacun est facultatif. {@code from} inclus, {@code to} exclu (heure d'ouverture). */
    record ShiftFilter(ShiftStatus status, UUID driverId, UUID vehicleId, Instant from, Instant to) {}

    /**
     * Page de services, du plus récemment ouvert au plus ancien (heure d'ouverture décroissante, puis identifiant
     * décroissant), pagination par clé.
     *
     * @throws DriverException {@code VALIDATION_ERROR} sur {@code cursor} ou {@code limit} invalide
     */
    @Transactional(readOnly = true)
    public ShiftPage list(ShiftFilter filter, String cursor, Integer limit) {
        int size = ShiftRules.pageLimit(limit);
        ShiftCursor.Key before = ShiftCursor.read(cursor);

        StringBuilder jpql = new StringBuilder("select s from ShiftEntity s where 1 = 1");
        Map<String, Object> parameters = new HashMap<>();
        if (filter.status() != null) {
            jpql.append(" and s.status = :status");
            parameters.put("status", filter.status());
        }
        if (filter.driverId() != null) {
            jpql.append(" and s.driverId = :driverId");
            parameters.put("driverId", filter.driverId());
        }
        if (filter.vehicleId() != null) {
            jpql.append(" and s.vehicleId = :vehicleId");
            parameters.put("vehicleId", filter.vehicleId());
        }
        if (filter.from() != null) {
            jpql.append(" and s.startedAt >= :from");
            parameters.put("from", filter.from());
        }
        if (filter.to() != null) {
            jpql.append(" and s.startedAt < :to");
            parameters.put("to", filter.to());
        }
        if (before != null) {
            jpql.append(" and (s.startedAt < :beforeStartedAt or (s.startedAt = :beforeStartedAt and s.id < :beforeId))");
            parameters.put("beforeStartedAt", before.startedAt());
            parameters.put("beforeId", before.id());
        }
        jpql.append(" order by s.startedAt desc, s.id desc");

        TypedQuery<ShiftEntity> query = entityManager.createQuery(jpql.toString(), ShiftEntity.class);
        parameters.forEach(query::setParameter);
        List<ShiftEntity> found = query.setMaxResults(size + 1).getResultList();

        boolean more = found.size() > size;
        List<ShiftEntity> items = more ? found.subList(0, size) : found;
        Map<UUID, VehicleSummary> vehicles = new HashMap<>();
        Map<UUID, UUID> rideByShift = currentRides.ofShifts(items);
        List<Shift> views = items.stream()
                .map(shift -> Shift.of(
                        shift,
                        vehicles.computeIfAbsent(shift.vehicleId(), this::vehicleSummary),
                        rideByShift.get(shift.getId())))
                .toList();
        String next = null;
        if (more) {
            ShiftEntity last = items.get(size - 1);
            next = ShiftCursor.of(last.startedAt(), last.getId());
        }
        return new ShiftPage(views, next);
    }

    /** Dernier relevé valide du véhicule, déjà verrouillé par cette transaction. */
    private long lastValidOdometerKm(UUID vehicleId) {
        return odometer.lastValidOdometerKm(vehicleId)
                .orElseThrow(() -> new DriverException(DriverErrorCode.RESOURCE_NOT_FOUND, "Véhicule inconnu."));
    }

    private VehicleSummary vehicleSummary(UUID vehicleId) {
        // Le véhicule existe toujours : clé étrangère shifts_vehicle_fk, et la flotte ne supprime aucun véhicule.
        return VehicleSummary.of(fleet.getVehicle(vehicleId));
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MILLIS);
    }

    private static DriverException alreadyOpen() {
        return new DriverException(DriverErrorCode.SHIFT_ALREADY_OPEN, "Vous avez déjà un service ouvert.");
    }

    private static DriverException vehicleInShift() {
        return new DriverException(DriverErrorCode.VEHICLE_IN_SHIFT, "Un service est déjà ouvert sur ce véhicule.");
    }

    private static DriverException tabletNotAssociated() {
        return new DriverException(
                DriverErrorCode.TABLET_NOT_ASSOCIATED, "Cette tablette n'est associée à aucun véhicule.");
    }

    private static DriverException shiftNotFound() {
        return new DriverException(DriverErrorCode.RESOURCE_NOT_FOUND, "Service inconnu.");
    }
}
