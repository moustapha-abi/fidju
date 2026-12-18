package sn.fidju.fleet;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import sn.fidju.shared.BusinessZone;
import sn.fidju.shared.IdGenerator;

/**
 * Relevés de kilométrage des véhicules (L1-FLT-02, partie 5a) : opérations {@code listOdometerReadings},
 * {@code recordOdometerReading} et {@code correctOdometerReading} du contrat, et relevés de prise et de fin de service
 * pour le module {@code driver} ({@code OdometerReadings}, {@code docs/conception/evenements-modules.md}, section 3.2).
 *
 * <p><b>Dernier relevé valide</b> : voir {@link OdometerLedger}. Un relevé de service, une saisie du gestionnaire ou un
 * entretien réalisé dont le kilométrage lui est inférieur est refusé ({@code 422 ODOMETER_INVALID}) ; un relevé égal
 * est accepté. Un relevé erroné, notamment trop élevé, ne se rattrape que par une correction.
 *
 * <p>Un relevé ou un entretien daté avant la création du véhicule (son relevé initial) est refusé ({@code 422 ODOMETER_RECORDED_BEFORE_VEHICLE_CREATION}) ; une
 * correction garde l'heure du relevé visé, elle ne peut donc pas produire un relevé antérieur à la création.
 *
 * <p><b>Correction</b> ({@link #correctOdometerReading}) : seul moyen d'abaisser le kilométrage d'un véhicule. Le
 * relevé visé (valide, de toute origine) passe {@code INVALIDATED} avec le motif, l'auteur et l'heure ; un relevé de
 * remplacement ({@code CORRECTION}) est créé à la même heure de relevé et à la même place dans l'historique (clé d'ordre
 * héritée, V25), rattaché au même service ou entretien. La nouvelle valeur doit rester entre le relevé valide qui précède
 * et celui qui suit le relevé visé, bornes comprises ; pour un relevé de service, la fin du service ne peut pas non plus
 * passer sous son début (un relevé daté dans le futur peut s'intercaler entre les deux).
 * Effets : {@code Vehicle.odometerKm} = dernier relevé valide ; relevé de service corrigé reporté sur le service (SPI
 * {@link ShiftOdometerCorrections}, module {@code driver}) ; relevé d'entretien corrigé reporté sur l'entretien
 * ({@code MaintenanceRecord.odometerKm}) et sur l'échéance suivante du plan périodique dont il est le dernier entretien.
 * Le relevé invalidé (ancienne valeur) et le remplacement (nouvelle valeur) restent dans l'historique : c'est le
 * journal de la correction (auteur, heure, relevé visé, ancienne et nouvelle valeur, motif).
 *
 * <p><b>Verrous</b> : le véhicule ({@code SELECT ... FOR UPDATE}) avant toute lecture des relevés, jusqu'à la fin de la
 * transaction ; puis, pour une correction, les plans concernés ou le service (verrouillé par le module {@code driver}).
 * L'ouverture et la fermeture d'un service, l'enregistrement d'un entretien et les saisies prennent d'abord le même
 * verrou du véhicule : les relevés d'un véhicule s'écrivent l'un après l'autre, sans interblocage.
 *
 * <p><b>Alerte {@code MAINTENANCE_DUE}</b> : tout relevé écrit, correction comprise, fait réévaluer les plans actifs du
 * véhicule à la validation de la transaction ({@link OdometerLedger}, {@link MaintenanceDueReevaluation}).
 *
 * <p><b>Journaux</b> : identifiants du relevé, du véhicule et du remplacement, valeurs du kilométrage, {@code sub} de
 * l'auteur ; jamais la note ni le motif.
 */
@Service
@Transactional
public class OdometerReadingService {

    private static final Logger log = LoggerFactory.getLogger(OdometerReadingService.class);

    private final OdometerReadingRepository readings;
    private final OdometerReadingQueries queries;
    private final OdometerLedger ledger;
    private final VehicleRepository vehicles;
    private final MaintenanceRecordRepository maintenanceRecords;
    private final MaintenancePlanRepository plans;
    private final ObjectProvider<ShiftOdometerCorrections> shiftCorrections;
    private final IdGenerator ids;
    private final Clock clock;
    private final BusinessZone businessZone;

