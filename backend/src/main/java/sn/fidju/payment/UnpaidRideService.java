package sn.fidju.payment;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import sn.fidju.driver.ShiftPeriod;
import sn.fidju.driver.ShiftQueries;
import sn.fidju.payment.UnpaidRideViews.UnpaidRideFilter;
import sn.fidju.payment.UnpaidRideViews.UnpaidRidePage;
import sn.fidju.payment.UnpaidRideViews.UnpaidRideView;
import sn.fidju.ride.RideQueries;
import sn.fidju.ride.RideQueries.UnpaidRide;
import sn.fidju.ride.RideQueries.UnpaidRideCriteria;
import sn.fidju.ride.RideQueries.UnpaidRidePosition;

/**
 * Liste « Courses non payées » du back-office ({@code listUnpaidRides}, L1-PAY-02, partie 1 ; ADR 0009) : courses
 * {@code TERMINEE} sans paiement réussi, lues par l'API publique du module Courses ({@link RideQueries}), avec leur
 * dernière tentative de paiement (table {@code payments}) et l'état du délai d'attente ({@link PaymentRules#isOverdue},
 * service fermé lu par l'API publique du module Chauffeurs, {@link ShiftQueries}).
 *
 * <p>Journaux : pour le support seulement, son compte, le nombre et les identifiants des courses servies, comme
 * {@code listRides} ; jamais de motif d'écart, de position ni de donnée du client.
 */
@Service
@EnableConfigurationProperties(UnpaidRideListingProperties.class)
class UnpaidRideService {

    private static final Logger log = LoggerFactory.getLogger(UnpaidRideService.class);

    /**
     * Courses lues à la fois quand le filtre {@code overdue} écarte des courses après leur lecture : la page se remplit
     * en quelques lectures au plus, même si la plupart des courses lues sont écartées.
     */
    static final int SCAN_BATCH = 100;

    private final RideQueries rides;
    private final ShiftQueries shifts;
    private final PaymentRepository payments;
    private final Clock clock;
    private final UnpaidRideListingProperties listing;
    private final PaymentDiscrepancyReadTrace trace;

    UnpaidRideService(
            RideQueries rides,
            ShiftQueries shifts,
            PaymentRepository payments,
            Clock clock,
            UnpaidRideListingProperties listing,
            PaymentDiscrepancyReadTrace trace) {
        this.rides = rides;
        this.shifts = shifts;
        this.payments = payments;
        this.clock = clock;
        this.listing = listing;
        this.trace = trace;
        String warning = UnpaidRideListingProperties.warningFor(listing.unpaidRideListingDays());
        if (warning != null) {
            log.warn(warning);
        }
    }

