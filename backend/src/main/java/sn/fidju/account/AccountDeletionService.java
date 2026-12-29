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
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import sn.fidju.account.StaffUserRepository.StoredUser;
import sn.fidju.account.security.DeletionReplayAccess;
import sn.fidju.shared.PhoneNumber;

/**
 * Demande de suppression d'un compte passager (L1-ACC-03) : par le passager ({@code requestMyAccountDeletion}) ou par le
 * support pour une demande reçue par courriel ({@code createAccountDeletionRequest}). Dans la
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
    private final AccountDeletionTracking tracking;
    private final Clock clock;

    AccountDeletionService(
            StaffUserRepository users,
            AccountDeletionRepository deletions,
            ObjectProvider<PassengerDeletionGuard> guards,
            AccountDeletionProperties properties,
            ApplicationEventPublisher events,
            AccountDeletionTracking tracking,
            Clock clock) {
        this.users = users;
        this.deletions = deletions;
        this.guards = guards;
        this.properties = properties;
        this.events = events;
        this.tracking = tracking;
        this.clock = clock;
    }

    /**
     * Au démarrage, une fois le délai de traitement réglé : les demandes enregistrées avant le réglage reçoivent leur
     * échéance, comptée depuis {@code requestedAt} ({@code AccountDeletionRequest.erasureDueAt}).
     */
    @EventListener(ApplicationReadyEvent.class)
    @Transactional
    public void completeErasureDueDates() {
        if (properties.processingDelayDays() == null) {
            return;
        }
        int completed = deletions.completeErasureDueDates(properties.processingDelayDays());
        if (completed > 0) {
            log.info("Échéance d'effacement fixée pour {} demande(s) enregistrée(s) avant le réglage du délai.",
                    completed);
        }
    }

    /** {@code getAccountDeletionTerms}. */
    public AccountDeletionViews.Terms terms() {
        return new AccountDeletionViews.Terms(
                properties.processingDelayDays(), properties.accountingRecordsRetentionMonths());
    }

    /**
     * {@code lookUpPassengerAccount} : compte passager de ce numéro, en lecture seule, sans rien écrire. Le résultat est
     * journalisé avec l'auteur, l'heure et l'identifiant du compte trouvé, sans le numéro, même masqué.
     *
     * @throws AccountException {@code 404 RESOURCE_NOT_FOUND}, le même pour un numéro inconnu, un compte qui n'est pas
     *     un compte passager et un compte effacé
     */
    @Transactional(readOnly = true)
    public AccountDeletionViews.LookupResult lookUpPassenger(PhoneNumber phoneNumber, UUID authorId) {
        Instant now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        Optional<StoredUser> found = users.findByPhoneNumber(phoneNumber)
                .filter(AccountDeletionService::isPassenger)
                .filter(account -> !deletions.hasErased(account.id()));
        if (found.isEmpty()) {
            log.info("Recherche de compte passager par le compte {} à {} : aucun compte trouvé.", authorId, now);
            throw AccountException.notFound();
        }
        StoredUser user = found.get();
        log.info("Recherche de compte passager par le compte {} à {} : compte {} trouvé.", authorId, now, user.id());
        return new AccountDeletionViews.LookupResult(
                user.id(),
                user.createdAt(),
                user.enabled(),
                blockerFor(user.id()).map(Enum::name).orElse(null),
                deletions.pendingRequestId(user.id()).orElse(null));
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
        Objects.requireNonNull(idempotencyKey);
        StoredUser user = lockPassenger(passengerId)
                .orElseThrow(() -> new AccessDeniedException("Aucun compte passager pour ce jeton."));
        Registered registered = register(
                user.id(), new Origin("APP", passengerId, Role.PASSENGER, idempotencyKey, null, null));
        // Statut à l'enregistrement : la désactivation dans Keycloak suit la validation.
        return new AccountDeletionViews.Acknowledgement(
                registered.requestId(), "RECEIVED", registered.requestedAt(), registered.erasureDueAt());
    }

    /**
     * {@code createAccountDeletionRequest} : demande reçue par courriel, lancée par le support ou l'administrateur, avec
     * les effets et les refus d'une demande faite depuis l'app.
     *
     * @return la demande telle qu'enregistrée, lue dans sa transaction : la désactivation dans Keycloak, qui suit la
     *     validation, ne peut pas encore en avoir changé le statut ({@code RECEIVED}), avec ou sans clé d'idempotence
     * @throws AccountException {@code 404 RESOURCE_NOT_FOUND} (compte inconnu ou qui n'est pas un compte passager),
     *     ou les {@code 409} de {@link #request}
     */
    @Transactional(noRollbackFor = AccountException.class)
    public AccountDeletionViews.Request requestByEmail(
            UUID passengerId, String requestReference, Instant receivedAt, UUID authorId, Role authorRole) {
        StoredUser user = lockPassenger(passengerId).orElseThrow(AccountException::notFound);
        Registered registered = register(
                user.id(), new Origin("EMAIL", authorId, authorRole, null, requestReference, receivedAt));
        return tracking.get(registered.requestId());
    }

    /** Canal, auteur et traces propres au canal. */
    private record Origin(
            String channel,
            UUID authorId,
            Role authorRole,
            UUID idempotencyKey,
            String requestReference,
            Instant receivedAt) {}

    private record Registered(UUID requestId, Instant requestedAt, Instant erasureDueAt) {}

    /** Ligne du compte verrouillée ; vide s'il est inconnu ou n'est pas un compte passager. */
    private Optional<StoredUser> lockPassenger(UUID id) {
        return users.lockById(id).filter(AccountDeletionService::isPassenger);
    }

    /** Compte passager : rôles exactement {@code PASSENGER}. */
    private static boolean isPassenger(StoredUser account) {
        return account.roles().equals(Set.of(Role.PASSENGER));
    }

    /** Course qui fait refuser la suppression maintenant : même règle pour la demande et pour la recherche. */
    private Optional<PassengerDeletionGuard.Blocker> blockerFor(UUID userId) {
        return guards.orderedStream()
                .map(guard -> guard.blockerFor(userId))
                .flatMap(Optional::stream)
                // L'ordre de l'énumération : la course active passe avant l'impayé.
                .min(Enum::compareTo);
    }

    /** Contrôles et écritures communs aux deux canaux, la ligne du compte verrouillée. */
    private Registered register(UUID userId, Origin origin) {
        Instant now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        if (deletions.hasPending(userId)) {
            throw refused(userId, origin, now, AccountException.Code.ACCOUNT_DELETION_IN_PROGRESS,
                    "La suppression de ce compte est déjà demandée.");
        }
        Optional<PassengerDeletionGuard.Blocker> blocker = blockerFor(userId);
        if (blocker.isPresent()) {
            throw switch (blocker.get()) {
                case RIDE_IN_PROGRESS -> refused(userId, origin, now,
                        AccountException.Code.ACCOUNT_DELETION_RIDE_IN_PROGRESS,
                        "Une course est en cours : le compte pourra être supprimé après la course.");
                case RIDE_UNPAID -> refused(userId, origin, now, AccountException.Code.ACCOUNT_DELETION_RIDE_UNPAID,
                        "Une course terminée n'est pas payée : le compte pourra être supprimé après le paiement.");
            };
        }
        Instant erasureDueAt = properties.processingDelayDays() == null
                ? null
                : now.plus(Duration.ofDays(properties.processingDelayDays()));
        users.updateEnabled(userId, false, origin.authorId(), now);
        UUID requestId = deletions.insert(new AccountDeletionRepository.NewRequest(userId, origin.channel(),
                origin.idempotencyKey(), origin.requestReference(), origin.receivedAt(), origin.authorId(),
                origin.authorRole(), now, erasureDueAt));
        deletions.journal(requestId, userId, origin.channel(), origin.authorId(), origin.requestReference(),
                "REQUEST", "SUCCEEDED", null, false, now);
        events.publishEvent(new PassengerAccountDeactivated(userId, requestId, now));
        log.info("Suppression demandée (canal {}) : compte {}, demande {}, auteur {}.",
                origin.channel(), userId, requestId, origin.authorId());
        return new Registered(requestId, now, erasureDueAt);
    }

    @Override
    @Transactional(readOnly = true)
    public boolean isReplayOfDeletion(UUID userId, UUID idempotencyKey) {
        return deletions.hasPendingWithKey(userId, idempotencyKey);
    }

    @Override
    @Transactional(readOnly = true)
    public boolean isErasedAccount(UUID userId) {
        return deletions.hasErased(userId);
    }

    private AccountException refused(
            UUID userId, Origin origin, Instant now, AccountException.Code code, String detail) {
        deletions.journal(null, userId, origin.channel(), origin.authorId(), origin.requestReference(), "REQUEST",
                "REFUSED", code.name(), false, now);
        log.info("Suppression de compte refusée ({}) : compte {}.", code, userId);
        return new AccountException(code, detail);
    }
}