    OdometerReadingService(
            OdometerReadingRepository readings,
            OdometerReadingQueries queries,
            OdometerLedger ledger,
            VehicleRepository vehicles,
            MaintenanceRecordRepository maintenanceRecords,
            MaintenancePlanRepository plans,
            ObjectProvider<ShiftOdometerCorrections> shiftCorrections,
            IdGenerator ids,
            Clock clock,
            BusinessZone businessZone) {
        this.readings = readings;
        this.queries = queries;
        this.ledger = ledger;
        this.vehicles = vehicles;
        this.maintenanceRecords = maintenanceRecords;
        this.plans = plans;
        this.shiftCorrections = shiftCorrections;
        this.ids = ids;
        this.clock = clock;
        this.businessZone = businessZone;
    }

    // ---------------------------------------------------------------- lecture

    /**
     * Kilométrage du dernier relevé valide du véhicule ({@link OdometerLedger}) ; vide si le véhicule n'a aucun relevé
     * {@code VALID} (jamais relevé, ou relevés tous invalidés). Lecture seule : ni verrou du véhicule, ni écriture. Le
     * kilométrage de départ saisi à la création du véhicule n'est pas un relevé.
     */
    @Transactional(readOnly = true)
    public Optional<Long> lastValidReadingKm(UUID vehicleId) {
        return readings.findLatestValid(vehicleId, PageRequest.of(0, 1)).stream()
                .findFirst()
                .map(OdometerReadingEntity::odometerKm);
    }

    // ---------------------------------------------------------------- back-office

    /**
     * Page de relevés du véhicule ({@code listOdometerReadings}), invalidés compris, par heure de relevé décroissante,
     * puis clé d'ordre décroissante (un remplacement à la place du relevé qu'il corrige), puis identifiant
     * décroissant.
     *
     * @param from heure du relevé, borne basse incluse, ou {@code null}
     * @param to heure du relevé, borne haute exclue, ou {@code null}
     * @param cursor {@code nextCursor} de la page précédente ; {@code null} ou vide pour la première page
     * @param limit taille de la page, de 1 à 100 ; {@code null} : 20
     * @throws FleetException {@code VALIDATION_ERROR} sur {@code cursor} ou {@code limit} invalide ;
     *     {@code RESOURCE_NOT_FOUND} si le véhicule est inconnu
     */
    @Transactional(readOnly = true)
    public FleetPage<OdometerReading> listOdometerReadings(
            UUID vehicleId, Instant from, Instant to, String cursor, Integer limit) {
        int size = FleetRules.pageLimit(limit);
        FleetCursor.OdometerKey after = FleetCursor.readOdometerReading(cursor);
        if (!vehicles.existsById(vehicleId)) {
            throw notFound("Véhicule inconnu.");
        }
        List<OdometerReadingEntity> found = queries.page(vehicleId, truncated(from), truncated(to), after, size + 1);
        if (found.size() <= size) {
            return new FleetPage<>(found.stream().map(OdometerReadingEntity::toView).toList(), null);
        }
        List<OdometerReadingEntity> items = found.subList(0, size);
        OdometerReadingEntity last = items.get(size - 1);
        return new FleetPage<>(
                items.stream().map(OdometerReadingEntity::toView).toList(),
                FleetCursor.odometerReading(last.recordedAt(), last.orderKey(), last.getId()));
    }

