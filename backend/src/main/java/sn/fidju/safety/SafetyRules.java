package sn.fidju.safety;

import java.time.temporal.ChronoUnit;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.Optional;
import sn.fidju.account.Role;
import sn.fidju.ride.RideQueries.RideParties;
import sn.fidju.shared.GeoPoint;
import sn.fidju.shared.PassengerAccountMask;

/**
 * Règles de {@code triggerSafetyAlert} (L1-SAF-01, partie 1) : contrôle du corps, appartenance de l'appelant à la
 * course, empreinte d'idempotence. Sans accès à la base.
 */
final class SafetyRules {

    private SafetyRules() {}

    /**
     * Contrôle du corps : {@code rideId} obligatoire ; position facultative, mais complète et dans ses bornes si elle
     * est envoyée ; {@code occurredAt} facultatif, seul son format a été contrôlé à la lecture.
     *
     * @throws SafetyException {@code 400 VALIDATION_ERROR} sur le champ en cause
     */
    static SafetyAlertOrder order(SafetyAlertBody body) {
        if (body.rideId() == null) {
            throw SafetyException.invalid("rideId", "Le champ rideId est obligatoire.");
        }
        return new SafetyAlertOrder(
                body.rideId(),
                point("position", body.position()),
                body.occurredAt() == null ? null : body.occurredAt().truncatedTo(ChronoUnit.MILLIS));
    }

    /** Point facultatif du schéma {@code Point} : {@code null} s'il est absent. */
    private static GeoPoint point(String field, SafetyAlertBody.PointBody body) {
        if (body == null) {
            return null;
        }
        if (body.lat() == null) {
            throw SafetyException.invalid(field + ".lat", "Le champ " + field + ".lat est obligatoire.");
        }
        if (body.lng() == null) {
            throw SafetyException.invalid(field + ".lng", "Le champ " + field + ".lng est obligatoire.");
        }
        if (!GeoPoint.isLatitude(body.lat())) {
            throw SafetyException.invalid(field + ".lat", "La latitude doit être un nombre compris entre -90 et 90.");
        }
        if (!GeoPoint.isLongitude(body.lng())) {
            throw SafetyException.invalid(
                    field + ".lng", "La longitude doit être un nombre compris entre -180 et 180.");
        }
        return new GeoPoint(body.lat(), body.lng());
    }

    /**
     * Rôle sous lequel l'appelant déclenche l'alerte de cette course, vide s'il n'en est ni le chauffeur attribué ni le
     * passager (course inconnue pour lui : {@code 404}, sans révéler son existence).
     *
     * <ul>
     *   <li>{@link Role#DRIVER} : le chauffeur attribué à la course, depuis la tablette du véhicule de la course (règle
     *       « Tablette appelante » du contrat : une course rattachée à un autre véhicule que celui de la tablette
     *       appelante est traitée comme inconnue) ;
     *   <li>{@link Role#PASSENGER} : le passager de la course, par son compte. Une course sans compte passager (course
     *       hélée, course saisie par l'opérateur) n'a aucun passager qui puisse la déclencher ; seule une course commandée
     *       depuis l'app (L1-RID-01, {@code rides.passenger_id}) en a un.
     * </ul>
     */
    /**
     * Réponse rejouée au chauffeur : l'identifiant du compte passager est retiré à la restitution, y compris d'une réponse
     * mémorisée avant le contrat 3.15.0 (ADR 0069, décision 3). Le rôle d'auteur est lu dans la réponse mémorisée
     * ({@code raisedBy} d'une alerte, {@code rater} d'une note) : une réponse du passager est rejouée telle quelle.
     */
    static JsonNode replayedForAuthor(JsonNode stored) {
        String role = stored.path("raisedBy").path("role").asText(stored.path("rater").path("role").asText(null));
        return Role.DRIVER.name().equals(role) ? PassengerAccountMask.applyTo(stored) : stored;
    }

    static Optional<Role> raisingRole(SafetyCaller caller, RideParties ride) {
        if (caller.roles().contains(Role.DRIVER)
                && caller.userId().equals(ride.driverId())
                && caller.callingVehicleId() != null
                && caller.callingVehicleId().equals(ride.vehicleId())) {
            return Optional.of(Role.DRIVER);
        }
        if (caller.roles().contains(Role.PASSENGER) && caller.userId().equals(ride.passengerId())) {
            return Optional.of(Role.PASSENGER);
        }
        return Optional.empty();
    }

    /**
     * Forme canonique de la requête pour l'idempotence : la course, la position et l'heure du geste. Seule son empreinte
     * SHA-256 est conservée. Deux requêtes de même clé et de corps différents (autre course, autre position, autre heure)
     * sont deux requêtes : {@code 422 IDEMPOTENCY_KEY_REUSED}.
     */
    static String fingerprint(SafetyAlertOrder order) {
        String position = order.position() == null
                ? "-"
                : order.position().lat() + "," + order.position().lng();
        return "rideId=" + order.rideId() + "|position=" + position + "|occurredAt="
                + (order.occurredAt() == null ? "-" : order.occurredAt());
    }
}
