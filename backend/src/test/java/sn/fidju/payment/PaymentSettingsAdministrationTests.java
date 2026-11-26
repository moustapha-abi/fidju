package sn.fidju.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import sn.fidju.shared.IdGenerator;

/** Lecture et enregistrement des paramètres de paiement, sans base : magasin simulé. */
class PaymentSettingsAdministrationTests {

    private static final Instant NOW = Instant.parse("2026-11-23T09:30:00.123456Z");
    private static final Instant NOW_MS = Instant.parse("2026-11-23T09:30:00.123Z");
    private static final UUID ADMIN = UUID.fromString("0190d0a0-0000-7000-8000-0000000000b1");
    private static final PaymentSettings NOT_ENTERED = new PaymentSettings(null, 90);

    private final PaymentSettingsStore store = mock(PaymentSettingsStore.class);
    private final PaymentSettingsAdministration administration =
            new PaymentSettingsAdministration(store, new IdGenerator(), Clock.fixed(NOW, ZoneOffset.UTC));

    @BeforeEach
    void signedInAsAdmin() {
        signIn(ADMIN.toString());
        when(store.current()).thenReturn(NOT_ENTERED);
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    private static void signIn(String subject) {
        Jwt jwt = Jwt.withTokenValue("token").header("alg", "none").subject(subject).build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));
    }

    @Test
    void beforeTheFirstSaveTheTimeoutIsAbsentAndTheListingDurationIsNinety() {
        assertThat(administration.current()).isEqualTo(new PaymentSettings(null, 90));
    }

    @Test
    void theFirstSaveCreatesTheRowAndJournalsAnAbsentPreviousTimeout() {
        PaymentSettings saved = administration.replace(new PaymentSettingsChange(45, null));

        assertThat(saved).isEqualTo(new PaymentSettings(45, 90));
        InOrder order = inOrder(store);
        order.verify(store).lock();
        order.verify(store).insert(new PaymentSettings(45, 90), ADMIN, NOW_MS);
        order.verify(store).journal(any(), eq(NOT_ENTERED), eq(new PaymentSettings(45, 90)), eq(ADMIN), eq(NOW_MS));
        verify(store, never()).replace(any(), any(), any());
    }

    @Test
    void aLaterSaveReplacesTheRowAndJournalsThePreviousValues() {
        PaymentSettings previous = new PaymentSettings(45, 90);
        when(store.current()).thenReturn(previous);

        PaymentSettings saved = administration.replace(new PaymentSettingsChange(60, 30));

        assertThat(saved).isEqualTo(new PaymentSettings(60, 30));
        verify(store).replace(new PaymentSettings(60, 30), ADMIN, NOW_MS);
        verify(store).journal(any(), eq(previous), eq(new PaymentSettings(60, 30)), eq(ADMIN), eq(NOW_MS));
        verify(store, never()).insert(any(), any(), any());
    }

    @Test
    void anAbsentListingDurationKeepsTheValueInForce() {
        when(store.current()).thenReturn(new PaymentSettings(45, 30));

        assertThat(administration.replace(new PaymentSettingsChange(60, null))).isEqualTo(new PaymentSettings(60, 30));
    }

    @Test
    void identicalValuesChangeNothingAndWriteNoJournalLine() {
        PaymentSettings previous = new PaymentSettings(45, 30);
        when(store.current()).thenReturn(previous);

        assertThat(administration.replace(new PaymentSettingsChange(45, 30))).isEqualTo(previous);
        assertThat(administration.replace(new PaymentSettingsChange(45, null))).isEqualTo(previous);

        verify(store, never()).insert(any(), any(), any());
        verify(store, never()).replace(any(), any(), any());
        verify(store, never()).journal(any(), any(), any(), any(), any());
    }

    @Test
    void aFirstSaveOfTheDecidedListingDurationIsStillAChange() {
        assertThat(administration.replace(new PaymentSettingsChange(45, 90))).isEqualTo(new PaymentSettings(45, 90));

        verify(store).insert(new PaymentSettings(45, 90), ADMIN, NOW_MS);
    }

    @Test
    void anAuthorWithoutAUuidSubjectIsRefusedBeforeAnyAccessToTheStore() {
        signIn("770000999");

        assertThatThrownBy(() -> administration.replace(new PaymentSettingsChange(45, null)))
                .isInstanceOf(AccessDeniedException.class)
                .hasMessageNotContaining("770000999");
        verifyNoInteractions(store);
    }
}