    /**
     * Relevé manuel du gestionnaire ({@code recordOdometerReading}), auteur : le compte de la requête en cours.
     *
     * <p>Refus, dans cet ordre : auteur sans {@code sub} UUID ou sans rôle {@code FLEET_MANAGER} ni {@code ADMIN},
     * {@code 403} ; champ absent ou invalide, {@code 400 VALIDATION_ERROR} ; véhicule inconnu,
     * {@code 404 RESOURCE_NOT_FOUND} ; heure du relevé antérieure à la création du véhicule, ou kilométrage inférieur
     * au dernier relevé valide, {@code 422 ODOMETER_INVALID}. Un refus n'écrit rien.
     */
    public OdometerReading recordOdometerReading(UUID vehicleId, NewOdometerReading request) {
        FleetActor.Author author = FleetActor.requiredAuthor();
        Instant now = now();
        long odometerKm = FleetRules.requiredOdometerKm(request.odometerKm());
        String note = FleetRules.odometerNote(request.note());
        Instant recordedAt = FleetRules.recordedAt(request.recordedAt(), now);

        VehicleEntity vehicle = vehicles.findByIdForUpdate(vehicleId).orElseThrow(() -> notFound("Véhicule inconnu."));
        OdometerLedger.requireNotBeforeCreation(vehicle, recordedAt);
        OdometerLedger.requireNotBelowLastValid(vehicle, odometerKm);
        OdometerReadingEntity reading = ledger.append(
                vehicle, OdometerReadingEntity.manual(ids.newId(), vehicleId, odometerKm, note, author, recordedAt, now));
        log.info("Relevé de kilométrage {} ({} km) saisi pour le véhicule {} par le compte {} ; kilométrage du véhicule :"
                + " {} km.", reading.getId(), odometerKm, vehicleId, author.userId(), vehicle.odometerKm());
        return reading.toView();
    }

    /**
     * Correction d'un relevé erroné ({@code correctOdometerReading}), auteur : le gestionnaire de flotte de la requête
     * en cours (règles : voir la description de la classe).
     *
     * <p>Refus, dans cet ordre : auteur sans {@code sub} UUID ou sans rôle {@code FLEET_MANAGER}, {@code 403} ; champ
     * absent ou invalide, {@code 400 VALIDATION_ERROR} ; véhicule inconnu, relevé inconnu ou d'un autre véhicule,
     * {@code 404 RESOURCE_NOT_FOUND} ; relevé déjà invalidé, {@code 409 ODOMETER_READING_ALREADY_INVALIDATED} ; valeur
     * hors de l'intervalle des relevés valides voisins, ou fin d'un service sous son début (relevé de prise ou de fin
     * de service), {@code 422 ODOMETER_INVALID}. Un refus n'écrit rien.
     */
    public OdometerReadingCorrection correctOdometerReading(
            UUID vehicleId, UUID readingId, Long newOdometerKm, String newReason) {
        FleetActor.Author author = FleetActor.requiredFleetManager();
        Instant now = now();
        long odometerKm = FleetRules.requiredOdometerKm(newOdometerKm);
        String reason = FleetRules.correctionReason(newReason);

        VehicleEntity vehicle = vehicles.findByIdForUpdate(vehicleId).orElseThrow(() -> notFound("Véhicule inconnu."));
        OdometerReadingEntity target = readings.findByIdAndVehicleId(readingId, vehicleId)
                .orElseThrow(() -> notFound("Relevé de kilométrage inconnu."));
        if (!target.isValid()) {
            throw new FleetException(
                    FleetErrorCode.ODOMETER_READING_ALREADY_INVALIDATED,
                    "Ce relevé a déjà été invalidé par une correction : corriger son relevé de remplacement.");
        }
        requireBetweenNeighbours(target, odometerKm);
        // Report sur le service ou l'entretien d'origine avant toute écriture des relevés : un service qui refuse la
        // valeur (fin sous le début) fait refuser la correction.
        applyToOrigin(target, odometerKm);

        OdometerReadingEntity replacement =
                OdometerReadingEntity.replacement(ids.newId(), target, odometerKm, author, now);
        readings.saveAndFlush(replacement);
        target.invalidate(reason, author, now, replacement.getId());
        readings.saveAndFlush(target);
        ledger.refreshVehicleOdometer(vehicle);

        log.info("Relevé de kilométrage {} du véhicule {} corrigé par le compte {} : {} km -> {} km (relevé de"
                        + " remplacement {}) ; kilométrage du véhicule : {} km.", target.getId(), vehicleId,
                author.userId(), target.odometerKm(), odometerKm, replacement.getId(), vehicle.odometerKm());
        return new OdometerReadingCorrection(target.toView(), replacement.toView(), vehicle.odometerKm());
    }

