package sn.fidju.account;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * Effacement fermé (L1-ACC-03) : le passage ne lit même pas les demandes échues, qui restent donc
 * {@code ACCOUNT_DISABLED}, compte local et compte Keycloak intacts. Les durées sont des valeurs d'essai.
 */
class PassengerErasureClosedTests {

    @ParameterizedTest
    @CsvSource(nullValues = "-", value = {
        // erasure-enabled, processing-delay-days, accounting-records-retention-months
        "false, 7, 24",
        "true, -, 24",
        "true, 7, -"
    })
    void nothingIsReadNorErased(boolean enabled, Integer delayDays, Integer retentionMonths) {
        AccountDeletionRepository deletions = mock(AccountDeletionRepository.class);
        StaffUserRepository users = mock(StaffUserRepository.class);
        PassengerUsernames usernames = mock(PassengerUsernames.class);
        KeycloakAdminJournal keycloak = mock(KeycloakAdminJournal.class);
        ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
        PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);
        PassengerDataEraser eraser = mock(PassengerDataEraser.class);
        var erasure = new PassengerErasure(
                deletions,
                users,
                usernames,
                keycloak,
                new StaticListableBeanFactory(Map.<String, Object>of("pricingEraser", eraser))
                        .getBeanProvider(PassengerDataEraser.class),
                new AccountDeletionProperties(delayDays, retentionMonths, null, Duration.ofMinutes(1), enabled),
                events,
                transactions,
                Clock.fixed(Instant.parse("2027-01-07T10:15:00Z"), ZoneOffset.UTC));

        erasure.eraseDue();

        verifyNoInteractions(deletions, users, usernames, keycloak, events, transactions, eraser);
    }
}
