package sn.fidju.driver;

import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import sn.fidju.account.Role;

/**
 * Lecteur d'une remise de caisse ({@code getCashHandover}, {@code listCashHandovers}) et son périmètre (ADR 0012,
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
        if (backOffice) {
            return true;
        }
        return userId.equals(handover.driverId())
                && callingVehicleId != null
                && callingVehicleId.equals(shiftVehicleId);
    }
}