    // ---------------------------------------------------------------- module driver

    /**
     * Dernier relevé valide du véhicule, pour le contrôle {@code ODOMETER_INVALID} de {@code openShift} et
     * {@code closeShift} : le kilométrage saisi ne peut pas lui être inférieur.
     *
     * <p>Exige une transaction en cours, le véhicule verrouillé par l'appelant ({@link FleetService#lockVehicle}) ; ne
     * lève aucune exception métier (véhicule inconnu : vide), pour ne pas marquer la transaction de l'appelant comme à
     * annuler.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<Long> lastValidOdometerKm(UUID vehicleId) {
        return vehicles.findByIdForUpdate(vehicleId).map(VehicleEntity::odometerKm);
    }

    /**
     * Enregistre le relevé de prise ({@code SHIFT_START}) ou de fin ({@code SHIFT_END}) d'un service, auteur le
     * chauffeur, et recalcule le kilométrage du véhicule. L'appelant a contrôlé avant que le kilométrage n'est pas
     * inférieur au dernier relevé valide ({@link #lastValidOdometerKm}), sous le même verrou du véhicule.
     *
     * <p>Exige une transaction en cours. Une incohérence (véhicule inconnu, relevé non contrôlé, second relevé de prise
     * ou de fin du même service) est une erreur de programmation : {@link IllegalStateException}, et la transaction de
     * l'appelant est annulée.
     *
     * @param recordedAt heure de réception par le serveur de l'ouverture ou de la fermeture
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public OdometerReading recordShiftReading(
            UUID vehicleId,
            UUID shiftId,
            OdometerReadingSource kind,
            long odometerKm,
            UUID driverId,
            Instant recordedAt) {
        return recordShiftReading(
                vehicleId, shiftId, kind, odometerKm, new FleetActor.Author(driverId, FleetActor.DRIVER), recordedAt);
    }

    /**
     * Enregistre le relevé de fin ({@code SHIFT_END}) d'un service fermé par le gestionnaire de flotte
     * ({@code closeShiftByManager}, ADR 0021) : même relevé que celui de la fermeture par le chauffeur, auteur le
     * gestionnaire ({@code recordedBy}, rôle {@code FLEET_MANAGER}). Mêmes conditions que
     * {@link #recordShiftReading(UUID, UUID, OdometerReadingSource, long, UUID, Instant)}.
     *
     * @param managerId gestionnaire, {@code sub} du jeton
     * @param recordedAt heure de réception de la fermeture par le serveur
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public OdometerReading recordShiftEndByManager(
            UUID vehicleId, UUID shiftId, long odometerKm, UUID managerId, Instant recordedAt) {
        return recordShiftReading(
                vehicleId,
                shiftId,
                OdometerReadingSource.SHIFT_END,
                odometerKm,
                new FleetActor.Author(managerId, FleetActor.FLEET_MANAGER),
                recordedAt);
    }

    private OdometerReading recordShiftReading(
            UUID vehicleId,
            UUID shiftId,
            OdometerReadingSource kind,
            long odometerKm,
            FleetActor.Author author,
            Instant recordedAt) {
        VehicleEntity vehicle = vehicles.findByIdForUpdate(vehicleId)
                .orElseThrow(() -> new IllegalStateException("Véhicule du service inconnu."));
        OdometerReadingEntity reading = ledger.append(vehicle, OdometerReadingEntity.shift(
                ids.newId(),
                vehicleId,
                shiftId,
                kind,
                odometerKm,
                author,
                recordedAt.truncatedTo(ChronoUnit.MILLIS),
                now()));
        return reading.toView();
    }

    // ---------------------------------------------------------------- outils

    /**
     * Nouvelle valeur comprise entre le relevé valide qui précède le relevé visé et celui qui le suit, bornes comprises ;
     * sans voisin d'un côté, pas de borne de ce côté (au plus bas, 0). Sinon {@code 422 ODOMETER_INVALID}. Les voisins
     * se cherchent à la place du relevé visé (heure, clé d'ordre), celle que prendra son remplacement.
     */
    private void requireBetweenNeighbours(OdometerReadingEntity target, long odometerKm) {
        PageRequest first = PageRequest.of(0, 1);
        Optional<OdometerReadingEntity> previous = readings
                .findValidBefore(target.vehicleId(), target.recordedAt(), target.orderKey(), first).stream()
                .findFirst();
        Optional<OdometerReadingEntity> next = readings
                .findValidAfter(target.vehicleId(), target.recordedAt(), target.orderKey(), first).stream()
                .findFirst();
        if (previous.isPresent() && odometerKm < previous.get().odometerKm()) {
            throw new FleetException(
                    FleetErrorCode.ODOMETER_INVALID,
                    "Le kilométrage corrigé est inférieur au relevé valide qui précède le relevé corrigé.");
        }
        if (next.isPresent() && odometerKm > next.get().odometerKm()) {
            throw new FleetException(
                    FleetErrorCode.ODOMETER_INVALID,
                    "Le kilométrage corrigé est supérieur au relevé valide qui suit le relevé corrigé : corriger"
                            + " d'abord les relevés erronés les plus anciens.");
        }
    }

