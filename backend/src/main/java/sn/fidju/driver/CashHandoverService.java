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
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import sn.fidju.driver.CashHandoverViews.CashHandover;
import sn.fidju.driver.CashHandoverViews.CashHandoverPage;
import sn.fidju.driver.CashHandoverViews.CashHandoverPayment;
import sn.fidju.driver.CashHandoverViews.CashHandoverPaymentPage;
import sn.fidju.driver.ShiftCollections.CashCollection;
import sn.fidju.driver.ShiftCollections.CashPaymentLine;
import sn.fidju.driver.ShiftCollections.CashPaymentPosition;
import sn.fidju.driver.ShiftViews.VehicleSummary;
import sn.fidju.fleet.FleetService;
import sn.fidju.shared.IdGenerator;

/**
 * Remises de caisse (L1-DRV-02, ADR 0012) : création par le système à la fermeture du service, lecture et liste
 * (partie 1) ; validation par le gestionnaire, journal de la validation, recalcul à l'encaissement en espèces d'un
 * service fermé et refus d'un encaissement après validation (partie 2, API publique {@link CashHandovers}).
 *
 * <p>Création ({@link #createAtClose}) : dans la transaction de {@code closeShift}, sous le verrou du service
 * ({@link ShiftRepository#findByIdForUpdate}), une fois le service fermé. Le montant attendu, le nombre de courses
 * payées en espèces et le montant déclaré viennent du module Paiement, par la SPI {@link ShiftCollections}. La remise est
 * créée même sans course payée en espèces (montant attendu nul) ; jamais deux pour un même service
 * ({@code cash_handovers_shift_uk}). Le rejeu de {@code closeShift} avec la même clé renvoie la réponse mémorisée, et une
 * nouvelle fermeture du même service est refusée ({@code NO_OPEN_SHIFT}) avant d'arriver ici.
 *
 * <p>Encaissement en espèces ({@link #admitCashPayment}, {@link #recalculateAfterCashPayment}, appelées par le module
 * Paiement dans la transaction de {@code recordCashPayment}) : verrou du service, puis de sa remise ; remise à valider,
 * recalculée avec l'encaissement ; remise validée, encaissement refusé (ADR 0012, conséquences).
 *
 * <p>Validation ({@link #validate}) : sous le verrou de la remise ; inconnue, {@code 404} ; déjà validée,
 * {@code 409 CASH_HANDOVER_ALREADY_VALIDATED} ; écart non nul sans commentaire, {@code 422 DISCREPANCY_COMMENT_REQUIRED} ;
 * sinon la remise passe {@code VALIDATED} et une ligne du journal {@code cash_handover_validations} est écrite dans la
 * même transaction.
 *
 * <p>Lecture ({@code getCashHandover}) et liste ({@code listCashHandovers}) : périmètre du lecteur
 * ({@link CashHandoverReader}). Chaque remise rendue porte le véhicule de son service ({@code CashHandover.vehicle},
 * partie 4a), lu par l'API publique du module Flotte ({@link FleetService#getVehicle}).
 *
 * <p>Encaissements d'une remise ({@link #listPayments}, {@code listCashHandoverPayments}, partie 4a) : lus par la SPI
 * {@link ShiftCollections}, implémentée par le module Paiement ; chaque page rendue laisse une ligne de trace d'accès
 * limitée aux identifiants ({@link CashHandoverAccessTrace}, partie 6, contrat 3.5.1) ; motif d'écart jamais écrit dans
 * un journal.
 *
 * <p>Journaux : identifiants de la remise, du service, du chauffeur et du valideur ({@code sub} des comptes), nombre de
 * courses payées en espèces et présence d'un écart ; jamais un nom, un numéro, un montant ni un commentaire.
 */
@Service
class CashHandoverService implements CashHandovers {

    private static final Logger log = LoggerFactory.getLogger(CashHandoverService.class);

    /** Rôle inscrit comme valideur : seul rôle des {@code x-roles} de {@code validateCashHandover}. */
    static final String VALIDATOR_ROLE = "FLEET_MANAGER";

    private final CashHandoverRepository handovers;
    private final CashHandoverValidationRepository validations;
    private final ShiftRepository shifts;
    private final ShiftCollections collections;
    private final FleetService fleet;
    private final IdGenerator ids;
    private final EntityManager entityManager;
    private final CashHandoverAccessTrace accessTrace;
    private final Clock clock;

