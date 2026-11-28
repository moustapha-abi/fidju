package sn.fidju.safety;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.fidju.account.Role;
import sn.fidju.ride.RideQueries;
import sn.fidju.ride.RideQueries.RideParties;
import sn.fidju.shared.IdGenerator;

/**
 * Signalement d'un problème après la course, {@code reportRideIssue} (L1-SAF-02, partie 4, issue #421). Le passager de
 * la course signale un problème sur la course ou le chauffeur ; le chauffeur attribué signale le passager. Contrôles,
 * dans cet ordre :
 *
 * <ol>
 *   <li>course inconnue, ou dont l'appelant n'est ni le chauffeur attribué (depuis la tablette du véhicule de la course)
 *       ni le passager ({@link SafetyRules#raisingRole}) : {@code 404 RESOURCE_NOT_FOUND}, la même réponse dans les deux
 *       cas, comme pour {@code rateRide}, pour ne pas révéler l'existence d'une course ;
 *   <li>course ni {@code TERMINEE}, ni {@code PAYEE}, ni {@code ANNULEE} après attribution d'un chauffeur
 *       ({@link SafetyReportRules#isReportable}) : {@code 409 RIDE_NOT_FINISHED}, le code que le contrat réserve à
 *       {@code rateRide} pour une course pas encore terminée ; le contrat ne nomme aucun code de 409 pour cette route.
 * </ol>
 *
 * <p>Le nombre de signalements par course et par auteur n'est pas limité (le contrat n'en fixe aucune limite) ; seul le
 * rejeu d'une même requête, reconnu par la clé d'idempotence, ne crée pas de doublon.
 *
 * <p>Le signalement porte l'heure du serveur à sa réception ({@link Clock}), jamais l'heure de l'appareil (ADR 0033,
 * ADR 0015). Ne fait rien en cas de refus : d'où {@code noRollbackFor}, pour que le refus, mémorisé avec la clé
 * d'idempotence dans la même transaction, ne l'annule pas.
 *
 * <p>Aucune description dans les journaux ni dans les exceptions : l'identifiant du signalement, la course, le compte de
 * l'auteur et son rôle seulement.
 */
@Service
class SafetyReportService {

    private static final Logger log = LoggerFactory.getLogger(SafetyReportService.class);

    private final RideQueries rides;
    private final SafetyReportRepository reports;
    private final IdGenerator ids;
    private final Clock clock;

    SafetyReportService(RideQueries rides, SafetyReportRepository reports, IdGenerator ids, Clock clock) {
        this.rides = rides;
        this.reports = reports;
        this.ids = ids;
        this.clock = clock;
    }

    /**
     * Enregistre le signalement.
     *
     * @return le signalement tel que son auteur le reçoit (schéma {@code Report})
     * @throws SafetyException {@code 404 RESOURCE_NOT_FOUND} ou {@code 409 RIDE_NOT_FINISHED}
     */
    @Transactional(noRollbackFor = SafetyException.class)
    ReportView report(SafetyCaller caller, SafetyReportOrder order) {
        RideParties ride = rides.findParties(order.rideId()).orElseThrow(SafetyException::rideNotFound);
        Role role = SafetyRules.raisingRole(caller, ride).orElseThrow(SafetyException::rideNotFound);
        if (!SafetyReportRules.isReportable(ride)) {
            throw SafetyException.rideNotReportable();
        }
        Instant createdAt = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        UUID id = ids.newId();
        reports.insert(id, ride.rideId(), caller.userId(), role.name(), order.description(), createdAt);
        log.info(
                "Signalement {} enregistré pour la course {} par le compte {} ({}).",
                id,
                ride.rideId(),
                caller.userId(),
                role.name());
        return new ReportView(id, ride.rideId(), ReportView.Reporter.of(caller.userId(), role), order.description(), createdAt);
    }
}
