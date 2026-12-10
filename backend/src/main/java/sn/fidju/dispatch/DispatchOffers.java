package sn.fidju.dispatch;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Propositions de course aux chauffeurs ({@code dispatch_offers}, migration V34) : ce dont l'attribution automatique a
 * besoin. Interne au module. Toutes les opérations se font dans la transaction de l'appelant.
 */
interface DispatchOffers {

    /**
     * Verrou consultatif de transaction, bloquant, unique pour tout le module : les propositions, les clôtures et les
     * retraits se font l'un après l'autre. Un chauffeur n'a ainsi jamais deux propositions en attente, une course n'en a
     * jamais deux, et un retrait voit toute proposition écrite avant lui. Libéré à la fin de la transaction.
     */
    void lockProposals();

    /** Nombre de propositions déjà faites pour la course, tous statuts confondus (rang de la suivante moins un). */
    int countForRide(UUID rideId);

    /** Vrai si une proposition de la course attend une réponse. */
    boolean hasPending(UUID rideId);

    /** Chauffeurs à qui la course a déjà été proposée, quelle qu'ait été l'issue. */
    Set<UUID> driversOfferedForRide(UUID rideId);

    /** Chauffeurs qui ont une proposition en attente, pour n'importe quelle course. */
    Set<UUID> driversWithPendingOffer();

    /** Proposition par son identifiant, quel que soit son statut. Sans verrou de ligne : voir {@link #lockProposals}. */
    Optional<StoredOffer> findById(UUID offerId);

    /** Proposition en attente du chauffeur (il n'en a qu'une au plus, index unique de la migration V34). */
    Optional<StoredOffer> findPendingOfDriver(UUID driverId);

    /** Écrit une nouvelle proposition en attente. */
    void insert(NewOffer offer);

    /**
     * Proposition en attente dont l'échéance est atteinte ({@code expires_at <= now}), la plus ancienne d'abord, ligne
     * verrouillée ; une ligne déjà verrouillée par une autre transaction (réponse du chauffeur en cours) est ignorée.
     */
    Optional<DueOffer> lockNextDue(Instant now);

    /**
     * Clôt une proposition encore en attente avec ce statut final.
     *
     * @return vrai si la proposition a été clôturée, faux si elle n'était plus en attente
     */
    boolean close(UUID offerId, OfferStatus finalStatus, Instant closedAt);

    /**
     * Retire les propositions en attente de la course.
     *
     * @return propositions retirées (une course n'en a qu'une en attente au plus), pour en informer leur chauffeur
     */
    List<WithdrawnOffer> withdrawPendingOfRide(UUID rideId, Instant closedAt);

    /**
     * Proposition à écrire.
     *
     * @param attempt rang de la proposition pour la course, à partir de 1
     */
    record NewOffer(
            UUID id,
            UUID rideId,
            UUID driverId,
            UUID vehicleId,
            UUID shiftId,
            int attempt,
            int pickupEtaSeconds,
            int pickupDistanceMeters,
            Instant offeredAt,
            Instant expiresAt) {}

    /** Proposition relue, avec son statut courant. */
    record StoredOffer(
            UUID id,
            UUID rideId,
            UUID driverId,
            UUID vehicleId,
            UUID shiftId,
            int attempt,
            OfferStatus status,
            int pickupEtaSeconds,
            int pickupDistanceMeters,
            Instant offeredAt,
            Instant expiresAt) {

        /** Vrai si l'échéance est atteinte à cet instant, comme la tâche d'expiration ({@code expires_at <= now}). */
        boolean isDueAt(Instant now) {
            return !now.isBefore(expiresAt);
        }

        /** La même proposition avec un autre statut. */
        StoredOffer withStatus(OfferStatus newStatus) {
            return new StoredOffer(id, rideId, driverId, vehicleId, shiftId, attempt, newStatus, pickupEtaSeconds,
                    pickupDistanceMeters, offeredAt, expiresAt);
        }
    }

    /** Proposition échue. */
    record DueOffer(UUID id, UUID rideId, UUID driverId, UUID vehicleId, int attempt) {}

    /** Proposition retirée par {@link #withdrawPendingOfRide}. */
    record WithdrawnOffer(UUID id, UUID driverId, UUID vehicleId) {}
}
