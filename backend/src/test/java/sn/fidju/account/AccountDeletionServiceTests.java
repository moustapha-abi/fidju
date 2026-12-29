package sn.fidju.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.access.AccessDeniedException;
import sn.fidju.account.StaffUserRepository.StoredUser;
import sn.fidju.shared.PhoneNumber;

/** Règles de la demande de suppression. Données fictives ; les délais sont des valeurs d'essai, pas des décisions. */
class AccountDeletionServiceTests {

    private static final Instant NOW = Instant.parse("2026-12-28T10:15:00Z");

    private final StaffUserRepository users = mock(StaffUserRepository.class);
    private final AccountDeletionRepository deletions = mock(AccountDeletionRepository.class);

    @Test
    void theConfiguredDelayGivesTheDueDateAndTheTerms() {
        UUID passenger = account(Role.PASSENGER);
        when(deletions.insert(any(), any(), any(), any())).thenReturn(UUID.randomUUID());
        AccountDeletionService service = service(new AccountDeletionProperties(7, 24, Duration.ofMinutes(1)));

        assertThat(service.request(passenger, UUID.randomUUID()).erasureDueAt())
                .isEqualTo(NOW.plus(Duration.ofDays(7)));
        assertThat(service.terms()).isEqualTo(new AccountDeletionViews.Terms(7, 24));
    }

    @Test
    void aPendingRequestRefusesAnother() {
        UUID passenger = account(Role.PASSENGER);
        when(deletions.hasPending(passenger)).thenReturn(true);

        assertThatThrownBy(() -> service(unset()).request(passenger, UUID.randomUUID()))
                .isInstanceOfSatisfying(AccountException.class, e ->
                        assertThat(e.code()).isEqualTo(AccountException.Code.ACCOUNT_DELETION_IN_PROGRESS));
    }

    @Test
    void anAccountThatIsNotAPassengerAccountIsRefused() {
        UUID driver = account(Role.DRIVER);

        assertThatThrownBy(() -> service(unset()).request(driver, UUID.randomUUID()))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void absurdValuesStopTheStartup() {
        assertThatThrownBy(() -> new AccountDeletionProperties(-1, null, Duration.ofMinutes(1)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AccountDeletionProperties(null, 0, Duration.ofMinutes(1)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AccountDeletionProperties(null, null, Duration.ZERO))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static AccountDeletionProperties unset() {
        return new AccountDeletionProperties(null, null, Duration.ofMinutes(1));
    }

    private UUID account(Role role) {
        UUID id = UUID.randomUUID();
        when(users.lockById(id)).thenReturn(Optional.of(new StoredUser(
                id, PhoneNumber.of("+221700000000"), null, null, null, null, Set.of(role), true, NOW, null, null)));
        return id;
    }

    private AccountDeletionService service(AccountDeletionProperties properties) {
        return new AccountDeletionService(
                users,
                deletions,
                new StaticListableBeanFactory(Map.<String, Object>of()).getBeanProvider(PassengerDeletionGuard.class),
                properties,
                mock(ApplicationEventPublisher.class),
                Clock.fixed(NOW, ZoneOffset.UTC));
    }
}
