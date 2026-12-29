package sn.fidju.account;

import static sn.fidju.account.StaffUserController.requiredUserId;

import java.math.BigDecimal;
import java.util.UUID;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import sn.fidju.shared.Language;

/**
 * {@code getMyProfile} (L1-DRV-04) : le profil de l'appelant, et de lui seul. Le compte vient du {@code sub} du jeton ;
 * la route ne lit aucun paramètre ni corps. Rien n'est journalisé.
 *
 * <p>{@code PASSENGER}, admis par le contrat, ne l'est pas encore : un compte passager n'a pas de langue en base alors
 * que {@code UserProfile.language} est obligatoire, et la valeur à rendre reste à décider (question 92 de
 * {@code docs/api/README.md}).
 *
 * <p>Pour les autres comptes sans langue saisie, {@code fr} est rendu (ADR 0057 : français seul).
 */
@RestController
class MyProfileController {

    static final String PATH = "/api/v1/me";

    private final UserDirectory users;
    private final DriverOwnRatingProvider ratings;

    MyProfileController(UserDirectory users, DriverOwnRatingProvider ratings) {
        this.users = users;
        this.ratings = ratings;
    }

    @GetMapping(PATH)
    @PreAuthorize("hasAnyRole('DRIVER', 'OPERATOR', 'FLEET_MANAGER', 'SUPPORT', 'ADMIN')")
    public MyProfileViews.UserProfile getMyProfile(Authentication authentication) {
        UUID userId = requiredUserId();
        DirectoryUser user = users.findById(userId)
                .orElseThrow(() -> new AccessDeniedException("Compte inconnu du cœur."));
        // La note n'est rendue qu'à un appel fait en tant que chauffeur, pas au back-office (ADR 0033).
        boolean asDriver = authentication.getAuthorities().stream()
                .anyMatch(authority -> Role.DRIVER.authority().equals(authority.getAuthority()));
        BigDecimal rating = asDriver ? ratings.ownAverage(userId).orElse(null) : null;
        Language language = user.language() == null ? Language.FR : user.language();
        return new MyProfileViews.UserProfile(
                user.id(),
                user.phoneNumber().value(),
                user.firstName(),
                user.lastName(),
                language.code(),
                user.roles().stream().sorted().map(Role::name).toList(),
                rating);
    }
}