    CashHandoverService(
            CashHandoverRepository handovers,
            CashHandoverValidationRepository validations,
            ShiftRepository shifts,
            ShiftCollections collections,
            FleetService fleet,
            IdGenerator ids,
            EntityManager entityManager,
            CashHandoverAccessTrace accessTrace,
            Clock clock) {
        this.handovers = handovers;
        this.validations = validations;
        this.shifts = shifts;
        this.collections = collections;
        this.fleet = fleet;
        this.ids = ids;
        this.entityManager = entityManager;
        this.accessTrace = accessTrace;
        this.clock = clock;
    }

    /**
     * Crée la remise du service qui vient d'être fermé, au statut {@code PENDING_VALIDATION}. Exige la transaction de la
     * fermeture, qui tient le verrou du service.
     *
     * @param shift service fermé, verrouillé par la transaction en cours
     * @param receivedAt heure de réception de la fermeture par le serveur, heure de création de la remise
     * @throws IllegalStateException si le service n'est pas fermé ou a déjà sa remise (impossible sous le verrou du
     *     service : la fermeture refuse un service déjà fermé)
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public CashHandoverEntity createAtClose(ShiftEntity shift, Instant receivedAt) {
        if (shift.isOpen()) {
            throw new IllegalStateException("Service " + shift.getId() + " encore ouvert.");
        }
        if (handovers.findByShiftId(shift.getId()).isPresent()) {
            throw new IllegalStateException("Le service " + shift.getId() + " a déjà sa remise de caisse.");
        }
        CashCollection cash = collections.cashOf(shift.getId());
        CashHandoverEntity handover =
                CashHandoverEntity.pending(ids.newId(), shift.getId(), shift.driverId(), cash, receivedAt);
        entityManager.persist(handover);
        entityManager.flush();
        log.info(
                "Remise de caisse {} créée à la fermeture du service {} du chauffeur {} : {} course(s) payée(s) en"
                        + " espèces.",
                handover.getId(),
                shift.getId(),
                shift.driverId(),
                handover.cashRideCount());
        return handover;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public CashPaymentAdmission admitCashPayment(UUID shiftId) {
        ShiftEntity shift = shifts.findByIdForUpdate(shiftId)
                .orElseThrow(() -> new IllegalStateException("Service " + shiftId + " inconnu."));
        if (shift.isOpen()) {
            // La remise sera créée à la fermeture, qui attend ce verrou et comptera l'encaissement.
            return CashPaymentAdmission.ADMITTED;
        }
        Optional<CashHandoverEntity> handover = handovers.findByShiftIdForUpdate(shiftId);
        if (handover.isEmpty()) {
            // Service fermé avant la migration V23 : aucune remise à recalculer ni à opposer.
            log.warn("Encaissement en espèces sur le service fermé {} sans remise de caisse : admis, rien à recalculer.",
                    shiftId);
            return CashPaymentAdmission.ADMITTED;
        }
        if (handover.get().isPending()) {
            return CashPaymentAdmission.ADMITTED;
        }
        log.info(
                "Encaissement en espèces refusé sur le service {} : sa remise de caisse {} est validée.",
                shiftId,
                handover.get().getId());
        return CashPaymentAdmission.HANDOVER_VALIDATED;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void recalculateAfterCashPayment(UUID shiftId) {
        Optional<CashHandoverEntity> found = handovers.findByShiftIdForUpdate(shiftId);
        if (found.isEmpty()) {
            // Service ouvert (remise créée à la fermeture) ou fermé avant V23.
            return;
        }
        CashHandoverEntity handover = found.get();
        if (!handover.isPending()) {
            throw new IllegalStateException(
                    "Remise de caisse " + handover.getId() + " validée : encaissement non admis.");
        }
        handover.recalculate(collections.cashOf(shiftId));
        handovers.saveAndFlush(handover);
        log.info(
                "Remise de caisse {} du service {} recalculée après un encaissement en espèces : {} course(s) payée(s)"
                        + " en espèces.",
                handover.getId(),
                shiftId,
                handover.cashRideCount());
    }

    /**
     * Validation de la remise par le gestionnaire ({@code validateCashHandover}), sous le verrou de la remise : un
     * encaissement concurrent du même service est attendu, et la validation porte sur le montant attendu recalculé.
     * L'écart est calculé ici, jamais reçu. La remise validée et la ligne de son journal sont écrites dans la même
     * transaction.
     *
     * @param validatorId gestionnaire appelant ({@code sub} du jeton)
     * @throws DriverException {@code 404 RESOURCE_NOT_FOUND} si la remise est inconnue ;
     *     {@code 409 CASH_HANDOVER_ALREADY_VALIDATED} si elle est déjà validée ; {@code 422 DISCREPANCY_COMMENT_REQUIRED}
     *     si l'écart est non nul sans commentaire
     */
    @Transactional(noRollbackFor = DriverException.class)
    public CashHandover validate(UUID cashHandoverId, CashHandoverRules.Validation validation, UUID validatorId) {
        CashHandoverEntity handover = handovers.findByIdForUpdate(cashHandoverId)
                .orElseThrow(() -> new DriverException(DriverErrorCode.RESOURCE_NOT_FOUND, "Remise de caisse inconnue."));
        if (!handover.isPending()) {
            throw new DriverException(
                    DriverErrorCode.CASH_HANDOVER_ALREADY_VALIDATED, "Cette remise de caisse est déjà validée.");
        }
        long discrepancy = CashHandoverRules.discrepancy(validation.receivedAmountXof(), handover.expectedAmountXof());
        if (CashHandoverRules.commentMissing(discrepancy, validation.comment())) {
            throw new DriverException(
                    DriverErrorCode.DISCREPANCY_COMMENT_REQUIRED,
                    "Le montant remis diffère du montant attendu : indiquez un commentaire.");
        }
        Instant now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        handover.validate(validation.receivedAmountXof(), validation.comment(), validatorId, VALIDATOR_ROLE, now);
        handovers.saveAndFlush(handover);
        validations.saveAndFlush(CashHandoverValidationEntity.of(ids.newId(), handover));
        log.info(
                "Remise de caisse {} du service {} du chauffeur {} validée par {} : écart : {}.",
                handover.getId(),
                handover.shiftId(),
                handover.driverId(),
                validatorId,
                discrepancy != 0 ? "oui" : "non");
        return CashHandover.of(handover, vehicleSummary(vehicleOfShift(handover.shiftId())));
    }

