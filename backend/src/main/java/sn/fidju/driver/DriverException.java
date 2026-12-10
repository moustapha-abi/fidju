package sn.fidju.driver;

import java.util.List;
import sn.fidju.driver.ShiftWavePayments.PendingWaveRide;

/**
 * Refus d'une opération du module, avec son code du contrat. Le message est un texte fixe en français destiné au champ
 * {@code detail} d'une réponse d'erreur ; il ne contient aucune donnée personnelle ni valeur reçue.
 */
class DriverException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final DriverErrorCode code;
    private final String field;
    private final List<PendingWaveRide> pendingWaveRides;

    DriverException(DriverErrorCode code, String detail) {
        this(code, null, detail);
    }

    DriverException(DriverErrorCode code, String field, String detail) {
        super(detail);
        this.code = code;
        this.field = field;
        this.pendingWaveRides = List.of();
    }

    private DriverException(List<PendingWaveRide> pendingWaveRides) {
        super("Fermeture refusée : un paiement Wave est en attente pour au moins une course du service.");
        this.code = DriverErrorCode.WAVE_PAYMENT_PENDING;
        this.field = null;
        this.pendingWaveRides = List.copyOf(pendingWaveRides);
    }

    /** {@code 409 WAVE_PAYMENT_PENDING} désignant toutes les courses en attente du service (au moins une). */
    static DriverException wavePaymentPending(List<PendingWaveRide> pendingWaveRides) {
        if (pendingWaveRides.isEmpty()) {
            throw new IllegalArgumentException("Au moins une course en attente.");
        }
        return new DriverException(pendingWaveRides);
    }

    /** Courses désignées par {@link DriverErrorCode#WAVE_PAYMENT_PENDING}, sinon liste vide. */
    List<PendingWaveRide> pendingWaveRides() {
        return pendingWaveRides;
    }

    static DriverException invalid(String field, String detail) {
        return new DriverException(DriverErrorCode.VALIDATION_ERROR, field, detail);
    }

    DriverErrorCode code() {
        return code;
    }

    /** Champ en cause pour {@link DriverErrorCode#VALIDATION_ERROR}, sinon {@code null}. */
    String field() {
        return field;
    }
}
