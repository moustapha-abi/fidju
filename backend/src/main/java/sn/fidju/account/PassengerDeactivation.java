package sn.fidju.account;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.scheduling.annotation.SchedulingConfigurer;
import org.springframework.scheduling.config.FixedDelayTask;
import org.springframework.scheduling.config.ScheduledTaskRegistrar;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Désactivation dans Keycloak et révocation des sessions d'un compte dont la suppression est demandée (L1-ACC-03),
 * après la validation de la demande ; le refus des jetons par le cœur n'en dépend pas. Un échec marque la demande
 * {@code FAILED} (étape {@code DEACTIVATION}) ; la reprise périodique la refait jusqu'à sa réussite, et reprend aussi
 * une demande restée {@code RECEIVED} (arrêt du cœur). Les deux appels sont sans effet s'ils ont déjà été faits.
 */
@Component
@EnableConfigurationProperties(AccountDeletionProperties.class)
class PassengerDeactivation implements SchedulingConfigurer {

    private static final Logger log = LoggerFactory.getLogger(PassengerDeactivation.class);

    private final AccountDeletionRepository deletions;
    private final KeycloakAdminJournal keycloak;
    private final AccountDeletionProperties properties;
    private final TransactionTemplate transaction;
    private final Clock clock;

    PassengerDeactivation(
            AccountDeletionRepository deletions,
            KeycloakAdminJournal keycloak,
            AccountDeletionProperties properties,
            PlatformTransactionManager transactionManager,
            Clock clock) {
        this.deletions = deletions;
        this.keycloak = keycloak;
        this.properties = properties;
        this.transaction = new TransactionTemplate(transactionManager);
        this.clock = clock;
    }

    @ApplicationModuleListener
    void on(PassengerAccountDeactivated event) {
        deactivate(event.deletionRequestId(), false);
    }

    @Override
    public void configureTasks(ScheduledTaskRegistrar registrar) {
        registrar.addFixedDelayTask(
                new FixedDelayTask(this::retry, properties.retryInterval(), properties.retryInterval()));
    }

    /** Reprend les demandes dont la désactivation n'a pas abouti depuis au moins un intervalle. */
    void retry() {
        Instant before = clock.instant().minus(properties.retryInterval());
        for (UUID requestId : deletions.awaitingDeactivationSince(before)) {
            transaction.executeWithoutResult(status -> deactivate(requestId, true));
        }
    }

    /** Dans la transaction de l'appelant, la demande verrouillée. */
    private void deactivate(UUID requestId, boolean retry) {
        deletions.lockAwaitingDeactivation(requestId).ifPresent(request -> {
            try {
                keycloak.setEnabled(request.requestedById(), request.userId(), false);
                keycloak.logout(request.requestedById(), request.userId());
            } catch (RuntimeException e) {
                Instant failedAt = now();
                deletions.markDeactivationFailed(requestId, failedAt);
                journal(request, "FAILED", retry, failedAt);
                log.error("Désactivation Keycloak du compte {} inachevée (demande {}) : reprise automatique.",
                        request.userId(), requestId);
                return;
            }
            Instant at = now();
            deletions.markDisabled(requestId, at);
            journal(request, "SUCCEEDED", retry, at);
        });
    }

    private void journal(AccountDeletionRepository.Pending request, String outcome, boolean retry, Instant at) {
        deletions.journal(request.id(), request.userId(), request.channel(), request.requestedById(),
                request.requestReference(), "DEACTIVATION", outcome, null, retry, at);
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MILLIS);
    }
}
