package sn.fidju.driver;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import sn.fidju.driver.ShiftViews.VehicleSummary;

/**
 * Corps de réponse de {@code listDrivers} (schémas {@code Driver} et {@code DriverPage} du contrat).
 *
 * <p>Deux formes d'élément, selon le rôle de l'appelant (ADR 0033) : {@link Driver}, sans le champ
 * {@code averageRating}, pour {@code OPERATOR} et {@code SUPPORT} (la clé n'est pas écrite) ; {@link RatedDriver}, avec
 * le champ, pour {@code FLEET_MANAGER} et {@code ADMIN}.
 *
 * <p>Données personnelles : {@code toString()} ne montre que les identifiants et la disponibilité, jamais le nom, le
 * numéro ni le matricule.
 */
final class DriverListViews {

    private DriverListViews() {}

    /** Élément de {@code DriverPage.items}. */
    sealed interface DriverItem permits Driver, RatedDriver {}

    /** Schéma {@code Driver} sans {@code averageRating} : vue de l'opérateur et du support. */
    @JsonPropertyOrder({
        "id", "firstName", "lastName", "phoneNumber", "employeeNumber", "availability", "currentShiftId",
        "currentVehicle", "enabled"
    })
    record Driver(
            UUID id,
            String firstName,
            String lastName,
            String phoneNumber,
            String employeeNumber,
            DriverAvailabilityStatus availability,
            @JsonInclude(JsonInclude.Include.ALWAYS) UUID currentShiftId,
            @JsonInclude(JsonInclude.Include.ALWAYS) VehicleSummary currentVehicle,
            boolean enabled)
            implements DriverItem {

        @Override
        public String toString() {
            return "Driver[id=" + id + ", availability=" + availability + ", currentShiftId=" + currentShiftId
                    + ", enabled=" + enabled + "]";
        }
    }

    /**
     * Schéma {@code Driver} avec {@code averageRating} : vue du gestionnaire de flotte et de l'administrateur. La note
     * vaut {@code null} tant que le calcul n'est pas livré (L1-SAF-02 : aucune notation n'existe, règle « {@code null}
     * sous 5 notes » du contrat).
     */
    @JsonPropertyOrder({
        "id", "firstName", "lastName", "phoneNumber", "employeeNumber", "availability", "currentShiftId",
        "currentVehicle", "averageRating", "enabled"
    })
    record RatedDriver(
            UUID id,
            String firstName,
            String lastName,
            String phoneNumber,
            String employeeNumber,
            DriverAvailabilityStatus availability,
            @JsonInclude(JsonInclude.Include.ALWAYS) UUID currentShiftId,
            @JsonInclude(JsonInclude.Include.ALWAYS) VehicleSummary currentVehicle,
            @JsonInclude(JsonInclude.Include.ALWAYS) BigDecimal averageRating,
            boolean enabled)
            implements DriverItem {

        static RatedDriver of(Driver driver, BigDecimal averageRating) {
            return new RatedDriver(
                    driver.id(),
                    driver.firstName(),
                    driver.lastName(),
                    driver.phoneNumber(),
                    driver.employeeNumber(),
                    driver.availability(),
                    driver.currentShiftId(),
                    driver.currentVehicle(),
                    averageRating,
                    driver.enabled());
        }

        @Override
        public String toString() {
            return "RatedDriver[id=" + id + ", availability=" + availability + ", currentShiftId=" + currentShiftId
                    + ", enabled=" + enabled + "]";
        }
    }

    /** Schéma {@code DriverPage}. */
    record DriverPage(List<DriverItem> items, @JsonInclude(JsonInclude.Include.ALWAYS) String nextCursor) {}
}
