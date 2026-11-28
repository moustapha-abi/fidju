package sn.fidju.safety;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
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
 *   <li>le SMS ne porte pas la position de l'alerte : le texte est fixe, avec le seul numéro de flotte du tricycle
 *       ({@link AlertEscalations#fleetNumber}, lu à l'envoi) quand il est connu et envoyable ({@link SafetyEscalationSms}).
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
 * <p><strong>Durée du verrou.</strong> Le verrou de ligne est tenu pendant l'appel au fournisseur. L'appel d'escalade d'une
 * alerte est borné par un budget global ({@code fidju.safety.escalation.send-budget}, 10 secondes par défaut) : aucun nouvel
 * envoi ne commence une fois le budget écoulé. Pire cas : le budget plus un seul appel en cours (délais de la passerelle,
 * 2 s de connexion et 10 s de réponse par défaut pour LAfricaMobile), soit environ 22 secondes. Un accusé de réception de
 * l'opérateur reçu pendant ce temps attend la fin de l'envoi, puis aboutit.
 *
 * <p><strong>Panne en cours de route.</strong> Une panne du cœur entre la remise du SMS à la passerelle et la validation
 * de la transaction renvoie le SMS à la passe suivante : au plus un doublon, jamais un SMS perdu pour une alerte de
 * sécurité (choix du moindre mal, à faire confirmer par le titulaire).
 *
 * <p><strong>Échec chez le fournisseur.</strong> Si aucun SMS n'est parti (refus de la politique d'envoi, panne du
 * fournisseur), rien n'est marqué et l'alerte reste à traiter, mais les nouvelles tentatives sont <b>espacées</b> par
 * alerte : 1, 2, 5 puis 10 minutes au plus entre deux tentatives, sans limite de nombre. Une alerte en attente d'une
 * nouvelle tentative est exclue de la sélection ({@link SafetyEscalationQueue#due}), si bien que des alertes en échec ne
 * prennent pas la place des plus récentes dans le lot, et ne consomment pas le plafond quotidien de SMS commun (codes de
 * connexion, SMS de course) à chaque passe. Cet espacement est tenu <b>en mémoire</b> : il repart de zéro au redémarrage
 * du cœur (première nouvelle tentative à la passe suivante), et chaque instance a le sien. Si au moins un destinataire a
 * reçu le SMS, l'alerte est marquée envoyée et les destinataires en échec ne sont pas retentés (éviter de répéter le SMS
 * à ceux qui l'ont déjà reçu). Ce comportement prudent est une question ouverte du titulaire.
 *
 * <p><strong>Cadence.</strong> Une passe toutes les {@code fidju.safety.escalation.poll-interval} (10 secondes par
 * défaut), au plus {@code fidju.safety.escalation.batch-size} alertes par passe ({@link SafetyEscalationProperties}).
 *
 * <p><strong>Planificateur dédié.</strong> Les appels au fournisseur sont synchrones et peuvent être lents : la tâche ne
 * tourne pas sur le planificateur commun du cœur ({@code shared.SchedulingConfiguration}, un seul fil, partagé avec
 * l'expiration des propositions et l'alerte « téléphone silencieux »), mais sur son propre planificateur à un fil
 * ({@link SafetyEscalationScheduling}, fils {@code safety-escalation-}). Un seul fil et un délai fixe entre les passes :
 * deux passes ne se chevauchent jamais dans une instance. Une passe est de plus bornée par
 * {@code fidju.safety.escalation.pass-budget} (30 secondes par défaut) : au-delà, elle n'ouvre plus d'alerte et la
 * suivante reprend ; l'alerte en cours va à son terme, donc une passe dure au plus ce budget plus le pire cas d'une
 * alerte (voir « Durée du verrou »).
 *
 * <p>Journaux de la tâche : identifiants d'alerte et nombres seulement ; jamais un numéro (même masqué), un texte, une
 * position ou un nom. Cela vaut pour cette tâche et pour le module Notifications d'escalade ; la passerelle factice
 * ({@code provider=fake}) journalise, comme avant, le numéro masqué de chaque SMS qu'elle reçoit, et la politique d'envoi
 * réelle les deux derniers chiffres d'un numéro refusé. Les paramètres d'escalade ne sont lus que par l'API publique du
 * module ({@link SafetyEscalationSettingsService}).
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@EnableConfigurationProperties(SafetyEscalationProperties.class)
class SafetyEscalationRunner {

    private static final Logger log = LoggerFactory.getLogger(SafetyEscalationRunner.class);

    /** Attente avant la n-ième nouvelle tentative d'une alerte, en minutes ; la dernière valeur vaut ensuite. */
    private static final int[] BACKOFF_MINUTES = {1, 2, 5, 10};

    /** Une entrée sans nouvelle tentative depuis plus longtemps est oubliée (alerte supprimée, par exemple). */
    private static final Duration FORGET_AFTER = Duration.ofDays(1);

    private final SafetyEscalationQueue queue;
    private final AlertEscalations escalations;
    private final SafetyEscalationSettingsService settings;
    private final SafetyEscalationSms sms;
    private final SafetyEscalationProperties properties;
    private final Clock clock;
    private final TransactionTemplate transaction;
    private final Map<UUID, Retry> retries = new ConcurrentHashMap<>();

    /** Nouvelle tentative d'une alerte : nombre d'échecs consécutifs et heure avant laquelle elle n'est pas reprise. */
    private record Retry(int failures, Instant notBefore) {}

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

    @Scheduled(
            scheduler = SafetyEscalationScheduling.SCHEDULER_BEAN,
            fixedDelayString = SafetyEscalationProperties.POLL_INTERVAL,
            initialDelayString = SafetyEscalationProperties.POLL_INTERVAL)
    public void runOnSchedule() {
        try {
            run();
        } catch (RuntimeException e) {
            // Sans message : il pourrait citer un numéro ou un texte. La passe suivante reprend.
            log.warn("Escalade des alertes de sécurité : passe interrompue ({}).", e.getClass().getSimpleName());
        }
    }

    /**
     * Une passe : traite les échéances passées sans issue et hors attente de nouvelle tentative, des plus anciennes aux
     * plus récentes, une transaction par alerte. Une alerte en erreur ne bloque pas les suivantes.
     *
     * @return le nombre d'alertes dont le SMS d'escalade est parti pendant cette passe
     */
    int run() {
        Instant now = now();
        retries.values().removeIf(retry -> retry.notBefore().isBefore(now.minus(FORGET_AFTER)));
        Set<UUID> waiting = new HashSet<>();
        retries.forEach((alertId, retry) -> {
            if (retry.notBefore().isAfter(now)) {
                waiting.add(alertId);
            }
        });
        List<UUID> due = queue.due(now, properties.batchSize(), waiting);
        Instant deadline = now.plus(properties.passBudget());
        int escalated = 0;
        int processed = 0;
        for (UUID alertId : due) {
            if (processed > 0 && !clock.instant().isBefore(deadline)) {
                // Budget de la passe écoulé : les alertes restantes sont reprises à la passe suivante (elles restent dues).
                log.warn(
                        "Escalade des alertes de sécurité : budget de passe écoulé, {} alerte(s) sur {} reportée(s) à la passe suivante.",
                        due.size() - processed,
                        due.size());
                break;
            }
            processed++;
            // Lu avant la transaction de l'alerte, dans sa propre transaction en lecture : une panne de cette lecture
            // facultative ne peut pas condamner (rollback-only) la transaction qui enregistre l'envoi, sans quoi le SMS
            // partirait sans que l'heure d'escalade ni l'issue SENT soient validées, puis repartirait à la tentative
            // suivante. Aucun verrou n'est pris ici.
            String fleetNumber = fleetNumberOf(alertId);
            try {
                if (Boolean.TRUE.equals(transaction.execute(status -> escalate(alertId, fleetNumber)))) {
                    escalated++;
                    publishEscalated(alertId);
                }
            } catch (RuntimeException e) {
                // La transaction de l'alerte est annulée ; l'alerte reste à traiter. Sans message (numéro, texte).
                scheduleRetry(alertId);
                log.warn(
                        "Escalade de l'alerte de sécurité {} : erreur inattendue ({}), nouvelle tentative espacée.",
                        alertId,
                        e.getClass().getSimpleName());
            }
        }
        return escalated;
    }

    /**
     * {@code ALERT_UPDATED} de l'escalade, après la validation de la transaction de l'envoi, hors d'elle. Une panne
     * n'a aucun effet sur l'escalade (déjà validée) et n'est pas rejouée : le back-office relit la liste. Journal :
     * identifiant d'alerte et classe de l'erreur seulement.
     */
    private void publishEscalated(UUID alertId) {
        try {
            escalations.publishEscalated(alertId);
        } catch (RuntimeException e) {
            log.warn("Alerte de sécurité {} : escalade enregistrée, message temps réel non publié ({}).", alertId, e.getClass().getSimpleName());
        }
    }

    /** Oublie l'espacement des nouvelles tentatives, comme après un redémarrage du cœur (tests). */
    void forgetRetries() {
        retries.clear();
    }

    /**
     * Dans la transaction de l'alerte. Vrai si le SMS est parti.
     *
     * @param fleetNumber numéro de flotte lu avant la transaction, ou {@code null}
     */
    private boolean escalate(UUID alertId, String fleetNumber) {
        Claim claim = escalations.claim(alertId);
        if (claim == Claim.UNAVAILABLE) {
            // Traitée en ce moment par une autre instance (ou supprimée) : pas attendue, revue à la passe suivante.
            return false;
        }
        if (claim == Claim.CLOSED) {
            queue.record(alertId, Outcome.SKIPPED, now());
            retries.remove(alertId);
            log.info("Alerte de sécurité {} : accusée, fermée ou déjà escaladée à l'échéance, aucun SMS.", alertId);
            return false;
        }
        Optional<SafetyEscalationSettings> current = settings.current();
        if (current.isEmpty()) {
            // Ne devrait pas arriver : une échéance n'existe que si les paramètres ont été saisis, et rien ne les supprime.
            scheduleRetry(alertId);
            log.warn("Alerte de sécurité {} : paramètres d'escalade absents, aucun SMS, nouvelle tentative espacée.", alertId);
            return false;
        }
        List<PhoneNumber> recipients = current.get().phoneNumbers();
        SafetyEscalationSms.Result result = sms.send(recipients, fleetNumber, properties.sendBudget());
        if (result.fleetNumberOmitted()) {
            log.warn("Alerte de sécurité {} : numéro de flotte inutilisable dans le SMS (hors alphabet ou trop long), SMS envoyé sans numéro.", alertId);
        }
        if (result.delivered() == 0) {
            int failures = scheduleRetry(alertId);
            log.warn(
                    "Alerte de sécurité {} : aucun SMS d'escalade parti ({} destinataire(s) en échec), échec n° {}, nouvelle tentative espacée.",
                    alertId,
                    result.failed(),
                    failures);
            return false;
        }
        escalations.markEscalatedBySms(alertId);
        queue.record(alertId, Outcome.SENT, now());
        retries.remove(alertId);
        log.info(
                "Alerte de sécurité {} : SMS d'escalade remis à {} destinataire(s), {} en échec.",
                alertId,
                result.delivered(),
                result.failed());
        return true;
    }

    /**
     * Numéro de flotte du véhicule de l'alerte, lu juste avant la transaction de l'envoi, hors d'elle ; {@code null} si
     * absent. Une panne de lecture ne retient pas
     * l'alerte : le SMS part sans numéro (journal : identifiant d'alerte et classe de l'erreur seulement).
     */
    private String fleetNumberOf(UUID alertId) {
        try {
            return escalations.fleetNumber(alertId).orElse(null);
        } catch (RuntimeException e) {
            log.warn("Alerte de sécurité {} : numéro de flotte illisible ({}), SMS envoyé sans numéro.", alertId, e.getClass().getSimpleName());
            return null;
        }
    }

    /** Note un échec et espace la prochaine tentative (1, 2, 5, puis 10 minutes au plus). @return le nombre d'échecs */
    private int scheduleRetry(UUID alertId) {
        Instant now = now();
        return retries.merge(
                        alertId,
                        new Retry(1, now.plus(Duration.ofMinutes(BACKOFF_MINUTES[0]))),
                        (previous, ignored) -> {
                            int failures = previous.failures() + 1;
                            int minutes = BACKOFF_MINUTES[Math.min(failures, BACKOFF_MINUTES.length) - 1];
                            return new Retry(failures, now.plus(Duration.ofMinutes(minutes)));
                        })
                .failures();
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MILLIS);
    }
}
