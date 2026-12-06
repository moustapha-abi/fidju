package sn.fidju.payment;

/**
 * Canal d'un paiement ({@code PaymentChannel} du contrat), qui distingue, pour un même mode, le paiement Wave en ligne de
 * la déclaration du chauffeur par le QR fixe du marchand (ADR 0081, décision 1 ; ADR 0082).
 */
enum PaymentChannel {
    /** Encaissement en espèces par le chauffeur ({@code recordCashPayment}). */
    CASH_COLLECTION,
    /** Paiement Wave en ligne, par session de paiement du fournisseur. */
    ONLINE_CHECKOUT,
    /** Paiement Wave par le QR fixe du marchand, déclaré par le chauffeur ({@code declareWaveQrPayment}). */
    MERCHANT_QR_DECLARATION;

    /** Règle de repli du contrat pour une ligne sans canal : espèces ou paiement en ligne. */
    static PaymentChannel fallbackOf(PaymentMethod method) {
        return method == PaymentMethod.CASH ? CASH_COLLECTION : ONLINE_CHECKOUT;
    }
}
