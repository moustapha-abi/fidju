package sn.fidju.driver;

import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;
import java.time.Instant;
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
import sn.fidju.driver.ShiftCollections.CashCollection;
import sn.fidju.shared.IdGenerator;

/**
 * Remises de caisse (L1-DRV-02, partie 1, ADR 0012) : création par le système à la fermeture du service, lecture et
 * liste.
 *
 * <p>Création ({@link #createAtClose}) : dans la transaction de {@code closeShift}, sous le verrou du service
 * ({@link ShiftRepository#findByIdForUpdate}), une fois le service fermé. Le montant attendu, le nombre de courses
 * payées en espèces et le montant déclaré viennent du module Paiement, par la SPI {@link ShiftCollections}. La remise est
 * créée même sans course payée en espèces (montant attendu nul) ; jamais deux pour un même service
 * ({@code cash_handovers_shift_uk}). Le rejeu de {@code closeShift} avec la même clé renvoie la réponse mémorisée, et une
 * nouvelle fermeture du même service est refusée ({@code NO_OPEN_SHIFT}) avant d'arriver ici.
 *
 * <p>Lecture ({@code getCashHandover}) et liste ({@code listCashHandovers}) : périmètre du lecteur
 * ({@link CashHandoverReader}).
 *
 * <p>Pas encore (partie 2) : validation par le gestionnaire ({@code validateCashHandover}), recalcul du montant attendu
 * à un encaissement rejoué, refus d'un encaissement après validation ({@code 409 CASH_HANDOVER_ALREADY_VALIDATED}). En
 * partie 1, un encaissement en espèces enregistré pendant la fermeture (transaction concurrente) ou après elle (renvoi
 * de la file locale de la tablette) n'est pas compté dans la remise ; la partie 2 le recalculera sous le verrou du
 * service.
 *
 * <p>Journaux : identifiants de la remise, du service et du chauffeur ({@code sub} du compte) et nombre de courses payées
 * en espèces ; jamais un nom, un numéro, un montant ni un commentaire.
 */
@Service
class CashHandoverService {

    private static final Logger log = LoggerFactory.getLogger(CashHandoverService.class);

    private final CashHandoverRepository handovers;
    private final ShiftRepository shifts;
    private final ShiftCollections collections;
    private final IdGenerator ids;
    private final EntityManager entityManager;

    CashHandoverService(
            CashHandoverRepository handovers,
            ShiftRepository shifts,
            ShiftCollections collections,
            IdGenerator ids,
            EntityManager entityManager) {
        this.handovers = handovers;
        this.shifts = shifts;
        this.collections = collections;
        this.ids = ids;
        this.entityManager = entityManager;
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

    /**
     * Remise vue par le lecteur ({@code getCashHandover}) : vide si elle est inconnue ou hors de son périmètre, pour que
     * les deux cas reçoivent la même réponse.
     */
    @Transactional(readOnly = true)
    public Optional<CashHandover> find(UUID cashHandoverId, CashHandoverReader reader) {
        return handovers.findById(cashHandoverId)
                .filter(handover -> reader.backOffice()
                        || reader.canRead(handover, vehicleOfShift(handover.shiftId())))
                .map(CashHandover::of);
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
        return new CashHandoverPage(items.stream().map(CashHandover::of).toList(), next);
    }

    private UUID vehicleOfShift(UUID shiftId) {
        // Le service existe toujours : clé étrangère cash_handovers_shift_fk, et aucun service n'est supprimé.
        return shifts.findById(shiftId).map(ShiftEntity::vehicleId).orElse(null);
    }
}