    /**
     * Page de {@code listUnpaidRides}, par heure de fin de course croissante puis par identifiant. Paramètres contrôlés
     * d'abord ({@code limit}, puis curseur). Borne de séjour (ADR 0061, décision 9) : seules les courses dont l'heure de
     * fin ne précède pas l'heure du serveur moins {@code unpaidRideListingDays} fois 24 heures sont lues, avant tout
     * filtre et toute page ; elle est évaluée à chaque requête (elle relève l'heure de début {@code from} si besoin, sans
     * jamais l'abaisser). Les filtres {@code driverId}, {@code shiftId}, {@code paymentMethod},
     * {@code from} et {@code to} sont appliqués par la lecture des courses ; le filtre {@code overdue}, qui dépend du
     * service de la course et de l'heure, après la lecture, par lots de {@link #SCAN_BATCH} courses jusqu'à remplir la
     * page : le curseur reste la position de la dernière course servie. Tout est lu dans une même transaction, en isolation {@code REPEATABLE READ} (en
     * écriture, à cause de la trace, et non plus en lecture seule) : une course payée pendant la lecture n'est pas servie avec un
     * paiement réussi.
     *
     * <p>Trace (ADR 0063, décision 18) : une page dont un {@code lastPayment} rend un motif non nul à un gestionnaire de
     * flotte ou à un administrateur écrit une ligne dans la même transaction, après la lecture ; si l'écriture échoue, la
     * lecture échoue en erreur serveur sans rien rendre. La transaction est donc en écriture (isolation inchangée).
     *
     * @throws PaymentException {@code 400 VALIDATION_ERROR} sur {@code cursor} ou {@code limit}
     */
    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public UnpaidRidePage list(PaymentReader reader, UnpaidRideFilter filter, String cursor, Integer limit) {
        int size = PaymentRules.pageLimit(limit);
        UnpaidRidePosition after = UnpaidRideCursor.read(cursor);
        Instant now = clock.instant();
        // Une course reste listée tant que now <= fin + N x 24 h, soit fin >= now - N x 24 h : la borne est inclusive,
        // comme from, et le plus tardif des deux s'applique.
        Instant listedSince = now.minus(Duration.ofHours(24L * listing.unpaidRideListingDays()));
        Instant from = filter.from() == null || filter.from().isBefore(listedSince) ? listedSince : filter.from();
        UnpaidRideCriteria criteria = new UnpaidRideCriteria(
                filter.driverId(),
                filter.shiftId(),
                filter.paymentMethod() == null ? null : filter.paymentMethod().name(),
                from,
                filter.to());
        int batch = filter.overdue() == null ? size + 1 : Math.max(size + 1, SCAN_BATCH);

        Map<UUID, Boolean> closedShifts = new HashMap<>();
        List<Candidate> kept = new ArrayList<>(size + 1);
        while (kept.size() <= size) {
            List<UnpaidRide> read = rides.findUnpaidRides(criteria, after, batch);
            for (UnpaidRide ride : read) {
                boolean overdue = overdue(ride, closedShifts, now);
                if (filter.overdue() == null || filter.overdue() == overdue) {
                    kept.add(new Candidate(ride, overdue));
                    if (kept.size() > size) {
                        break;
                    }
                }
            }
            if (read.size() < batch) {
                break;
            }
            after = read.get(read.size() - 1).position();
        }

        boolean more = kept.size() > size;
        List<Candidate> served = more ? kept.subList(0, size) : kept;
        Map<UUID, StoredPayment> lastPayments =
                payments.findLastOfRides(served.stream().map(c -> c.ride().rideId()).toList());
        List<UnpaidRideView> items = new ArrayList<>(served.size());
        for (Candidate candidate : served) {
            StoredPayment last = lastPayments.get(candidate.ride().rideId());
            items.add(new UnpaidRideView(
                    candidate.ride().ride(),
                    last == null ? null : PaymentView.of(last, reader),
                    candidate.overdue()));
        }
        trace.recordIfRendered(
                reader, PaymentDiscrepancyReadTrace.Operation.LIST_UNPAID_RIDES, lastPayments.values());
        String next = more ? UnpaidRideCursor.of(served.get(served.size() - 1).ride().position()) : null;
        if (reader.isSupport()) {
            log.info(
                    "Accès du support {} à la liste des courses non payées : {} course(s) servie(s) {}.",
                    reader.userId(),
                    items.size(),
                    served.stream().map(c -> c.ride().rideId()).toList());
        }
        return new UnpaidRidePage(items, next);
    }

    /** Délai dépassé pour cette course ; le service n'est lu que pour une course prévue en espèces, une fois par page. */
    private boolean overdue(UnpaidRide ride, Map<UUID, Boolean> closedShifts, Instant now) {
        PaymentMethod method = PaymentMethod.valueOf(ride.paymentMethod());
        boolean shiftClosed = method == PaymentMethod.CASH
                && ride.shiftId() != null
                && closedShifts.computeIfAbsent(ride.shiftId(), id -> shifts.findShift(id)
                        .map(ShiftPeriod::isOpen)
                        .map(open -> !open)
                        .orElse(false));
        return PaymentRules.isOverdue(method, ride.mobilePaymentDeadlineAt(), shiftClosed, now);
    }

    /** Course lue et retenue par le filtre, avec son état du délai. */
    private record Candidate(UnpaidRide ride, boolean overdue) {}
}
