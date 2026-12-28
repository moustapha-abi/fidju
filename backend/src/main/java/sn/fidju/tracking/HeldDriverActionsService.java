package sn.fidju.tracking;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.fidju.account.Role;
import sn.fidju.account.UserDirectory;
import sn.fidju.driver.ShiftQueries;
import sn.fidju.shared.CallingTablet;
import sn.fidju.shared.IdGenerator;
import sn.fidju.tracking.HeldDriverActionsRepository.NewAlert;
import sn.fidju.tracking.HeldDriverActionsRepository.TabletReports;
import sn.fidju.tracking.HeldDriverActionsRules.Current;
import sn.fidju.tracking.HeldDriverActionsRules.Held;

/**
 * {@code reportHeldDriverActions} (ADR 0014, arbitrage 3 ; ADR 0092 et 0093 ; contrat 3.29.0) : applique le signalement complet
 * d'un téléphone à ses alertes {@code HELD_DRIVER_ACTIONS} et, pour les alertes de sécurité gardées, {@code HELD_SAFETY_ALERT}
 * ({@link HeldSafetyAlerts}). Une entrée d'un chauffeur inconnu et un service qui n'est
 * pas le sien sont ignorés sans refus, pour ne rien révéler. Aucun événement publié.
 *
 * <p>Journal : identifiants techniques et heures de départ des totaux seulement.
 */
@Service
class HeldDriverActionsService {

    private static final Logger LOG = LoggerFactory.getLogger(HeldDriverActionsService.class);

    private final HeldDriverActionsRepository reports;
    private final HeldSafetyAlerts safetyAlerts;
    private final AlertRepository alerts;
    private final AlertMessages messages;
    private final UserDirectory users;
    private final ShiftQueries shifts;
    private final IdGenerator ids;
    private final Clock clock;

    HeldDriverActionsService(
            HeldDriverActionsRepository reports,
            HeldSafetyAlerts safetyAlerts,
            AlertRepository alerts,
            AlertMessages messages,
            UserDirectory users,
            ShiftQueries shifts,
            IdGenerator ids,
            Clock clock) {
        this.reports = reports;
        this.safetyAlerts = safetyAlerts;
        this.alerts = alerts;
        this.messages = messages;
        this.users = users;
        this.shifts = shifts;
        this.ids = ids;
        this.clock = clock;
    }

    @Transactional
    void report(CallingTablet tablet, HeldDriverActionsReport report) {
        UUID tabletId = tablet.tabletId();
        Instant now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        Instant sent = report.reportedAt().truncatedTo(ChronoUnit.MILLIS);
        Instant reportedAt = sent.isAfter(now) ? now : sent;
        Instant countersStartedAt = report.countersStartedAt().truncatedTo(ChronoUnit.MILLIS);

        alerts.lockHeldDriverActions(tabletId);
        Optional<TabletReports> previous = reports.findReports(tabletId);
        boolean stale = previous.isPresent() && reportedAt.isBefore(previous.get().lastReportedAt());
        // Départ comparé par égalité seulement : plus récent ou plus ancien, il remet les totaux à zéro.
        if (previous.isPresent() && !previous.get().countersStartedAt().equals(countersStartedAt)) {
            LOG.info("Départ des totaux d'actions supprimées changé, téléphone {} : {} remplacé par {}.",
                    tabletId, previous.get().countersStartedAt(), countersStartedAt);
            reports.deleteTotals(tabletId);
        }
        reports.saveReports(tabletId, new TabletReports(
                stale ? previous.get().lastReportedAt() : reportedAt, countersStartedAt));

        Map<UUID, UUID> unresolved = reports.unresolvedAlertsByDriver(tabletId);
        Map<UUID, UUID> currentSafety = safetyAlerts.currentByDriver(tabletId);
        Set<UUID> listed = new HashSet<>();
        for (HeldDriverActionsReport.Driver driver : report.drivers()) {
            UUID driverId = driver.driverId();
            // Un chauffeur listé, même ignoré, n'est pas « absent du signalement » : son alerte n'est pas fermée.
            listed.add(driverId);
            if (users.findById(driverId).filter(user -> user.roles().contains(Role.DRIVER)).isEmpty()) {
                LOG.info("Entrée ignorée, téléphone {} : {} n'est pas un compte chauffeur.", tabletId, driverId);
                continue;
            }
            HeldDriverActionCounts newlyExpired = reports.raiseTotals(tabletId, driverId, driver.expiredTotals());
            Held held = stale ? null : new Held(
                    driver.held(),
                    driver.oldestHeldAt() == null ? null : driver.oldestHeldAt().truncatedTo(ChronoUnit.MILLIS));
            apply(tablet, driverId, shiftOf(tabletId, driverId, driver.shiftId()), unresolved.get(driverId), held,
                    newlyExpired, now);
            if (!stale) {
                Instant since = driver.oldestHeldSafetyAlertAt() == null
                        ? null
                        : driver.oldestHeldSafetyAlertAt().truncatedTo(ChronoUnit.MILLIS);
                safetyAlerts.apply(tablet, driverId, currentSafety.get(driverId),
                        new HeldSafetyAlertRules.Held(driver.held().count(HeldDriverActionType.SAFETY_ALERT), since),
                        newlyExpired.count(HeldDriverActionType.SAFETY_ALERT), now);
            }
        }
        if (!stale) {
            unresolved.forEach((driverId, alertId) -> {
                if (!listed.contains(driverId)) {
                    apply(tablet, driverId, null, alertId, Held.NOTHING, HeldDriverActionCounts.NONE, now);
                }
            });
            currentSafety.forEach((driverId, alertId) -> {
                if (!listed.contains(driverId)) {
                    safetyAlerts.apply(tablet, driverId, alertId, HeldSafetyAlertRules.Held.NOTHING, 0, now);
                }
            });
        }
    }

