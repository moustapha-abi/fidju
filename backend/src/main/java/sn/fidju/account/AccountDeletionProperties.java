package sn.fidju.account;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Suppression du compte passager (préfixe {@code fidju.account.deletion}, L1-ACC-03).
 *
 * @param processingDelayDays délai, en jours, entre la désactivation et l'effacement ; {@code null} tant qu'il n'est pas
 *     réglé : aucune valeur décidée (question 4 de la story, question 112 du contrat)
 * @param accountingRecordsRetentionMonths conservation des pièces comptables, en mois ; {@code null} tant qu'elle n'est
 *     pas réglée (question 8 de la story)
 * @param responseDelayDays délai, en jours, de la réponse par courriel à une demande reçue hors de l'app ;
 *     {@code null} tant qu'il n'est pas réglé (question 4 de la story)
 * @param retryInterval valeur technique, pas une règle métier : intervalle des reprises d'une désactivation Keycloak ou
 *     d'un effacement qui n'a pas abouti, et des passages de l'effacement à l'échéance
 * @param erasureEnabled ouvre l'effacement à l'échéance, irréversible ; faux par défaut ; vrai, le cœur
 *     refuse de démarrer tant qu'un module attendu n'efface pas ses données ({@code PassengerErasureLock})
 */
@ConfigurationProperties("fidju.account.deletion")
record AccountDeletionProperties(
        Integer processingDelayDays,
        Integer accountingRecordsRetentionMonths,
        Integer responseDelayDays,
        @DefaultValue("1m") Duration retryInterval,
        @DefaultValue("false") boolean erasureEnabled) {

    AccountDeletionProperties {
        if (processingDelayDays != null && processingDelayDays < 0) {
            throw new IllegalArgumentException(
                    "fidju.account.deletion.processing-delay-days doit être positif ou nul, reçu : "
                            + processingDelayDays);
        }
        if (accountingRecordsRetentionMonths != null && accountingRecordsRetentionMonths < 1) {
            throw new IllegalArgumentException(
                    "fidju.account.deletion.accounting-records-retention-months doit valoir au moins 1, reçu : "
                            + accountingRecordsRetentionMonths);
        }
        if (responseDelayDays != null && responseDelayDays < 0) {
            throw new IllegalArgumentException(
                    "fidju.account.deletion.response-delay-days doit être positif ou nul, reçu : " + responseDelayDays);
        }
        if (retryInterval == null || retryInterval.isNegative() || retryInterval.isZero()) {
            throw new IllegalArgumentException(
                    "fidju.account.deletion.retry-interval doit être strictement positif, reçu : " + retryInterval);
        }
    }

    /**
     * Vrai si des comptes peuvent être effacés : ouverture explicite, et délai de traitement et durée de conservation des
     * pièces comptables réglés (issue #93 : sans ces valeurs, aucun compte n'est effacé).
     */
    boolean erasureOpen() {
        return erasureEnabled && processingDelayDays != null && accountingRecordsRetentionMonths != null;
    }
}
