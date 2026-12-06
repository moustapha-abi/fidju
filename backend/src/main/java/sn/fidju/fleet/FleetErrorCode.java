package sn.fidju.fleet;

/** Erreurs métier du module, chacune portant le nom d'un code {@code ErrorCode} du contrat et son statut HTTP. */
public enum FleetErrorCode {
    /** 400 : champ absent ou invalide. */
    VALIDATION_ERROR(400),
    /** 404 : véhicule, tablette, plan, entretien ou relevé inconnu. */
    RESOURCE_NOT_FOUND(404),
    /** 409 : immatriculation déjà enregistrée. */
    VEHICLE_PLATE_ALREADY_EXISTS(409),
    /** 409 : IMEI déjà enregistré. */
    TABLET_IMEI_ALREADY_EXISTS(409),
    /**
     * 409 : tablette déjà associée à un autre véhicule, ou véhicule qui a déjà une autre tablette (le contrat n'a pas
     * de code propre à ce second cas).
     */
    TABLET_ALREADY_ASSOCIATED(409),
    /**
     * 409 : tablette révoquée, qui ne peut plus être associée à un véhicule ({@code assignTabletToVehicle}, ADR 0041,
     * point 4). À ne pas confondre avec {@code 403 TABLET_REVOKED}, qui refuse les jetons de la tablette.
     */
    TABLET_REVOKED_NOT_ASSIGNABLE(409),
    /** 409 : véhicule en service. */
    VEHICLE_IN_SHIFT(409),
    /** 409 : véhicule non {@code ACTIVE} ; pour un plan d'entretien, véhicule {@code RETIRED}. */
    VEHICLE_NOT_AVAILABLE(409),
    /** 409 : plan d'entretien inactif, terminé ou d'un autre véhicule ({@code recordMaintenance}). */
    MAINTENANCE_PLAN_NOT_APPLICABLE(409),
    /** 409 : relevé de kilométrage déjà invalidé par une correction ({@code correctOdometerReading}). */
    ODOMETER_READING_ALREADY_INVALIDATED(409),
    /**
     * 422 : kilométrage inférieur au dernier relevé valide du véhicule, ou valeur corrigée hors de l'intervalle des
     * relevés valides voisins.
     */
    ODOMETER_INVALID(422),
    /**
     * 422 : relevé saisi ({@code recordOdometerReading}, {@code recordedAt}) ou entretien ({@code recordMaintenance},
     * {@code performedAt}) daté avant la création du véhicule. Distinct de {@link #ODOMETER_INVALID}, limité au
     * kilométrage.
     */
    ODOMETER_RECORDED_BEFORE_VEHICLE_CREATION(422);

    private final int httpStatus;

    FleetErrorCode(int httpStatus) {
        this.httpStatus = httpStatus;
    }

    public int httpStatus() {
        return httpStatus;
    }
}
