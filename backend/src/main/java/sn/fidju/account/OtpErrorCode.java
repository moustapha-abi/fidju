package sn.fidju.account;

/** Refus du code SMS de connexion, chacun portant le nom d'un code {@code ErrorCode} du contrat et son statut HTTP. */
public enum OtpErrorCode {
    /** 400 : numéro hors du format {@code PhoneNumber}, code hors du motif, identifiant de demande absent. */
    VALIDATION_ERROR(400),
    /** 422 : code incorrect ; l'essai erroné est compté sur le numéro. */
    OTP_INVALID(422),
    /**
     * 422 : demande inconnue, expirée, déjà consommée, remplacée par une demande plus récente ou émise pour un autre
     * numéro ; aucun essai n'est compté.
     */
    OTP_EXPIRED(422),
    /** 429 : numéro bloqué après trop d'essais erronés ; porte le temps restant du blocage. */
    OTP_LOCKED(429),
    /** 429 : nouveau code demandé avant la fin du délai avant renvoi ; porte le temps restant. */
    OTP_RESEND_TOO_SOON(429),
    /** 429 : trop de demandes de code pour ce numéro sur la fenêtre glissante ; porte le temps restant. */
    RATE_LIMITED(429);

    private final int httpStatus;

    OtpErrorCode(int httpStatus) {
        this.httpStatus = httpStatus;
    }

    public int httpStatus() {
        return httpStatus;
    }
}
