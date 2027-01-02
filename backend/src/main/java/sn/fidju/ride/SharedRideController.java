package sn.fidju.ride;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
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
    public ResponseEntity<SharedRideView> getSharedRide(
            @RequestAttribute(name = SharedRideTokenMaskingFilter.TOKEN_ATTRIBUTE, required = false) String token) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(sharedRides.read(token));
    }
}
