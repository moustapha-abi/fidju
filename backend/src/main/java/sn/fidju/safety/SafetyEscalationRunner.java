package sn.fidju.safety;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import sn.fidju.notification.SafetyEscalationSms;
import sn.fidju.safety.SafetyEscalationQueue.Outcome;
import sn.fidju.shared.PhoneNumber;
import sn.fidju.tracking.AlertEscalations;
import sn.fidju.tracking.AlertEscalations.Claim;

/**
 * Envoi du SMS d'escalade d'une alerte de sécurité non accusée à son échéance (L1-SAF-01, partie 2b-2b, issue #291).
 *
 * <p>Règles du product owner titulaire (26 et 27 novembre 2026, contrat 3.17.0, {@code triggerSafetyAlert}) :
 * <ul>
 *   <li>l'échéance est celle fixée à la création de l'alerte ({@link SafetyEscalationDeadlines}, V47) ; une alerte sans
 *       ligne d'échéance n'est jamais lue ici, donc jamais de SMS ;
 *   <li>une alerte dont l'échéance est passée est escaladée dès la passe suivante, <b>même très en retard</b> (panne du
 *       serveur) : la sélection ne regarde que « échéance passée, aucune issue », jamais « échéance passée depuis moins
 *       de... » ;
 *   <li>une alerte accusée ou fermée à l'échéance ne donne aucun SMS : issue {@code SKIPPED}, enregistrée une fois ;
 *   <li>les destinataires sont les numéros en vigueur <b>au moment de l'envoi</b>
 *       ({@link SafetyEscalationSettingsService#current()}), de 1 à 3 ;
 *   <li>le SMS ne porte pas la position de l'alerte : le texte est fixe ({@link SafetyEscalationSms}).
 * </ul>
 *
 * <p><strong>Un seul envoi par alerte.</strong> Chaque alerte est traitée dans sa propre transaction, qui prend d'abord le
 * verrou de ligne de l'alerte sans l'attendre ({@link AlertEscalations#claim}, {@code FOR UPDATE SKIP LOCKED}) : deux
 * instances du cœur, ou une passe qui rejoue, ne traitent pas la même alerte en même temps ; l'une passe, l'autre la
 * saute. Sous ce verrou, le SMS part, puis l'heure d'envoi est posée sur l'alerte ({@code escalatedBySmsAt}, avec
 * {@code ALERT_UPDATED} après la validation) et l'issue {@code SENT} est écrite, dans la même transaction : une instance
 * qui passe ensuite voit l'alerte escaladée et ne renvoie rien. La clé primaire de l'issue et l'{@code UPDATE}
 * conditionnel de l'heure d'envoi sont deux garde-fous de plus.
 *
 * <p><strong>Panne en cours de route.</strong> Une panne du cœur entre la remise du SMS à la passerelle et la validation
 * de la transaction renvoie le SMS à la passe suivante : au plus un doublon, jamais un SMS perdu pour une alerte de
 * sécurité (choix du moindre mal, à faire confirmer par le titulaire).
 *
 * <p><strong>Échec chez le fournisseur.</strong> Si aucun SMS n'est parti (refus de la politique d'envoi, panne du
 * fournisseur), rien n'est marqué : l'alerte reste à traiter et la passe suivante retente, sans limite de nombre. Si au
 * moins un destinataire a reçu le SMS, l'alerte est marquée envoyée et les destinataires en échec ne sont pas retentés
 * (éviter de répéter le SMS à ceux qui l'ont déjà reçu). Ce comportement prudent est une question ouverte du titulaire.
 *
 * <p><strong>Cadence.</strong> Une passe toutes les {@code fidju.safety.escalation.poll-interval} (10 secondes par
 * défaut), au plus {@code fidju.safety.escalation.batch-size} alertes par passe ({@link SafetyEscalationProperties}).
 *
 * <p>Journaux : identifiants d'alerte et nombres seulement ; jamais un numéro (même masqué), un texte, une position ou un
 * nom. Les paramètres d'escalade ne sont lus que par l'API publique du module ({@link SafetyEscalationSettingsService}).
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@EnableConfigurationProperties(SafetyEscalationProperties.class)
class SafetyEscalationRunner {

    private static final Logger log = LoggerFactory.getLogger(SafetyEscalationRunner.class);

    private final SafetyEscalationQueue queue;
    private final AlertEscalations escalations;
    private final SafetyEscalationSettingsService settings;
    private final SafetyEscalationSms sms;
    private final SafetyEscalationProperties properties;
    private final Clock clock;
    private final TransactionTemplate transaction;

    SafetyEscalationRunner(
            SafetyEscalationQueue queue,
            AlertEscalations escalations,
            SafetyEscalationSettingsService settings,
            SafetyEscalationSms sms,
            SafetyEscalationProperties properties,
            Clock clock,
            PlatformTransactionManager transactionManager) {
        this.queue = queue;
        this.escalations = escalations;
        this.settings = settings;
        this.sms = sms;
        this.properties = properties;
        this.clock = clock;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    @Scheduled(fixedDelayString = SafetyEscalationProperties.POLL_INTERVAL, initialDelayString = SafetyEscalationProperties.POLL_INTERVAL)
    public void runOnSchedule() {
        try {
            run();
        } catch (RuntimeException e) {
            // Sans message : il pourrait citer un numéro ou un texte. La passe suivante reprend.
            log.warn("Escalade des alertes de sécurité : passe interrompue ({}).", e.getClass().getSimpleName());
        }
    }

    /**
     * Une passe : traite les échéances passées sans issue, des plus anciennes aux plus récentes, une transaction par
     * alerte. Une alerte en erreur ne bloque pas les suivantes.
     *
     * @return le nombre d'alertes dont le SMS d'escalade est parti pendant cette passe
     */
    int run() {
        List<UUID> due = queue.due(now(), properties.batchSize());
        int escalated = 0;
        for (UUID alertId : due) {
            try {
                if (Boolean.TRUE.equals(transaction.execute(status -> escalate(alertId)))) {
                    escalated++;
                }
            } catch (RuntimeException e) {
                // La transaction de l'alerte est annulée ; l'alerte reste à traiter. Sans message (numéro, texte).
                log.warn(
                        "Escalade de l'alerte de sécurité {} : erreur inattendue ({}), nouvelle tentative à la prochaine passe.",
                        alertId,
                        e.getClass().getSimpleName());
            }
        }
        return escalated;
    }

    /** Dans la transaction de l'alerte. Vrai si le SMS est parti. */
    private boolean escalate(UUID alertId) {
        Claim claim = escalations.claim(alertId);
        if (claim == Claim.UNAVAILABLE) {
            // Traitée en ce moment par une autre instance (ou supprimée) : pas attendue, revue à la passe suivante.
            return false;
        }
        if (claim == Claim.CLOSED) {
            queue.record(alertId, Outcome.SKIPPED, now());
            log.info("Alerte de sécurité {} : accusée, fermée ou déjà escaladée à l'échéance, aucun SMS.", alertId);
            return false;
        }
        Optional<SafetyEscalationSettings> current = settings.current();
        if (current.isEmpty()) {
            // Ne devrait pas arriver : une échéance n'existe que si les paramètres ont été saisis, et rien ne les supprime.
            log.warn("Alerte de sécurité {} : paramètres d'escalade absents, aucun SMS, nouvelle tentative plus tard.", alertId);
            return false;
        }
        List<PhoneNumber> recipients = current.get().phoneNumbers();
        SafetyEscalationSms.Result result = sms.send(recipients);
        if (result.delivered() == 0) {
            log.warn(
                    "Alerte de sécurité {} : aucun SMS d'escalade parti ({} destinataire(s) en échec), nouvelle tentative à la prochaine passe.",
                    alertId,
                    result.failed());
            return false;
        }
        escalations.markEscalatedBySms(alertId);
        queue.record(alertId, Outcome.SENT, now());
        log.info(
                "Alerte de sécurité {} : SMS d'escalade remis à {} destinataire(s), {} en échec.",
                alertId,
                result.delivered(),
                result.failed());
        return true;
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MILLIS);
    }
}
