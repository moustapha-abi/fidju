package sn.fidju.payment;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.fidju.payment.PaymentRepository.PaymentPosition;
import sn.fidju.ride.RideQueries;
import sn.fidju.ride.RideQueries.RideParties;

/**
 * Consultation des paiements ({@code getPayment}, {@code listRidePayments}, L1-PAY-01 partie 3 ; sert L1-PAY-02). Le
 * périmètre de l'appelant est celui de sa course, lue par l'API publique du module Courses
 * ({@link RideQueries#findParties}) : le back-office voit tout, le chauffeur les paiements de ses courses depuis la
 * tablette du véhicule de la course, le passager ceux de ses courses ({@link PaymentReader#canSeePaymentsOf}). Hors
 * périmètre, la ressource est traitée comme inconnue ({@code 404 RESOURCE_NOT_FOUND}), comme {@code getRide}.
 *
 * <p>Le paiement est rendu par {@link PaymentView#of(StoredPayment, PaymentReader)} : motif d'écart selon le lecteur.
 *
 * <p>Journaux : pour le support seulement, son compte et les identifiants de la course et des paiements servis ; jamais
 * de motif d'écart, de montant ni de donnée du client.
 */
@Service
class PaymentConsultationService {

    private static final Logger log = LoggerFactory.getLogger(PaymentConsultationService.class);

    private final RideQueries rides;
    private final PaymentRepository payments;
    private final PaymentDiscrepancyReadTrace trace;

    PaymentConsultationService(RideQueries rides, PaymentRepository payments, PaymentDiscrepancyReadTrace trace) {
        this.rides = rides;
        this.payments = payments;
        this.trace = trace;
    }

    /**
     * Paiement d'identifiant donné.
     *
     * <p>Trace (ADR 0063, décision 18) : si la réponse rend un motif non nul à un gestionnaire de flotte ou à un
     * administrateur, une ligne est écrite dans la même transaction, après la lecture ; si l'écriture échoue, la lecture
     * échoue en erreur serveur sans rien rendre. Aucune ligne pour un refus ({@code 404}). Pour cela la transaction est
     * en écriture.
     *
     * @param callingVehicleId véhicule de la tablette appelante pour un chauffeur, sinon {@code null}
     * @throws PaymentException {@code 404 RESOURCE_NOT_FOUND} : paiement inconnu ou hors du périmètre de l'appelant
     */
    @Transactional
    public PaymentView get(PaymentReader reader, UUID paymentId, UUID callingVehicleId) {
        StoredPayment payment = payments.findById(paymentId).orElseThrow(PaymentException::paymentNotFound);
        RideParties ride = rides.findParties(payment.rideId()).orElseThrow(PaymentException::paymentNotFound);
        if (!reader.canSeePaymentsOf(ride, callingVehicleId)) {
            throw PaymentException.paymentNotFound();
        }
        if (reader.isSupport()) {
            log.info("Accès du support {} au paiement {} de la course {}.", reader.userId(), payment.id(), ride.rideId());
        }
        PaymentView view = PaymentView.of(payment, reader);
        trace.recordIfRendered(reader, PaymentDiscrepancyReadTrace.Operation.GET_PAYMENT, List.of(payment));
        return view;
    }

    /**
     * Page des tentatives de paiement d'une course, par heure de réception croissante puis identifiant. Paramètres
     * contrôlés d'abord ({@code limit}, puis curseur).
     *
     * <p>Trace (ADR 0063, décision 18) : une page qui rend au moins un motif non nul à un gestionnaire de flotte ou à un
     * administrateur écrit une ligne, page suivante comprise, dans la même transaction (voir {@link #get}).
     *
     * @param callingVehicleId véhicule de la tablette appelante pour un chauffeur, sinon {@code null}
     * @throws PaymentException {@code 400 VALIDATION_ERROR} sur {@code cursor} ou {@code limit} ; {@code 404
     *     RESOURCE_NOT_FOUND} : course inconnue ou hors du périmètre de l'appelant
     */
    @Transactional
    public PaymentPage listOfRide(
            PaymentReader reader, UUID rideId, String cursor, Integer limit, UUID callingVehicleId) {
        int size = PaymentRules.pageLimit(limit);
        PaymentPosition after = PaymentCursor.read(rideId, cursor);
        RideParties ride = rides.findParties(rideId).orElseThrow(PaymentException::rideNotFound);
        if (!reader.canSeePaymentsOf(ride, callingVehicleId)) {
            throw PaymentException.rideNotFound();
        }
        List<StoredPayment> read = payments.findOfRide(rideId, after, size + 1);
        boolean more = read.size() > size;
        List<StoredPayment> served = more ? read.subList(0, size) : read;
        List<PaymentView> items = new ArrayList<>(served.size());
        for (StoredPayment payment : served) {
            items.add(PaymentView.of(payment, reader));
        }
        String next = null;
        if (more) {
            StoredPayment last = served.get(served.size() - 1);
            next = PaymentCursor.of(rideId, new PaymentPosition(last.createdAt(), last.id()));
        }
        if (reader.isSupport()) {
            log.info(
                    "Accès du support {} aux paiements de la course {} : {} paiement(s) servi(s) {}.",
                    reader.userId(),
                    rideId,
                    items.size(),
                    served.stream().map(StoredPayment::id).toList());
        }
        trace.recordIfRendered(reader, PaymentDiscrepancyReadTrace.Operation.LIST_RIDE_PAYMENTS, served);
        return new PaymentPage(items, next);
    }

    /** Schéma {@code PaymentPage} : {@code nextCursor} nul sur la dernière page. */
    record PaymentPage(List<PaymentView> items, @JsonInclude(JsonInclude.Include.ALWAYS) String nextCursor) {

        PaymentPage {
            items = List.copyOf(items);
        }
    }
}
