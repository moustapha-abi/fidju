package sn.fidju.ride;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code getSharedRide} (L1-RID-04) : route publique, {@code x-roles: []}, sans {@code @PreAuthorize}. La sécurité du
 * cœur ne l'ouvre qu'en {@code GET}, sans jeton, sous sa limite de débit. Le jeton n'est pas lu dans le chemin : il en a
 * été retiré par {@link SharedRideTokenMaskingFilter}.
 */
@RestController
class SharedRideController {

    private final SharedRideService sharedRides;

    SharedRideController(SharedRideService sharedRides) {
        this.sharedRides = sharedRides;
    }

    @GetMapping("/api/v1/shared-rides/{shareToken}")
    public ResponseEntity<SharedRideView> getSharedRide(HttpServletRequest request) {
        // Le jeton est lu ici plutôt que reçu en argument : les journaux de Spring MVC (niveau TRACE) écrivent les
        // arguments des méthodes de contrôleur.
        String token = request.getAttribute(SharedRideTokenMaskingFilter.TOKEN_ATTRIBUTE) instanceof String value
                ? value
                : null;
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(sharedRides.read(token));
    }
}