    /**
     * Remise vue par le lecteur ({@code getCashHandover}) : vide si elle est inconnue ou hors de son périmètre, pour que
     * les deux cas reçoivent la même réponse.
     */
    @Transactional(readOnly = true)
    public Optional<CashHandover> find(UUID cashHandoverId, CashHandoverReader reader) {
        Optional<CashHandoverEntity> found = handovers.findById(cashHandoverId);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        CashHandoverEntity handover = found.get();
        UUID vehicleId = vehicleOfShift(handover.shiftId());
        if (!reader.canRead(handover, vehicleId)) {
            return Optional.empty();
        }
        return Optional.of(CashHandover.of(handover, vehicleSummary(vehicleId)));
    }

    /**
     * Encaissements en espèces comptés dans la remise ({@code listCashHandoverPayments}) : les paiements en espèces
     * réussis des courses de son service, par heure d'encaissement croissante puis identifiant de paiement, pagination
     * par clé. Le contrôle des rôles ({@code FLEET_MANAGER}, {@code ADMIN}) est fait avant, par la sécurité.
     *
     * <p>Trace d'accès (contrat 3.5.1, partie 6) : une page rendue écrit une ligne ({@link CashHandoverAccessTrace}) dans
     * la même transaction, après la lecture ; une requête refusée ({@code 400}, {@code 404}) n'en écrit aucune. Si
     * l'écriture ou la validation de la transaction échoue, l'exception remonte avant que la réponse soit écrite : la
     * lecture échoue en erreur serveur, sans encaissement rendu.
     *
     * @param readerId appelant ({@code sub} du jeton), seul inscrit dans la trace avec la remise et l'heure
     * @throws DriverException {@code VALIDATION_ERROR} sur {@code cursor} ou {@code limit} invalide ;
     *     {@code 404 RESOURCE_NOT_FOUND} si la remise est inconnue
     */
    @Transactional
    public CashHandoverPaymentPage listPayments(UUID cashHandoverId, UUID readerId, String cursor, Integer limit) {
        int size = ShiftRules.pageLimit(limit);
        CashPaymentPosition after = CashHandoverPaymentCursor.read(cursor);
        CashHandoverEntity handover = handovers.findById(cashHandoverId)
                .orElseThrow(() -> new DriverException(DriverErrorCode.RESOURCE_NOT_FOUND, "Remise de caisse inconnue."));
        List<CashPaymentLine> found = collections.cashPaymentsOf(handover.shiftId(), after, size + 1);
        boolean more = found.size() > size;
        List<CashPaymentLine> items = more ? found.subList(0, size) : found;
        String next = more ? CashHandoverPaymentCursor.of(items.get(size - 1).position()) : null;
        CashHandoverPaymentPage page =
                new CashHandoverPaymentPage(items.stream().map(CashHandoverPayment::of).toList(), next);
        accessTrace.record(handover.getId(), readerId, clock.instant().truncatedTo(ChronoUnit.MILLIS));
        return page;
    }