    private UUID shiftOf(UUID tabletId, UUID driverId, UUID shiftId) {
        if (shiftId == null) {
            return null;
        }
        if (shifts.findShift(shiftId).filter(shift -> shift.driverId().equals(driverId)).isEmpty()) {
            LOG.info("Service ignoré, téléphone {} : {} n'est pas un service du chauffeur {}.",
                    tabletId, shiftId, driverId);
            return null;
        }
        return shiftId;
    }

    /**
     * @param shiftId service d'une alerte à ouvrir
     * @param alertId alerte non résolue du couple, {@code null} s'il n'y en a pas
     */
    private void apply(CallingTablet tablet, UUID driverId, UUID shiftId, UUID alertId, Held held,
            HeldDriverActionCounts newlyExpired, Instant now) {
        AlertRepository.StoredAlert stored = alertId == null
                ? null
                : alerts.find(alertId).orElseThrow(() -> new IllegalStateException("Alerte disparue."));
        Current current = stored == null
                ? null
                : new Current(
                        stored.status(),
                        new Held(stored.heldDetail().held(), stored.heldDetail().heldSince()),
                        stored.heldDetail().expired());
        switch (HeldDriverActionsRules.apply(current, held, newlyExpired)) {
            case HeldDriverActionsRules.Unchanged unchanged -> {
                // Rien à écrire, aucun message.
            }
            case HeldDriverActionsRules.Open open ->
                open(tablet, driverId, shiftId, open.held(), open.expired(), now);
            case HeldDriverActionsRules.Update update -> {
                reports.updateCounts(alertId, update.held(), update.expired());
                if (update.resolve()) {
                    resolve(alertId, tablet.tabletId(), now);
                }
                messages.updated(alertId);
            }
            case HeldDriverActionsRules.Replace replace -> {
                resolve(alertId, tablet.tabletId(), now);
                messages.updated(alertId);
                // Sans service connu (chauffeur absent du signalement), celui de l'alerte remplacée.
                open(tablet, driverId, shiftId != null ? shiftId : stored.shiftId(), replace.held(),
                        replace.expired(), now);
            }
        }
    }

    private void open(CallingTablet tablet, UUID driverId, UUID shiftId, Held held, HeldDriverActionCounts expired,
            Instant now) {
        UUID id = ids.newId();
        reports.insert(new NewAlert(
                id, tablet.tabletId(), driverId, shiftId, tablet.vehicleId(), held, expired, now));
        LOG.info("Alerte {} (actions gardées) ouverte, téléphone {}.", id, tablet.tabletId());
        messages.raised(id);
    }

    private void resolve(UUID alertId, UUID tabletId, Instant now) {
        if (alerts.resolve(alertId, now)) {
            LOG.info("Alerte {} (actions gardées) fermée par signalement, auteur : téléphone {}.", alertId, tabletId);
        }
    }
}
