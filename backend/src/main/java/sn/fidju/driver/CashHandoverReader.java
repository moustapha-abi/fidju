package sn.fidju.driver;

import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import sn.fidju.account.Role;
import sn.fidju.shared.CallingTablet;

/**
 * Lecteur d'une remise de caisse ({@code getCashHandover}, {@code listCashHandovers}) ou du récapitulatif d'un service
 * ({@code getShiftSummary}, même périmètre appliqué au service) et son périmètre (ADR 0012,
 * conséquences ; contrat, section « Sécurité et rôles ») :
 *
 * <ul>
 *   <li>gestionnaire de flotte et administrateur : toutes les remises ;
 *   <li>chauffeur : ses propres remises, et seulement celles des services sur le véhicule de la tablette appelante
 *       (règle « Tablette appelante », qui vaut pour les lectures du chauffeur) ; une tablette libre ne montre aucune
 *       remise.
 * </ul>
 *
 * <p>Hors périmètre, une remise est traitée comme inconnue ({@code 404 RESOURCE_NOT_FOUND}) ou absente de la page.
 *
 * @param userId {@code sub} du jeton
 * @param backOffice vrai pour {@code FLEET_MANAGER} et {@code ADMIN}
 * @param callingVehicleId véhicule de la tablette appelante pour un chauffeur, {@code null} sinon ou si la tablette est
 *     libre
 */
record CashHandoverReader(UUID userId, boolean backOffice, UUID callingVehicleId) {

    CashHandoverReader {
        Objects.requireNonNull(userId, "userId");
    }

    /**
     * Lecteur d'après les autorités de la requête : les rôles du back-office l'emportent ; sinon, c'est un chauffeur (la
     * route n'admet que {@code DRIVER}, {@code FLEET_MANAGER} et {@code ADMIN}).
     */
    static CashHandoverReader of(UUID userId, Set<String> authorities, UUID callingVehicleId) {
        boolean backOffice = authorities.contains(Role.FLEET_MANAGER.authority())
                || authorities.contains(Role.ADMIN.authority());
        return new CashHandoverReader(userId, backOffice, backOffice ? null : callingVehicleId);
    }

    /**
     * Vrai si la remise, rattachée à un service sur ce véhicule, est dans le périmètre du lecteur.
     *
     * @param shiftVehicleId véhicule du service de la remise
     */
    boolean canRead(CashHandoverEntity handover, UUID shiftVehicleId) {
        return canReadShift(handover.driverId(), shiftVehicleId);
    }

    /**
     * Vrai si le service de ce chauffeur, sur ce véhicule, est dans le périmètre du lecteur : même règle que pour une
     * remise, appliquée au récapitulatif d'un service ({@code getShiftSummary}).
     *
     * @param shiftDriverId chauffeur du service
     * @param shiftVehicleId véhicule du service
     */
    boolean canReadShift(UUID shiftDriverId, UUID shiftVehicleId) {
        if (backOffice) {
            return true;
        }
        return userId.equals(shiftDriverId)
                && callingVehicleId != null
                && callingVehicleId.equals(shiftVehicleId);
    }

    /**
     * Lecteur de la requête en cours. Pour un chauffeur, le véhicule vient de la tablette appelante posée par la sécurité
     * du cœur, jamais d'une donnée de la requête ; sans tablette résolue, rien n'est visible.
     */
    static CashHandoverReader ofCurrentRequest() {
        UUID userId = DriverActor.requiredUserId();
        UUID callingVehicle = CallingTablet.current().map(CallingTablet::vehicleId).orElse(null);
        return of(userId, DriverActor.currentAuthorities(), callingVehicle);
    }
}
