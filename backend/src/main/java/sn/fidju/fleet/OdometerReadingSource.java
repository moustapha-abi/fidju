package sn.fidju.fleet;

/** Origine d'un relevé de kilométrage (schéma {@code OdometerReadingSource} du contrat). */
public enum OdometerReadingSource {
    /** Relevé de prise de service ({@code openShift}). */
    SHIFT_START,
    /** Relevé de fin de service ({@code closeShift}). */
    SHIFT_END,
    /** Relevé d'un entretien réalisé ({@code recordMaintenance}). */
    MAINTENANCE,
    /** Saisie du gestionnaire ({@code recordOdometerReading}). */
    MANUAL,
    /** Relevé de remplacement créé par une correction ({@code correctOdometerReading}). */
    CORRECTION
}
