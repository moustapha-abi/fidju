package sn.fidju.payment;

/**
 * Saisie validée de {@code updatePaymentSettings} (schéma {@code PaymentSettingsUpdate} du contrat).
 *
 * @param mobilePaymentTimeoutSeconds délai d'attente, au moins 1 (obligatoire)
 * @param unpaidRideListingDays durée de séjour de 1 à 364, ou {@code null} si la requête ne la porte pas : la valeur en
 *     vigueur reste alors inchangée
 */
record PaymentSettingsChange(int mobilePaymentTimeoutSeconds, Integer unpaidRideListingDays) {

    /** Forme canonique de la requête pour l'empreinte d'idempotence : les deux champs, absent noté {@code -}. */
    String fingerprint() {
        return mobilePaymentTimeoutSeconds + ":" + (unpaidRideListingDays == null ? "-" : unpaidRideListingDays);
    }
}
