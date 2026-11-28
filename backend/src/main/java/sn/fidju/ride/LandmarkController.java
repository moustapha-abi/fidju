package sn.fidju.ride;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Route des repères locaux (tag {@code ride} du contrat) : {@code listLandmarks}. Les rôles reprennent l'extension
 * {@code x-roles} de l'opération ; ils sont aussi vérifiés par le filtre de sécurité, avant toute lecture des
 * paramètres ({@code SecurityConfiguration}). Les erreurs sont rendues par {@link RideProblemHandler}.
 */
@RestController
class LandmarkController {

    /**
     * {@code x-roles} de {@code listLandmarks} avec un jeton : ni {@code FLEET_MANAGER}, ni {@code SUPPORT}, ni
     * {@code ADMIN}, ni {@code TABLET}. L'appel sans authentification (ADR 0061, décision 3) est aussi permis ici : le
     * filtre de sécurité l'admet ou le refuse avant d'arriver au contrôleur, selon la limite de débit des appels sans
     * compte, et la liste ne dépend alors d'aucun appelant.
     */
    static final String READ_ROLES = "isAnonymous() or hasAnyRole('PASSENGER', 'DRIVER', 'OPERATOR')";

    private final LandmarkService landmarks;

    LandmarkController(LandmarkService landmarks) {
        this.landmarks = landmarks;
    }

    /** {@code listLandmarks} : page de repères triés par nom (schéma {@code LandmarkPage}). */
    @GetMapping("/api/v1/places/landmarks")
    @PreAuthorize(READ_ROLES)
    public Landmark.Page listLandmarks(
            @RequestParam(name = "cursor", required = false) String cursor,
            @RequestParam(name = "limit", required = false) Integer limit) {
        return landmarks.list(cursor, limit);
    }
}
