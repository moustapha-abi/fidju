package sn.fidju.dispatch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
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

/** Remplacement et lecture des paramètres d'attribution, sans base : dépôt simulé. */
class DispatchSettingsAdministrationTests {

    private static final Instant NOW = Instant.parse("2026-11-19T09:30:00.123456Z");
    private static final Instant NOW_MS = Instant.parse("2026-11-19T09:30:00.123Z");
    private static final UUID ADMIN = UUID.fromString("0190d0a0-0000-7000-8000-0000000000a1");
    private static final DispatchSettings FIRST = new DispatchSettings(1500, 20, 3);
    private static final DispatchSettings SECOND = new DispatchSettings(2500, 30, 5);

    private final DispatchSettingsStore store = mock(DispatchSettingsStore.class);
    private final IdGenerator ids = new IdGenerator();
    private final DispatchSettingsAdministration administration = new DispatchSettingsAdministration(
            store, ids, Clock.fixed(NOW, ZoneOffset.UTC));

    @BeforeEach
    void signedInAsAdmin() {
        signIn(ADMIN.toString());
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
    void nothingIsReturnedBeforeTheFirstSave() {
        when(store.find()).thenReturn(Optional.empty());

        assertThatThrownBy(administration::current)
                .isInstanceOfSatisfying(DispatchException.class, e -> {
                    assertThat(e.code()).isEqualTo(DispatchErrorCode.DISPATCH_SETTINGS_NOT_SET);
                    assertThat(e.code().httpStatus()).isEqualTo(404);
                });
        assertThat(new DispatchSettingsService(store).current()).isEmpty();
    }

    @Test
    void theCurrentSettingsAreReadAsSaved() {
        when(store.find()).thenReturn(Optional.of(FIRST));

        assertThat(administration.current()).isEqualTo(FIRST);
        assertThat(new DispatchSettingsService(store).current()).contains(FIRST);
    }

    @Test
    void theFirstSaveCreatesTheRowAndJournalsItWithoutPreviousValues() {
        when(store.find()).thenReturn(Optional.empty());

        assertThat(administration.replace(FIRST)).isEqualTo(FIRST);

        InOrder order = inOrder(store);
        order.verify(store).lock();
        order.verify(store).insert(FIRST, ADMIN, NOW_MS);
        order.verify(store).journal(any(UUID.class), isNull(), eq(FIRST), eq(ADMIN), eq(NOW_MS));
        verify(store, never()).replace(any(), any(), any());
    }

    @Test
    void aLaterSaveReplacesTheWholeSetAndJournalsOldAndNewValues() {
        when(store.find()).thenReturn(Optional.of(FIRST));

        assertThat(administration.replace(SECOND)).isEqualTo(SECOND);

        InOrder order = inOrder(store);
        order.verify(store).lock();
        order.verify(store).replace(SECOND, ADMIN, NOW_MS);
        order.verify(store).journal(any(UUID.class), eq(FIRST), eq(SECOND), eq(ADMIN), eq(NOW_MS));
        verify(store, never()).insert(any(), any(), any());
    }

    @Test
    void aReplayedSaveWithTheSameValuesChangesAndJournalsNothing() {
        when(store.find()).thenReturn(Optional.of(FIRST));

        assertThat(administration.replace(new DispatchSettings(1500, 20, 3))).isEqualTo(FIRST);

        verify(store, never()).insert(any(), any(), any());
        verify(store, never()).replace(any(), any(), any());
        verify(store, never()).journal(any(), any(), any(), any(), any());
    }

    @Test
    void anUnidentifiedAuthorIsRefusedBeforeAnyAccessToTheDatabase() {
        signIn("not-a-uuid");

        assertThatThrownBy(() -> administration.replace(FIRST))
                .isInstanceOf(AccessDeniedException.class)
                .hasMessageNotContaining("not-a-uuid");
        verifyNoInteractions(store);

        SecurityContextHolder.clearContext();
        assertThatThrownBy(() -> administration.replace(FIRST)).isInstanceOf(AccessDeniedException.class);
        verifyNoInteractions(store);
    }
}