    /**
     * Report de la nouvelle valeur sur le service ou l'entretien d'origine du relevé corrigé. Un relevé de remplacement
     * ({@code CORRECTION}) garde l'origine du relevé qu'il remplace : la chaîne des corrections est remontée jusqu'au
     * relevé d'origine.
     */
    private void applyToOrigin(OdometerReadingEntity target, long odometerKm) {
        OdometerReadingSource origin = originOf(target);
        switch (origin) {
            case SHIFT_START, SHIFT_END -> shiftCorrections.orderedStream().forEach(corrections -> {
                if (!corrections.shiftOdometerCorrected(target.shiftId(), origin, odometerKm)) {
                    throw new FleetException(
                            FleetErrorCode.ODOMETER_INVALID,
                            origin == OdometerReadingSource.SHIFT_START
                                    ? "Le kilométrage de début corrigé est supérieur à la fin du service."
                                    : "Le kilométrage de fin corrigé est inférieur au début du service.");
                }
            });
            case MAINTENANCE -> applyToMaintenanceRecord(target.maintenanceRecordId(), odometerKm);
            case MANUAL, CORRECTION -> {
                // Saisie du gestionnaire : aucun service ni entretien à mettre à jour.
            }
        }
    }

    private OdometerReadingSource originOf(OdometerReadingEntity reading) {
        OdometerReadingEntity current = reading;
        while (current.source() == OdometerReadingSource.CORRECTION) {
            UUID corrected = current.correctsReadingId();
            current = readings.findById(corrected)
                    .orElseThrow(() -> new IllegalStateException("Relevé corrigé introuvable : " + corrected));
        }
        return current.source();
    }

    private void applyToMaintenanceRecord(UUID recordId, long odometerKm) {
        MaintenanceRecordEntity record = maintenanceRecords.findById(recordId)
                .orElseThrow(() -> new IllegalStateException("Entretien du relevé introuvable : " + recordId));
        record.odometerCorrected(odometerKm);
        maintenanceRecords.saveAndFlush(record);
        LocalDate performedOn = LocalDate.ofInstant(record.performedAt(), businessZone.zoneId());
        for (MaintenancePlanEntity plan : plans.findByLastMaintenanceRecordIdForUpdate(recordId)) {
            if (plan.maintenanceOdometerCorrected(recordId, odometerKm, performedOn)) {
                plans.saveAndFlush(plan);
                log.info("Plan d'entretien {} du véhicule {} : échéance suivante recalculée après la correction du"
                        + " kilométrage de l'entretien {}.", plan.getId(), plan.vehicleId(), recordId);
            }
        }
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
