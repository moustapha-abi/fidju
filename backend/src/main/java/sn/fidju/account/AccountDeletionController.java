package sn.fidju.account;

import static sn.fidju.account.StaffUserController.requiredUserId;

import jakarta.servlet.http.HttpServletRequest;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import sn.fidju.account.security.DeletionReplayAccess;

/**
 * Suppression de son compte depuis l'app passager (L1-ACC-03) : {@code getAccountDeletionTerms} et
 * {@code requestMyAccountDeletion}, rôle {@code PASSENGER} seulement. {@code Idempotency-Key} est obligatoire ; la
 * requête n'a pas de corps, l'empreinte mémorisée ne porte donc que l'opération.
 */
@RestController
class AccountDeletionController {

    private static final String PASSENGER_ONLY = "hasRole('PASSENGER')";

    private final AccountDeletionService deletions;
    private final AccountIdempotency idempotency;

    AccountDeletionController(AccountDeletionService deletions, AccountIdempotency idempotency) {
        this.deletions = deletions;
        this.idempotency = idempotency;
    }

    @GetMapping(DeletionReplayAccess.TERMS_PATH)
    @PreAuthorize(PASSENGER_ONLY)
    public AccountDeletionViews.Terms getAccountDeletionTerms() {
        return deletions.terms();
    }

    @PostMapping(DeletionReplayAccess.REQUEST_PATH)
    @PreAuthorize(PASSENGER_ONLY)
    public ResponseEntity<?> requestMyAccountDeletion(
            @RequestHeader(name = AccountIdempotency.HEADER, required = false) UUID idempotencyKey,
            HttpServletRequest http) {
        UUID passengerId = requiredUserId();
        if (idempotencyKey == null) {
            throw new AccountException(
                    AccountException.Code.IDEMPOTENCY_KEY_MISSING, "L'en-tête Idempotency-Key est obligatoire.");
        }
        return idempotency.execute(
                new AccountIdempotency.Call(
                        passengerId,
                        idempotencyKey,
                        "requestMyAccountDeletion",
                        "",
                        HttpStatus.ACCEPTED.value(),
                        http.getRequestURI()),
                () -> deletions.request(passengerId, idempotencyKey));
    }
}