    /** Filtres de {@code listCashHandovers} ; chacun est facultatif. */
    record CashHandoverFilter(CashHandoverStatus status, UUID driverId) {}

    /**
     * Page de remises, de la plus récemment créée à la plus ancienne (heure de création décroissante, puis identifiant
     * décroissant), pagination par clé. Périmètre du lecteur : toutes les remises pour le back-office ; pour un
     * chauffeur, les siennes sur le véhicule de la tablette appelante (un filtre {@code driverId} qui désigne un autre
     * chauffeur donne une page vide).
     *
     * @throws DriverException {@code VALIDATION_ERROR} sur {@code cursor} ou {@code limit} invalide
     */
    @Transactional(readOnly = true)
    public CashHandoverPage list(CashHandoverReader reader, CashHandoverFilter filter, String cursor, Integer limit) {
        int size = ShiftRules.pageLimit(limit);
        CashHandoverCursor.Key before = CashHandoverCursor.read(cursor);

        StringBuilder jpql = new StringBuilder("select h from CashHandoverEntity h where 1 = 1");
        Map<String, Object> parameters = new HashMap<>();
        if (!reader.backOffice()) {
            if (reader.callingVehicleId() == null
                    || (filter.driverId() != null && !filter.driverId().equals(reader.userId()))) {
                return CashHandoverPage.empty();
            }
            // Règle « Tablette appelante » : seulement les remises des services sur le véhicule de la tablette.
            jpql.append(" and h.driverId = :reader and exists (select s.id from ShiftEntity s"
                    + " where s.id = h.shiftId and s.vehicleId = :callingVehicle)");
            parameters.put("reader", reader.userId());
            parameters.put("callingVehicle", reader.callingVehicleId());
        }
        if (filter.status() != null) {
            jpql.append(" and h.status = :status");
            parameters.put("status", filter.status());
        }
        if (filter.driverId() != null) {
            jpql.append(" and h.driverId = :driverId");
            parameters.put("driverId", filter.driverId());
        }
        if (before != null) {
            jpql.append(" and (h.createdAt < :beforeCreatedAt or (h.createdAt = :beforeCreatedAt and h.id < :beforeId))");
            parameters.put("beforeCreatedAt", before.createdAt());
            parameters.put("beforeId", before.id());
        }
        jpql.append(" order by h.createdAt desc, h.id desc");

        TypedQuery<CashHandoverEntity> query = entityManager.createQuery(jpql.toString(), CashHandoverEntity.class);
        parameters.forEach(query::setParameter);
        List<CashHandoverEntity> found = query.setMaxResults(size + 1).getResultList();

        boolean more = found.size() > size;
        List<CashHandoverEntity> items = more ? found.subList(0, size) : found;
        String next = null;
        if (more) {
            CashHandoverEntity last = items.get(size - 1);
            next = CashHandoverCursor.of(last.createdAt(), last.getId());
        }
        Map<UUID, VehicleSummary> vehicles = new HashMap<>();
        List<CashHandover> views = items.stream()
                .map(handover -> CashHandover.of(
                        handover,
                        vehicles.computeIfAbsent(vehicleOfShift(handover.shiftId()), this::vehicleSummary)))
                .toList();
        return new CashHandoverPage(views, next);
    }

    private UUID vehicleOfShift(UUID shiftId) {
        // Le service existe toujours : clé étrangère cash_handovers_shift_fk, et aucun service n'est supprimé.
        return shifts.findById(shiftId).map(ShiftEntity::vehicleId).orElse(null);
    }

    private VehicleSummary vehicleSummary(UUID vehicleId) {
        // Le véhicule existe toujours : clé étrangère shifts_vehicle_fk, et la flotte ne supprime aucun véhicule.
        return VehicleSummary.of(fleet.getVehicle(vehicleId));
    }
}
