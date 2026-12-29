package sn.fidju.account;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import sn.fidju.account.StaffUserRepository.StoredUser;
import sn.fidju.account.security.DeletionReplayAccess;

/**
 * Demande de suppression de son compte par un passager (L1-ACC-03, {@code requestMyAccountDeletion}). Dans la
 * transaction de la demande : ligne du compte verrouillée, contrôle des courses ({@link PassengerDeletionGuard}), compte
 * inactif dans le cœur (ses jetons sont refusés dès la validation), demande enregistrée, journal d'audit et publication
 * de {@link PassengerAccountDeactivated}. La désactivation dans Keycloak suit la validation
 * ({@link PassengerDeactivation}).
 */
@Service
class AccountDeletionService implements DeletionReplayAccess {

    private static final Logger log = LoggerFactory.getLogger(AccountDeletionService.class);

    private final StaffUserRepository users;
    private final AccountDeletionRepository deletions;
    private final ObjectProvider<PassengerDeletionGuard> guards;
    private final AccountDeletionProperties properties;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    AccountDeletionService(
            StaffUserRepository users,
            AccountDeletionRepository deletions,
            ObjectProvider<PassengerDeletionGuard> guards,
            AccountDeletionProperties properties,
            ApplicationEventPublisher events,
            Clock clock) {
        this.users = users;
        this.deletions = deletions;
        this.guards = guards;
        this.properties = properties;
        this.events = events;
        this.clock = clock;
    }

    /** {@code getAccountDeletionTerms}. */
    public AccountDeletionViews.Terms terms() {
        return new AccountDeletionViews.Terms(
                properties.processingDelayDays(), properties.accountingRecordsRetentionMonths());
    }

    /**
     * {@code requestMyAccountDeletion}, dans la transaction de l'idempotence.
     *
     * @throws AccountException {@code 409 ACCOUNT_DELETION_IN_PROGRESS}, {@code ACCOUNT_DELETION_RIDE_IN_PROGRESS} ou
     *     {@code ACCOUNT_DELETION_RIDE_UNPAID}
     * @throws AccessDeniedException appelant sans compte passager dans l'annuaire
     */
    @Transactional(propagation = Propagation.MANDATORY, noRollbackFor = AccountException.class)
    public AccountDeletionViews.Acknowledgement request(UUID passengerId, UUID idempotencyKey) {
        StoredUser user = users.lockById(passengerId)
                .filter(account -> account.roles().equals(Set.of(Role.PASSENGER)))
                .orElseThrow(() -> new AccessDeniedException("Aucun compte passager pour ce jeton."));
        Instant now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        if (deletions.hasPending(user.id())) {
            throw refused(user.id(), now, AccountException.Code.ACCOUNT_DELETION_IN_PROGRESS,
                    "La suppression de ce compte est déjà demandée.");
        }
        Optional<PassengerDeletionGuard.Blocker> blocker = guards.orderedStream()
                .map(guard -> guard.blockerFor(user.id()))
                .flatMap(Optional::stream)
                // L'ordre de l'énumération : la course active passe avant l'impayé.
                .min(Enum::compareTo);
        if (blocker.isPresent()) {
            throw switch (blocker.get()) {
                case RIDE_IN_PROGRESS -> refused(user.id(), now,
                        AccountException.Code.ACCOUNT_DELETION_RIDE_IN_PROGRESS,
                        "Une course est en cours : le compte pourra être supprimé après la course.");
                case RIDE_UNPAID -> refused(user.id(), now, AccountException.Code.ACCOUNT_DELETION_RIDE_UNPAID,
                        "Une course terminée n'est pas payée : le compte pourra être supprimé après le paiement.");
            };
        }
        Instant erasureDueAt = properties.processingDelayDays() == null
                ? null
                : now.plus(Duration.ofDays(properties.processingDelayDays()));
        users.updateEnabled(user.id(), false, user.id(), now);
        UUID requestId = deletions.insert(user.id(), Objects.requireNonNull(idempotencyKey), now, erasureDueAt);
        deletions.journal(requestId, user.id(), "APP", "REQUEST", "SUCCEEDED", null, false, now);
        events.publishEvent(new PassengerAccountDeactivated(user.id(), requestId, now));
        log.info("Suppression demandée depuis l'app : compte {}, demande {}.", user.id(), requestId);
        // Statut à l'enregistrement : la désactivation dans Keycloak suit la validation.
        return new AccountDeletionViews.Acknowledgement(requestId, "RECEIVED", now, erasureDueAt);
    }

    @Override
    @Transactional(readOnly = true)
    public boolean isReplayOfDeletion(UUID userId, UUID idempotencyKey) {
        return deletions.hasPendingWithKey(userId, idempotencyKey);
    }

    private AccountException refused(UUID userId, Instant now, AccountException.Code code, String detail) {
        deletions.journal(null, userId, "APP", "REQUEST", "REFUSED", code.name(), false, now);
        log.info("Suppression de compte refusée ({}) : compte {}.", code, userId);
        return new AccountException(code, detail);
    }
}
