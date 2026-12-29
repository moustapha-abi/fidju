package sn.fidju.account;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.scheduling.annotation.SchedulingConfigurer;
import org.springframework.scheduling.config.FixedDelayTask;
import org.springframework.scheduling.config.ScheduledTaskRegistrar;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import sn.fidju.account.AccountDeletionRepository.Pending;
import sn.fidju.account.StaffUserRepository.StoredUser;

/**
 * Effacement à l'échéance des comptes passagers dont la suppression est demandée (L1-ACC-03). <b>Fermé par défaut</b> :
 * rien n'est effacé sans {@code erasure-enabled}, ni tant que le délai de traitement et la durée de conservation des
 * pièces comptables ne sont pas réglés. Le cœur ne démarre pas avec l'interrupteur ouvert tant qu'un module attendu
 * n'efface pas ses données ({@link PassengerErasureLock}).
 *
 * <p>Une demande est effacée quand son échéance est passée et que sa désactivation dans Keycloak est faite. Chaque
 * demande a sa transaction : demande, compte et numéro verrouillés ; {@link PassengerDataEraser} des autres modules ;
 * numéro et profil retirés des tables de {@code account} ; compte Keycloak supprimé ; demande {@code DATA_ERASED},
 * journal d'audit et {@link PassengerAccountErased}. Un échec annule les écritures en base, marque la demande
 * {@code FAILED} (étape {@code ERASURE}) et la reprise la refait après {@code retry-interval} ; la suppression dans
 * Keycloak est sans effet si le compte n'existe plus.
 */
@Component
class PassengerErasure implements SchedulingConfigurer {

    private static final Logger log = LoggerFactory.getLogger(PassengerErasure.class);

    private final AccountDeletionRepository deletions;
    private final StaffUserRepository users;
    private final PassengerUsernames usernames;
    private final KeycloakAdminJournal keycloak;
    private final ObjectProvider<PassengerDataEraser> erasers;
    private final AccountDeletionProperties properties;
    private final ApplicationEventPublisher events;
    private final TransactionTemplate transaction;
    private final Clock clock;

    PassengerErasure(
            AccountDeletionRepository deletions,
            StaffUserRepository users,
            PassengerUsernames usernames,
            KeycloakAdminJournal keycloak,
            ObjectProvider<PassengerDataEraser> erasers,
            AccountDeletionProperties properties,
            ApplicationEventPublisher events,
            PlatformTransactionManager transactionManager,
            Clock clock) {
        this.deletions = deletions;
        this.users = users;
        this.usernames = usernames;
        this.keycloak = keycloak;
        this.erasers = erasers;
        this.properties = properties;
        this.events = events;
        this.transaction = new TransactionTemplate(transactionManager);
        this.clock = clock;
    }

    @Override
    public void configureTasks(ScheduledTaskRegistrar registrar) {
        registrar.addFixedDelayTask(
                new FixedDelayTask(this::eraseDue, properties.retryInterval(), properties.retryInterval()));
    }

    /** Efface les demandes arrivées à échéance ; l'échec de l'une n'arrête pas les autres. */
    void eraseDue() {
        if (!properties.erasureOpen()) {
            return;
        }
        Instant now = now();
        Instant retryBefore = now.minus(properties.retryInterval());
        for (UUID requestId : deletions.dueForErasure(now, retryBefore)) {
            try {
                transaction.executeWithoutResult(status -> erase(requestId, now, retryBefore));
            } catch (RuntimeException e) {
                // Le type seul : un message d'erreur de base ou de module peut recopier un numéro ou un nom.
                log.error("Effacement inachevé (demande {}, {}) : reprise automatique.",
                        requestId, e.getClass().getSimpleName());
                markFailed(requestId);
            }
        }
    }

    /** Dans la transaction de la demande ; sans effet si elle n'est plus à effacer. */
    private void erase(UUID requestId, Instant now, Instant retryBefore) {
        Optional<AccountDeletionRepository.Due> due = deletions.lockDueForErasure(requestId, now, retryBefore);
        if (due.isEmpty()) {
            return;
        }
        Pending request = due.get().request();
        UUID userId = request.userId();
        Optional<StoredUser> account = users.lockById(userId);
        account.ifPresent(user -> {
            if (!user.roles().equals(Set.of(Role.PASSENGER))) {
                throw new IllegalStateException("Le compte n'est pas un compte passager.");
            }
            // Même verrou que la connexion par code : aucune ne lit ce numéro pendant son effacement.
            users.lockPhoneNumber(user.phoneNumber());
        });
        erasers.orderedStream().forEach(eraser -> eraser.erase(userId));
        account.ifPresent(user -> {
            deletions.deleteLoginTraces(user.phoneNumber());
            usernames.release(user.phoneNumber());
            users.delete(userId);
        });
        // En dernier : ce qui précède s'annule avec la transaction, pas la suppression dans Keycloak.
        keycloak.deleteUser(request.requestedById(), userId);
        Instant at = now();
        deletions.markErased(requestId, at);
        journal(request, "SUCCEEDED", due.get().retry(), at);
        events.publishEvent(new PassengerAccountErased(userId, requestId, at));
        log.info("Compte {} effacé (demande {}).", userId, requestId);
    }

    /** Nouvelle transaction, après l'annulation de l'effacement. */
    private void markFailed(UUID requestId) {
        try {
            transaction.executeWithoutResult(status -> {
                Instant at = now();
                deletions.markErasureFailed(requestId, at).ifPresent(due ->
                        journal(due.request(), "FAILED", due.retry(), at));
            });
        } catch (RuntimeException e) {
            log.error("Échec d'effacement non enregistré (demande {}, {}).", requestId, e.getClass().getSimpleName());
        }
    }

    private void journal(Pending request, String outcome, boolean retry, Instant at) {
        deletions.journal(request.id(), request.userId(), request.channel(), request.requestedById(),
                request.requestReference(), "ERASURE", outcome, null, retry, at);
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MILLIS);
    }
}
