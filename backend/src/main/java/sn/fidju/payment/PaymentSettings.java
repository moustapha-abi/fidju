package sn.fidju.payment;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * Paramètres de paiement en vigueur (schéma {@code PaymentSettings} du contrat), réponse de
 * {@code getPaymentSettings} et de {@code updatePaymentSettings}.
 *
 * @param mobilePaymentTimeoutSeconds délai d'attente du paiement mobile, en secondes ; {@code null} tant qu'aucune
 *     saisie n'a réussi (aucune valeur par défaut, ADR 0009 et ADR 0061), jamais {@code null} ensuite
 * @param unpaidRideListingDays durée de séjour d'une course impayée dans {@code listUnpaidRides}, en jours de 24
 *     heures ; toujours présente (90 tant que rien n'est saisi, ADR 0061, décision 9)
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
record PaymentSettings(Integer mobilePaymentTimeoutSeconds, int unpaidRideListingDays) {}
