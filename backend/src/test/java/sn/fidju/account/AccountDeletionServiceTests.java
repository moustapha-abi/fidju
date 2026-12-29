package sn.fidju.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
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
        when(deletions.insert(any())).thenReturn(UUID.randomUUID());
        AccountDeletionService service = service(new AccountDeletionProperties(
                7, 24, null, Duration.ofMinutes(1), false));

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
    void anEmailRequestForAnAccountThatIsNotAPassengerIsNotFound() {
        for (UUID id : new UUID[] {account(Role.DRIVER), UUID.randomUUID()}) {
            assertThatThrownBy(() -> service(unset()).requestByEmail(id, "REF-1", NOW, UUID.randomUUID(), Role.SUPPORT))
                    .isInstanceOfSatisfying(AccountException.class, e ->
                            assertThat(e.code()).isEqualTo(AccountException.Code.RESOURCE_NOT_FOUND));
        }
        verifyNoInteractions(deletions);
    }

    /** La réponse du 201 est lue dans la transaction d'enregistrement, avant la désactivation dans Keycloak. */
    @Test
    void anEmailRequestReturnsItAsRegistered() {
        UUID passenger = account(Role.PASSENGER);
        UUID requestId = UUID.randomUUID();
        when(deletions.insert(any())).thenReturn(requestId);
        when(deletions.find(requestId)).thenReturn(Optional.of(tracked("RECEIVED", null)));

        var registered = service(unset()).requestByEmail(passenger, "REF-1", NOW, UUID.randomUUID(), Role.SUPPORT);

        assertThat(registered.status()).isEqualTo("RECEIVED");
    }

    @Test
    void theTrackingComputesTheDueDatesAndNeverShowsTheFullNumber() {
        var tracking = new AccountDeletionTracking(
                deletions, new AccountDeletionProperties(null, null, 30, Duration.ofMinutes(1), false),
                Clock.fixed(NOW, ZoneOffset.UTC));

        var late = tracking.view(tracked("FAILED", NOW.minusSeconds(1)), NOW);
        assertThat(late.overdue()).isTrue();
        assertThat(late.responseDueAt()).isEqualTo(NOW.plus(Duration.ofDays(30)));
        assertThat(late.failure()).isEqualTo(new AccountDeletionViews.Failure("DEACTIVATION", NOW, 2));
        assertThat(late.phoneNumberMasked()).isEqualTo("+221 70 *** ** 00");

        assertThat(tracking.view(tracked("ACCOUNT_DISABLED", NOW), NOW).overdue()).isFalse();
        var erased = tracking.view(tracked("DATA_ERASED", NOW.minusSeconds(1)), NOW);
        assertThat(erased.overdue()).isFalse();
        assertThat(erased.phoneNumberMasked()).isNull();
        assertThat(erased.failure()).isNull();
    }

    private static AccountDeletionRepository.Tracked tracked(String status, Instant erasureDueAt) {
        return new AccountDeletionRepository.Tracked(UUID.randomUUID(), UUID.randomUUID(), "EMAIL", status, "REF-1",
                UUID.randomUUID(), "SUPPORT", NOW, NOW, null, erasureDueAt, null, "DEACTIVATION", NOW, 2,
                PhoneNumber.of("+221700000000"));
    }

    /** Fermé sans ouverture explicite, et tant qu'une des deux durées manque. */
    @Test
    void theErasureNeedsTheSwitchAndBothDurations() {
        Duration interval = Duration.ofMinutes(1);
        assertThat(new AccountDeletionProperties(7, 24, null, interval, true).erasureOpen()).isTrue();
        assertThat(new AccountDeletionProperties(7, 24, null, interval, false).erasureOpen()).isFalse();
        assertThat(new AccountDeletionProperties(null, 24, null, interval, true).erasureOpen()).isFalse();
        assertThat(new AccountDeletionProperties(7, null, null, interval, true).erasureOpen()).isFalse();
    }

    @Test
    void absurdValuesStopTheStartup() {
        assertThatThrownBy(() -> new AccountDeletionProperties(-1, null, null, Duration.ofMinutes(1), false))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AccountDeletionProperties(null, 0, null, Duration.ofMinutes(1), false))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AccountDeletionProperties(null, null, null, Duration.ZERO, false))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AccountDeletionProperties(null, null, -1, Duration.ofMinutes(1), false))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static AccountDeletionProperties unset() {
        return new AccountDeletionProperties(null, null, null, Duration.ofMinutes(1), false);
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
                new AccountDeletionTracking(deletions, properties, Clock.fixed(NOW, ZoneOffset.UTC)),
                Clock.fixed(NOW, ZoneOffset.UTC));
    }
}
