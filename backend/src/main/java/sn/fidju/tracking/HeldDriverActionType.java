package sn.fidju.tracking;

/** Schéma {@code HeldDriverActionType} du contrat : type d'une action gardée sur le téléphone. */
enum HeldDriverActionType {
    SHIFT_OPEN,
    SHIFT_CLOSE,
    RIDE_STATUS,
    HAILED_RIDE,
    DISPATCH_RESPONSE,
    CASH_PAYMENT,
    WAVE_QR_DECLARATION,
    SAFETY_ALERT,
    OTHER
}
