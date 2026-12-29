package sn.fidju.account;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.fidju.account.AccountDeletionRepository.Tracked;

/**
 * Suivi des demandes de suppression au back-office ({@code listAccountDeletionRequests} et
 * {@code getAccountDeletionRequest}, L1-ACC-03). Le numéro n'est rendu que masqué, puis plus après l'effacement ; aucun
 * nom.
 */
@Service
class AccountDeletionTracking {

    private static final String CURSOR_KIND = "d1";

    private final AccountDeletionRepository deletions;
    private final AccountDeletionProperties properties;
    private final Clock clock;

    AccountDeletionTracking(AccountDeletionRepository deletions, AccountDeletionProperties properties, Clock clock) {
        this.deletions = deletions;
        this.properties = properties;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public AccountDeletionViews.RequestPage list(
            AccountDeletionRepository.Filter filter, String cursor, Integer limit) {
        int size = StaffUserRules.pageLimit(limit);
        Instant now = now();
        // Une ligne de plus que la page : elle dit s'il y a une suite.
        List<Tracked> rows = deletions.list(filter, UserCursor.read(CURSOR_KIND, cursor), now, size + 1);
        String next = null;
        if (rows.size() > size) {
            rows = rows.subList(0, size);
            Tracked last = rows.get(size - 1);
            next = UserCursor.of(CURSOR_KIND, last.requestedAt(), last.id());
        }
        return new AccountDeletionViews.RequestPage(rows.stream().map(row -> view(row, now)).toList(), next);
    }

    /** @throws AccountException {@code 404 RESOURCE_NOT_FOUND} */
    @Transactional(readOnly = true)
    public AccountDeletionViews.Request get(UUID id) {
        return deletions.find(id)
                .map(row -> view(row, now()))
                .orElseThrow(() -> new AccountException(
                        AccountException.Code.RESOURCE_NOT_FOUND, "Demande de suppression inconnue."));
    }

    AccountDeletionViews.Request view(Tracked row, Instant now) {
        boolean erased = row.status().equals("DATA_ERASED");
        Instant responseDueAt = row.receivedAt() == null || properties.responseDelayDays() == null
                ? null
                : row.receivedAt().plus(Duration.ofDays(properties.responseDelayDays()));
        return new AccountDeletionViews.Request(
                row.id(),
                row.userId(),
                row.channel(),
                row.status(),
                row.requestReference(),
                new AccountDeletionViews.Actor(row.requestedById(), row.requestedByRole(), null),
                row.requestedAt(),
                row.receivedAt(),
                row.disabledAt(),
                row.erasureDueAt(),
                // Effacement à l'échéance : partie suivante, aucune demande n'est encore effacée.
                null,
                responseDueAt,
                !erased && row.erasureDueAt() != null && row.erasureDueAt().isBefore(now),
                row.status().equals("FAILED")
                        ? new AccountDeletionViews.Failure(row.failureStep(), row.failedAt(), row.failedAttempts())
                        : null,
                erased || row.phoneNumber() == null ? null : row.phoneNumber().backOfficeMasked());
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MILLIS);
    }
}
